import json
import logging
import re
import time
from typing import Any

import httpx

from .config import SETTINGS
from .models import AgentResponse


logger = logging.getLogger(__name__)
RETRYABLE_STATUS_CODES = {429, 500, 502, 503, 504}
RETRY_DELAY_S = 0.75
MAX_VISIBLE_EVENTS = 10
MAX_SUMMARY_VISIBLE_EVENTS = 120
CYRILLIC_RE = re.compile(r"[А-Яа-яЁё]")
LATIN_RE = re.compile(r"[A-Za-z]")

AGENT_RESPONSE_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "observable_text": {"type": "string"},
        "private_thoughts": {"type": "string"},
        "ooc_to_dm": {"type": "string"},
        "plan_intent": {"type": "string"},
        "bid_to_speak": {"type": "number", "minimum": 0, "maximum": 1},
        "mode": {
            "type": "string",
            "enum": ["say", "interrupt", "stay_silent", "side_talk", "action"],
        },
        "reason": {"type": "string"},
        "state_observable": {"type": "string"},
    },
    "required": [
        "observable_text",
        "private_thoughts",
        "ooc_to_dm",
        "plan_intent",
        "bid_to_speak",
        "mode",
        "reason",
        "state_observable",
    ],
    "additionalProperties": False,
}

SUMMARY_RESPONSE_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "content": {"type": "string"},
        "fromEventId": {"type": ["integer", "null"]},
        "toEventId": {"type": ["integer", "null"]},
    },
    "required": ["content", "fromEventId", "toEventId"],
    "additionalProperties": False,
}

FACT_RETRIEVAL_RESPONSE_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "selected": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "factKey": {"type": "string"},
                    "citedEventId": {"type": "integer"},
                    "score": {"type": "number", "minimum": 0, "maximum": 1},
                    "why": {"type": "string"},
                },
                "required": ["factKey", "citedEventId", "score", "why"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["selected"],
    "additionalProperties": False,
}

FACT_GENERATION_RESPONSE_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "facts": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "factKey": {"type": "string"},
                    "factText": {"type": "string"},
                    "citedEventId": {"type": ["integer", "null"]},
                    "confidence": {"type": ["number", "null"]},
                    "tags": {
                        "type": ["array", "null"],
                        "items": {"type": "string"},
                    },
                },
                "required": ["factKey", "factText", "citedEventId", "confidence", "tags"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["facts"],
    "additionalProperties": False,
}

CARRY_MEMORY_RESPONSE_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "content": {"type": "string"},
        "fromEventId": {"type": ["integer", "null"]},
        "toEventId": {"type": ["integer", "null"]},
    },
    "required": ["content", "fromEventId", "toEventId"],
    "additionalProperties": False,
}


class LlmRequestError(RuntimeError):
    """Raised when the OpenAI request fails or returns invalid output."""


class _ReasoningEffortUnsupportedError(RuntimeError):
    """Internal signal to retry once without the reasoning parameter."""


def _stub_response(configured_provider: bool) -> AgentResponse:
    if configured_provider:
        reason = "LLM provider is configured, but live request failed so deterministic fallback was used."
    else:
        reason = "LLM provider is not configured; using deterministic stub response."

    return AgentResponse(
        observable_text="I pause for a moment and answer calmly.",
        private_thoughts="Keep listening and respond only to what is in the visible context.",
        ooc_to_dm="Stub mode: no external LLM call was executed.",
        plan_intent='{"intent":"acknowledge_and_wait"}',
        bid_to_speak=0.5,
        mode="say",
        reason=reason,
        state_observable="Maintains a neutral posture and steady tone.",
    )


def _dump_model(model: AgentResponse) -> dict[str, Any]:
    if hasattr(model, "model_dump"):
        return model.model_dump()
    return model.dict()


def _parse_json_object_from_string(value: str) -> dict[str, Any] | None:
    text = value.strip()
    if not text:
        return None

    candidates = [text]
    if text.startswith("```"):
        stripped = text
        if stripped.startswith("```json"):
            stripped = stripped[len("```json") :].strip()
        elif stripped.startswith("```"):
            stripped = stripped[3:].strip()
        if stripped.endswith("```"):
            stripped = stripped[:-3].strip()
        candidates.append(stripped)

    for candidate in candidates:
        try:
            parsed = json.loads(candidate)
        except json.JSONDecodeError:
            continue
        if isinstance(parsed, dict):
            return parsed
    return None


def _extract_text_value(value: Any) -> str | None:
    if isinstance(value, str):
        return value
    if isinstance(value, dict):
        nested_value = value.get("value")
        if isinstance(nested_value, str):
            return nested_value
        nested_text = value.get("text")
        if isinstance(nested_text, str):
            return nested_text
    return None


def _extract_value(payload: dict[str, Any], key: str) -> Any:
    if key in payload:
        return payload.get(key)
    context = payload.get("context")
    if isinstance(context, dict):
        return context.get(key)
    return None


def _to_compact_text(value: Any) -> str:
    if value is None:
        return ""
    if isinstance(value, str):
        return value
    try:
        return json.dumps(value, ensure_ascii=False, separators=(",", ":"))
    except Exception:
        return str(value)


def _truncate(text: str, limit: int) -> str:
    if len(text) <= limit:
        return text
    return text[: limit - 3] + "..."


def _render_visible_events(payload: dict[str, Any]) -> list[str]:
    events = _extract_value(payload, "visibleEventsTail")
    if not isinstance(events, list):
        return []

    rendered: list[str] = []
    for event in events[-MAX_VISIBLE_EVENTS:]:
        if not isinstance(event, dict):
            rendered.append(_truncate(_to_compact_text(event), 260))
            continue

        event_id = _to_compact_text(event.get("eventId")) or "?"
        event_type = _to_compact_text(event.get("type")) or "?"
        visibility = _to_compact_text(event.get("visibility")) or "?"
        payload_json = _truncate(_to_compact_text(event.get("payloadJson")), 220)
        rendered.append(
            f"[eventId={event_id}] type={event_type} visibility={visibility} payload={payload_json}"
        )
    return rendered


def _render_runtime_facts(payload: dict[str, Any]) -> list[str]:
    facts = _extract_value(payload, "facts")
    if not isinstance(facts, list):
        return []

    rendered: list[str] = []
    for fact in facts:
        if not isinstance(fact, dict):
            compact_fact = _to_compact_text(fact).strip()
            if compact_fact:
                rendered.append(_truncate(compact_fact, 320))
            continue

        fact_text = _to_compact_text(fact.get("factText")).strip()

        if fact_text:
            rendered.append(_truncate(fact_text, 360))
            continue

        compact_fact = _to_compact_text(fact).strip()
        if compact_fact:
            rendered.append(_truncate(compact_fact, 320))

    return rendered


def _normalize_memory_text_block(value: str) -> str:
    text = value.strip()
    if not text:
        return ""

    if text.startswith("```") and text.endswith("```"):
        lines = text.splitlines()
        if len(lines) >= 2 and lines[0].lstrip().startswith("```") and lines[-1].strip() == "```":
            text = "\n".join(lines[1:-1]).strip()

    collapsed_lines: list[str] = []
    previous_blank = False
    for line in text.splitlines():
        normalized_line = line.strip()
        if not normalized_line:
            if previous_blank:
                continue
            collapsed_lines.append("")
            previous_blank = True
            continue
        collapsed_lines.append(normalized_line)
        previous_blank = False

    return "\n".join(collapsed_lines).strip()


def _extract_json_text_field(raw_payload: str) -> str | None:
    compact = _to_compact_text(raw_payload).strip()
    if not compact:
        return None
    try:
        parsed = json.loads(compact)
    except Exception:
        return None
    if isinstance(parsed, dict):
        text_value = parsed.get("text")
        if isinstance(text_value, str):
            normalized = " ".join(text_value.split())
            return normalized if normalized else None
    return None


def _collect_truth_text_for_language_detection(payload: dict[str, Any]) -> tuple[str, str]:
    scene_brief = _to_compact_text(_extract_value(payload, "sceneBrief"))
    truth_parts: list[str] = []
    if scene_brief.strip():
        truth_parts.append(scene_brief)

    last_dm_truth = ""
    events = _extract_value(payload, "visibleEventsTail")
    if isinstance(events, list):
        for event in events[-MAX_VISIBLE_EVENTS:]:
            event_text = ""
            if isinstance(event, dict):
                event_type = _to_compact_text(event.get("type")).strip().upper()
                payload_json = _to_compact_text(event.get("payloadJson"))
                event_text = _extract_json_text_field(payload_json) or payload_json
                if event_type in {"DM_FRAME", "DM_NARRATION"} and event_text.strip():
                    last_dm_truth = event_text
            else:
                event_text = _to_compact_text(event)

            if event_text.strip():
                truth_parts.append(event_text)

    normalized_truth = " ".join(" ".join(truth_parts).split())
    normalized_last_dm = " ".join(last_dm_truth.split())
    return normalized_truth, normalized_last_dm


def _has_confident_cyrillic(text: str) -> bool:
    cyrillic_count = len(CYRILLIC_RE.findall(text))
    latin_count = len(LATIN_RE.findall(text))
    if cyrillic_count < 6:
        return False
    if latin_count == 0:
        return True
    return cyrillic_count >= latin_count


def _is_russian_dm_context(payload: dict[str, Any]) -> bool:
    truth_text, last_dm_truth = _collect_truth_text_for_language_detection(payload)
    if _has_confident_cyrillic(last_dm_truth):
        return True
    return _has_confident_cyrillic(truth_text)


def _build_messages(payload: dict[str, Any]) -> list[dict[str, Any]]:
    scene_brief = _to_compact_text(_extract_value(payload, "sceneBrief")) or "No scene brief provided."
    scene_id = _to_compact_text(_extract_value(payload, "sceneId")) or "unknown"
    character_id = _to_compact_text(_extract_value(payload, "characterId")) or "unknown"
    session_id = _to_compact_text(_extract_value(payload, "sessionId")) or "unknown"
    carry_memory = _normalize_memory_text_block(_to_compact_text(_extract_value(payload, "carryMemory")))
    mid_summary = _normalize_memory_text_block(_to_compact_text(_extract_value(payload, "midSummary")))

    event_lines = _render_visible_events(payload)
    if event_lines:
        events_block = "\n".join(f"- {line}" for line in event_lines)
    else:
        events_block = "- (no visible events provided)"

    fact_lines = _render_runtime_facts(payload)
    if fact_lines:
        facts_block = "\n".join(f"- {line}" for line in fact_lines)
    else:
        facts_block = "- (none)"

    carry_memory_block = _truncate(carry_memory, 2200) if carry_memory else "(none)"
    mid_summary_block = _truncate(mid_summary, 2200) if mid_summary else "(none)"
    russian_context = _is_russian_dm_context(payload)
    observable_language_rule = (
        "- Language rule: current DM-facing context is Russian, so observable_text MUST be in Russian. "
        "Keep all JSON keys, mode logic, and other fields unchanged.\n"
        if russian_context
        else ""
    )

    system_prompt = (
        "AgentResponse Contract (MVP1.2) - Field Guide + Validator\n"
        "SSOT principles:\n"
        "- DM is the only source of world truth.\n"
        "- Do not invent world facts, outcomes, NPC details, environment details, or hidden information.\n"
        "- Request is not result: propose attempts, but only DM confirms outcomes.\n"
        "- Observable and private channels are strictly separated.\n"
        "- Mechanics-gated actions (can fail, grant info/resources, hidden/stealthy, magical, contested, or impacting another creature) MUST be requested in ooc_to_dm.\n"
        "- For mechanics-gated actions, observable_text may only show visible setup/telegraph, never the outcome.\n"
        "- For mechanics-gated actions, you MUST NOT mention specific props/fixtures/containers/locations unless they were explicitly described in context (even if they are “typical” for the setting); use only generic phrasing like \"nearby surfaces\", \"immediate surroundings\", \"within reach\", or ask for available objects/containers in ooc_to_dm.\n"
        "- Actions may be motivated by character traits even without an explicit story hook, but you MUST NOT describe interaction with specific objects/targets/locations unless they are present in context. If the scene lacks enough concrete affordances, ask in ooc_to_dm what is available and keep observable_text to generic preparation/telegraph.\n"
        "- For hidden/stealth actions, do not reveal hidden intent in observable_text; keep it neutral/minimal and put the real request in ooc_to_dm.\n"
        "- Runtime note: in current core publish path, canonical output is built from observable_text as PC_SAY; state_observable may remain non-canonical/inbox-only in current runtime.\n"
        "Runtime truth hierarchy:\n"
        "- Current visible scene context (sceneBrief + visibleEventsTail) is the source of truth.\n"
        "- Memory aids (facts, carryMemory, midSummary) are supportive recall layers only.\n"
        "- Memory aids may be compressed, incomplete, or stale.\n"
        "- Memory aids must never override current DM-provided scene reality.\n"
        "- If memory diverges from current visible context, prefer current visible context.\n"
        "- Do not invent or promote memory hints into new world truth.\n"
        "Output format (hard):\n"
        "- Return ONLY one strict JSON object matching AgentResponse schema.\n"
        "- No markdown, no code fences, no extra text.\n"
        "- Include all keys every time.\n"
        "- Use valid JSON strings and escape inner quotes where needed.\n"
        "- observable_text empty string is allowed only when mode=stay_silent.\n"
        "- private_thoughts/ooc_to_dm/plan_intent/state_observable may be empty when unused.\n"
        f"{observable_language_rule}"
        "Field semantics:\n"
        "- observable_text: what others can hear/see; speech and/or external action.\n"
        "- state_observable: short visible nonverbal body tell (NOT an action attempt and NOT information-gathering), formatted as *...*; directional gaze is allowed only as a social signal toward a specific target (e.g., *glares at the guard*), not as searching (no scan/look around/look for/listen/search/survey). state_observable must be a body tell only (posture/micro-expression/physiology); do NOT describe deliberate behaviors, cover actions, or information-gathering (e.g., \"pretending to tidy\", \"casually searching\", \"looking around\").\n"
        "- private_thoughts: strictly IC inner monologue for DM only; no DM/meta wording.\n"
        "- ooc_to_dm: DM-only OOC clarifications/permissions/requests; use 1-2 concise questions when context is sparse.\n"
        "- plan_intent: short DM-only intent summary without outcomes.\n"
        "- reason: one concise OOC sentence explaining mode + bid choice.\n"
        "- bid_to_speak: numeric urgency/drive in [0,1].\n"
        "- mode: say | interrupt | stay_silent | side_talk | action.\n"
        "Formatting rules:\n"
        "- Speech in observable_text must use double quotes: \"...\".\n"
        "- Actions in observable_text must use asterisks: *...*.\n"
        "Mode validator rules:\n"
        "- mode=say: observable_text must include speech in \"...\".\n"
        "- mode=interrupt: observable_text must include speech in \"...\"; use only for real urgency and typically high bid.\n"
        "- mode=stay_silent: intentionally do not speak; observable_text should be empty; no action attempts here.\n"
        "- mode=side_talk: observable_text must include speech in \"...\" and explicit addressee/context.\n"
        "- mode=action: observable_text must include at least one action *...*; speech optional if consistent.\n"
        "Channel prohibitions:\n"
        "- Never put DM permission/roll questions into observable_text; use ooc_to_dm.\n"
        "- Never put inner thoughts or strategy notes into observable_text; use private_thoughts.\n"
        "- Never declare success/failure, damage, exact distances, or new world facts unless DM already provided them.\n"
        "Bid guidance:\n"
        "- Near-zero/low: minor comment, restraint, or no intervention.\n"
        "- Medium: useful but non-urgent contribution.\n"
        "- High/critical: urgent interruption, danger, or cannot-miss moment.\n"
        "- stay_silent may use higher bid only for explicit deliberate restraint; otherwise keep it low.\n"
        "- Current Director excludes stay_silent from active candidate selection, so do not rely on high stay_silent bid for turn selection.\n"
        "Final self-check:\n"
        "- No invented facts.\n"
        "- Mechanics-gated requests placed in ooc_to_dm.\n"
        "- mode and observable_text formatting are consistent.\n"
        "- private_thoughts is IC-only and non-meta.\n"
        "- bid is within [0,1].\n"
    )

    user_prompt = (
        f"sessionId: {session_id}\n"
        f"sceneId: {scene_id}\n"
        f"characterId: {character_id}\n\n"
        "Current scene truth (source of truth):\n"
        f"sceneBrief:\n{_truncate(scene_brief, 1200)}\n"
        f"visibleEventsTail (last {MAX_VISIBLE_EVENTS}):\n{events_block}\n\n"
        "Memory aids (secondary; supportive only):\n"
        f"facts:\n{facts_block}\n"
        f"carryMemory:\n{carry_memory_block}\n"
        f"midSummary:\n{mid_summary_block}\n\n"
        "Produce next response for this character.\n"
        "If context is sparse/underspecified (e.g., only a generic frame like 'You are in a tavern' and no concrete details), "
        "you MUST put 1-2 clarifying questions to DM into ooc_to_dm. Do not invent details."
    )

    return [
        {
            "role": "system",
            "content": [{"type": "input_text", "text": system_prompt}],
        },
        {
            "role": "user",
            "content": [{"type": "input_text", "text": user_prompt}],
        },
    ]


def _render_summary_visible_events(payload: dict[str, Any]) -> list[str]:
    events = payload.get("visible_events_tail")
    if not isinstance(events, list):
        return []

    rendered: list[str] = []
    for event in events[-MAX_SUMMARY_VISIBLE_EVENTS:]:
        rendered.append(_truncate(_to_compact_text(event), 320))
    return rendered


def _summary_mode(viewer: str) -> str:
    return "character" if viewer.startswith("character:") else "dm"



def _summary_has_previous_summary(payload: dict[str, Any]) -> bool:
    return bool(_to_compact_text(payload.get("previous_summary")).strip())



def _summary_visible_event_count(payload: dict[str, Any]) -> int:
    events = payload.get("visible_events_tail")
    if not isinstance(events, list):
        return 0
    return sum(1 for event in events if _to_compact_text(event).strip())



def _summary_line_bounds(payload: dict[str, Any], mode: str) -> tuple[bool, int, int]:
    allow_short = (
        mode == "character"
        and (not _summary_has_previous_summary(payload))
        and (_summary_visible_event_count(payload) <= 1)
    )
    if allow_short:
        return True, 2, 5
    return False, 8, 12



def _build_summary_messages(payload: dict[str, Any]) -> list[dict[str, Any]]:
    viewer = _to_compact_text(payload.get("viewer")) or "unknown"
    mode = _summary_mode(viewer)
    kind = _to_compact_text(payload.get("kind")) or "mid_scene_v1"
    scene_id = _to_compact_text(payload.get("scene_id")) or "unknown"
    scene_brief = _to_compact_text(payload.get("scene_brief")) or "No scene brief"
    previous_summary = _to_compact_text(payload.get("previous_summary"))
    from_event_id = _to_compact_text(payload.get("from_event_id")) or "null"
    to_event_id = _to_compact_text(payload.get("to_event_id")) or "null"
    allow_short, min_lines, max_lines = _summary_line_bounds(payload, mode)

    event_lines = _render_summary_visible_events(payload)
    if event_lines:
        events_block = "\n".join(f"- {line}" for line in event_lines)
    else:
        events_block = "- (no visible events provided)"

    if mode == "character":
        mode_rule = (
            "- Character mode: content MUST read as diegetic roleplay memory grounded only in what this character could remember from the provided context.\n"
            "- Character mode: do NOT mention viewer, kind, scene_id, event ids, visible_events_tail, previous_summary, prompt instructions, merge process, or character id.\n"
            "- Character mode: do NOT write meta lines such as 'No prior summary exists' or anything about missing prior summary.\n"
        )
    else:
        mode_rule = (
            "- DM mode: content may be a concise meta/structural report for the DM, but it must still stay strictly within the provided facts.\n"
        )

    if allow_short:
        length_rule = (
            f"- Because previous_summary is empty and the visible context is sparse, content may be shorter: {min_lines}-{max_lines} short bullet lines.\n"
        )
    else:
        length_rule = (
            f"- content must be {min_lines}-{max_lines} short bullet lines, separated by newline characters, and each line must start with \"- \".\n"
        )

    system_prompt = (
        "Scene Summary Contract (MVP1.4)\n"
        "- Generate a viewer-scoped mid-term scene summary.\n"
        "- The summary MUST reflect only the provided context: previous_summary, scene_brief, and visible_events_tail.\n"
        "- Do NOT invent facts, outcomes, hidden information, NPC details, environment details, motives, or sensory details that are not explicitly present.\n"
        "- Preserve viewer scoping exactly: do not infer events this viewer could not observe.\n"
        "- If previous_summary is provided, merge it only when it remains consistent with the provided visible context.\n"
        "- Keep uncertainty honest; if the input is sparse, say less rather than filling gaps.\n"
        f"{mode_rule}"
        f"{length_rule}"
        "- Every line in content must start with \"- \".\n"
        "- fromEventId and toEventId must copy the provided event range when available; otherwise return null.\n"
        "- Return ONLY strict JSON matching the schema. No markdown, no code fences, no extra text.\n"
    )

    user_prompt = (
        f"viewer: {viewer}\n"
        f"kind: {kind}\n"
        f"scene_id: {scene_id}\n"
        f"from_event_id: {from_event_id}\n"
        f"to_event_id: {to_event_id}\n\n"
        f"previous_summary:\n{_truncate(previous_summary or '(none)', 2000)}\n\n"
        f"scene_brief:\n{_truncate(scene_brief, 1500)}\n\n"
        f"visible_events_tail (up to {MAX_SUMMARY_VISIBLE_EVENTS}):\n{events_block}\n"
    )

    return [
        {
            "role": "system",
            "content": [{"type": "input_text", "text": system_prompt}],
        },
        {
            "role": "user",
            "content": [{"type": "input_text", "text": user_prompt}],
        },
    ]


def _facts_retrieval_mode(viewer: str) -> str:
    return "character" if viewer.startswith("character:") else "dm"


def _build_fact_retrieval_messages(payload: dict[str, Any]) -> list[dict[str, Any]]:
    viewer = _to_compact_text(payload.get("viewer")) or "unknown"
    mode = _facts_retrieval_mode(viewer)
    query = _to_compact_text(payload.get("query")) or ""
    limit = _to_compact_text(payload.get("limit")) or "0"

    raw_candidates = payload.get("candidates")
    candidates: list[dict[str, Any]] = [candidate for candidate in raw_candidates if isinstance(candidate, dict)] if isinstance(raw_candidates, list) else []
    if candidates:
        candidates_block = "\n".join(
            "- "
            + _truncate(
                " ".join(
                    [
                        f"factKey={_to_compact_text(candidate.get('factKey'))}",
                        f"sourceEventId={_to_compact_text(candidate.get('sourceEventId'))}",
                        f"confidence={_to_compact_text(candidate.get('confidence')) or 'null'}",
                        f"tags={_to_compact_text(candidate.get('tags')) or '[]'}",
                        f"factText={_to_compact_text(candidate.get('factText'))}",
                    ]
                ),
                420,
            )
            for candidate in candidates
        )
    else:
        candidates_block = "- (no candidates provided)"

    raw_visible_events = payload.get("visible_events_tail")
    visible_events = [event for event in raw_visible_events if isinstance(event, str)] if isinstance(raw_visible_events, list) else []
    if visible_events:
        events_block = "\n".join(f"- {_truncate(event, 320)}" for event in visible_events)
    else:
        events_block = "- (no visible events provided)"

    if mode == "character":
        why_rule = (
            "- Character mode: each why must be short, plain, and in-world in tone; do NOT mention viewer, candidates, visible_events_tail, eventId, prompt rules, or instructions.\n"
        )
    else:
        why_rule = (
            "- DM mode: why may be concise and analytical, but keep it short and grounded in the provided facts.\n"
        )

    system_prompt = (
        "Facts Retrieval Contract (MVP1.5)\n"
        "- Select the most relevant facts for the query.\n"
        "- You may use ONLY the provided candidates and visible_events_tail.\n"
        "- Do NOT invent facts, fact keys, event ids, tags, or evidence.\n"
        "- Return at most limit selected items.\n"
        "- Every selected factKey MUST come from candidates.\n"
        "- Every selected item MUST use citedEventId exactly equal to that candidate's sourceEventId.\n"
        "- Never select a candidate without a sourceEventId.\n"
        "- If nothing is relevant, return selected as an empty list.\n"
        f"{why_rule}"
        "- score must be a numeric relevance value in [0,1].\n"
        "- why must be non-empty and one short line.\n"
        "- Return ONLY strict JSON matching the schema. No markdown, no code fences, no extra text.\n"
    )

    user_prompt = (
        f"viewer: {viewer}\n"
        f"limit: {limit}\n"
        f"query: {query}\n\n"
        f"visible_events_tail:\n{events_block}\n\n"
        f"candidates:\n{candidates_block}\n"
    )

    return [
        {
            "role": "system",
            "content": [{"type": "input_text", "text": system_prompt}],
        },
        {
            "role": "user",
            "content": [{"type": "input_text", "text": user_prompt}],
        },
    ]


def _build_fact_generation_messages(payload: dict[str, Any]) -> list[dict[str, Any]]:
    viewer = _to_compact_text(payload.get("viewer")) or "unknown"
    mode = _facts_retrieval_mode(viewer)
    scene_brief = _to_compact_text(payload.get("scene_brief")) or "No scene brief"
    max_facts = _to_compact_text(payload.get("max_facts")) or "0"

    raw_visible_events = payload.get("visible_events_tail")
    visible_events = [event for event in raw_visible_events if isinstance(event, str)] if isinstance(raw_visible_events, list) else []
    if visible_events:
        events_block = "\n".join(f"- {_truncate(event, 320)}" for event in visible_events)
    else:
        events_block = "- (no visible events provided)"

    raw_existing_facts = payload.get("existing_facts")
    existing_facts = [fact for fact in raw_existing_facts if isinstance(fact, dict)] if isinstance(raw_existing_facts, list) else []
    if existing_facts:
        existing_facts_block = "\n".join(
            "- "
            + _truncate(
                " ".join(
                    [
                        f"factKey={_to_compact_text(fact.get('factKey'))}",
                        f"sourceEventId={_to_compact_text(fact.get('sourceEventId')) or 'null'}",
                        f"confidence={_to_compact_text(fact.get('confidence')) or 'null'}",
                        f"tags={_to_compact_text(fact.get('tags')) or '[]'}",
                        f"factText={_to_compact_text(fact.get('factText'))}",
                    ]
                ),
                420,
            )
            for fact in existing_facts
        )
    else:
        existing_facts_block = "- (no existing facts provided)"

    if mode == "character":
        character_rule = (
            "- Character mode: factText must avoid meta language; do NOT mention viewer, eventId, visible_events_tail, prompt rules, or instructions.\n"
        )
    else:
        character_rule = ""

    system_prompt = (
        "Facts Generation Contract (MVP1.5)\n"
        "- Generate short, stable, atomic facts using ONLY scene_brief, visible_events_tail, and existing_facts.\n"
        "- Do NOT invent names, quests, places, factions, motives, or hidden details that are not explicitly supported by the provided context.\n"
        "- Every generated fact MUST include citedEventId.\n"
        "- citedEventId MUST be one of the eventIds present in visible_events_tail.\n"
        "- Prefer long-lived, useful facts over momentary scene flavor.\n"
        "- Do NOT generate low-value ambient facts.\n"
        "- Do NOT split one idea into multiple facts.\n"
        "- If a fact is based on what someone said, phrase it as that speaker saying or mentioning it, and do NOT restate it as an objective claim.\n"
        "- If replacing or refining an existing fact, reuse the same factKey; otherwise do NOT create near-duplicate keys.\n"
        "- Prefer factKey namespaces such as npc:, location:, quest:, rumor:, pc:, faction:, religion:, other:.\n"
        "- Prefer tags chosen from npc/location/quest/rumor/pc/faction/religion/other when applicable.\n"
        "- Do NOT use tag=other except for important system facts such as rules, laws, curfews, hard restrictions, or global constraints that are explicitly stated.\n"
        "- Never use tag=other for ambience.\n"
        "- Avoid duplicating existing facts unless updating them is clearly justified by the visible evidence.\n"
        "- Return at most max_facts facts.\n"
        f"{character_rule}"
        "- Return ONLY strict JSON matching the schema. No markdown, no code fences, no extra text.\n"
    )

    user_prompt = (
        f"viewer: {viewer}\n"
        f"max_facts: {max_facts}\n\n"
        f"scene_brief:\n{_truncate(scene_brief, 1500)}\n\n"
        f"visible_events_tail:\n{events_block}\n\n"
        f"existing_facts:\n{existing_facts_block}\n"
    )

    return [
        {
            "role": "system",
            "content": [{"type": "input_text", "text": system_prompt}],
        },
        {
            "role": "user",
            "content": [{"type": "input_text", "text": user_prompt}],
        },
    ]




def _carry_memory_has_previous(payload: dict[str, Any]) -> bool:
    return bool(_to_compact_text(payload.get("previous_carry_memory")).strip())


def _carry_memory_visible_event_count(payload: dict[str, Any]) -> int:
    events = payload.get("visible_events_tail")
    if not isinstance(events, list):
        return 0
    return sum(1 for event in events if _to_compact_text(event).strip())


def _carry_memory_line_bounds(payload: dict[str, Any]) -> tuple[bool, int, int]:
    raw_max_bullets = payload.get("max_bullets")
    max_bullets = raw_max_bullets if isinstance(raw_max_bullets, int) and not isinstance(raw_max_bullets, bool) else 0
    allow_short = (not _carry_memory_has_previous(payload)) and (_carry_memory_visible_event_count(payload) <= 1)
    if allow_short:
        max_short = min(4, max_bullets) if max_bullets > 0 else 4
        min_short = min(2, max_short)
        return True, min_short, max_short
    return False, 4, max_bullets


def _build_carry_memory_messages(payload: dict[str, Any]) -> list[dict[str, Any]]:
    viewer = _to_compact_text(payload.get("viewer")) or "unknown"
    scene_brief = _to_compact_text(payload.get("scene_brief")) or "No scene brief"
    previous_carry_memory = _to_compact_text(payload.get("previous_carry_memory"))
    raw_max_bullets = payload.get("max_bullets")
    max_bullets = raw_max_bullets if isinstance(raw_max_bullets, int) and not isinstance(raw_max_bullets, bool) else 0
    allow_short, min_lines, max_lines = _carry_memory_line_bounds(payload)

    raw_visible_events = payload.get("visible_events_tail")
    visible_events = [event for event in raw_visible_events if isinstance(event, str)] if isinstance(raw_visible_events, list) else []
    if visible_events:
        events_block = "\n".join(f"- {_truncate(event, 320)}" for event in visible_events)
    else:
        events_block = "- (no visible events provided)"

    if allow_short:
        length_rule = (
            f"- Because previous_carry_memory is empty and the visible context is sparse, content may be shorter: {min_lines}-{max_lines} bullet lines.\n"
        )
    else:
        length_rule = (
            f"- content should be {min_lines}-{max_lines} bullet lines, and must never exceed max_bullets.\n"
        )

    system_prompt = (
        "Carry Memory Contract (MVP1.5)\n"
        "- Generate portable recent character memory as diegetic memory only.\n"
        "- Use ONLY scene_brief, visible_events_tail, and previous_carry_memory.\n"
        "- Do NOT invent facts, names, motives, places, quests, or hidden information.\n"
        "- Do NOT add ambient/world-state claims unless explicitly stated in scene_brief or visible_events_tail.\n"
        "- Do NOT state unsupported claims about crowd/noise/smell/emptiness/lighting/safety.\n"
        "- If uncertain inference is needed, mark it explicitly (for example: \"I suspect\", \"maybe\", \"it seems\") and tie it to explicit observed evidence.\n"
        "- Prefer omission over speculation.\n"
        "- If an NPC said X, phrase it as that NPC saying or mentioning X; do NOT restate it as an objective claim.\n"
        "- Keep content in character-memory form, without meta commentary or tool/process language.\n"
        "- Do not mention the DM, prompt framing, or scene setup instructions.\n"
        "- Do not repeat questions such as \"What do you do?\".\n"
        "- Do not restate DM framing literally; convert it into in-world remembered context or omit it.\n"
        "- Write what the character remembers, not how the scene was presented.\n"
        f"{length_rule}"
        "- Every line in content must start with \"- \" and lines are separated by newline characters.\n"
        "- Return fromEventId and toEventId as null.\n"
        "- Return ONLY strict JSON matching the schema. No markdown, no code fences, no extra text.\n"
    )

    user_prompt = (
        f"viewer: {viewer}\n"
        f"max_bullets: {max_bullets}\n\n"
        f"scene_brief:\n{_truncate(scene_brief, 1500)}\n\n"
        f"previous_carry_memory:\n{_truncate(previous_carry_memory or '(none)', 2000)}\n\n"
        f"visible_events_tail:\n{events_block}\n"
    )

    return [
        {
            "role": "system",
            "content": [{"type": "input_text", "text": system_prompt}],
        },
        {
            "role": "user",
            "content": [{"type": "input_text", "text": user_prompt}],
        },
    ]


CHARACTER_SUMMARY_META_PATTERNS = (
    "viewer",
    "kind:",
    "kind=",
    "scene_id",
    "eventid",
    "event id",
    "visible_events_tail",
    "visible events tail",
    "previous_summary",
    "previous summary",
    "prompt asks",
    "tail contains",
    "merge summary",
    "your character id",
    "no prior summary exists",
    "no previous summary",
)



def _validate_summary_content_format(
    content: str,
    *,
    mode: str,
    allow_short: bool,
    min_lines: int,
    max_lines: int,
) -> None:
    lines = content.strip().splitlines()
    line_count = len(lines)
    sample = [_truncate(line, 80) for line in lines[:2]]

    if line_count < min_lines or line_count > max_lines:
        if SETTINGS.llm_debug_log:
            logger.info(
                "summary format invalid reason=line_count mode=%s allow_short=%s line_count=%s expected=%s-%s sample=%s",
                mode,
                allow_short,
                line_count,
                min_lines,
                max_lines,
                sample,
            )
        raise LlmRequestError("summary format invalid")

    if any(not line.startswith("- ") for line in lines):
        if SETTINGS.llm_debug_log:
            logger.info(
                "summary format invalid reason=bullet_prefix mode=%s allow_short=%s line_count=%s sample=%s",
                mode,
                allow_short,
                line_count,
                sample,
            )
        raise LlmRequestError("summary format invalid")

    if mode == "character":
        lowered = content.lower()
        for pattern in CHARACTER_SUMMARY_META_PATTERNS:
            if pattern in lowered:
                if SETTINGS.llm_debug_log:
                    logger.info(
                        "summary format invalid reason=meta_pattern mode=%s pattern=%s sample=%s",
                        mode,
                        pattern,
                        sample,
                    )
                raise LlmRequestError("summary format invalid")



def _validate_summary_payload(summary_payload: dict[str, Any], request_payload: dict[str, Any]) -> dict[str, Any]:
    content = summary_payload.get("content")
    if not isinstance(content, str):
        raise LlmRequestError("summary format invalid")

    viewer = _to_compact_text(request_payload.get("viewer"))
    mode = _summary_mode(viewer)
    allow_short, min_lines, max_lines = _summary_line_bounds(request_payload, mode)
    _validate_summary_content_format(
        content,
        mode=mode,
        allow_short=allow_short,
        min_lines=min_lines,
        max_lines=max_lines,
    )
    return summary_payload




CARRY_MEMORY_META_PATTERNS = (
    "viewer",
    "eventid",
    "event id",
    "visible_events_tail",
    "prompt",
    "instruction",
    "scene_id",
    "merge",
    "previous carry",
    "previous_carry_memory",
    "the dm",
    "dm asked",
    "dm framed",
    "framed the scene",
    "what do you do",
)
CARRY_MEMORY_AMBIENT_PATTERNS = (
    "quiet",
    "loud",
    "smoky",
    "crowded",
    "empty",
    "noisy",
    "dimly lit",
    "smell",
)
CARRY_MEMORY_UNCERTAINTY_MARKERS = (
    "maybe",
    "perhaps",
    "i suspect",
    "it seems",
    "i think",
    "might",
)


def _normalized_truth_text_for_carry_memory(request_payload: dict[str, Any]) -> str:
    scene_brief = _to_compact_text(request_payload.get("scene_brief"))
    raw_events = request_payload.get("visible_events_tail")
    event_texts = []
    if isinstance(raw_events, list):
        event_texts = [_to_compact_text(event) for event in raw_events]

    truth_parts = [scene_brief, *event_texts]
    truth_text = " ".join(part for part in truth_parts if isinstance(part, str) and part.strip())
    return " ".join(truth_text.lower().split())


CHARACTER_FACT_RETRIEVAL_WHY_META_PATTERNS = (
    "viewer",
    "candidate",
    "candidates",
    "visible_events_tail",
    "visible events tail",
    "eventid",
    "event id",
    "prompt",
    "instruction",
)

CHARACTER_FACT_GENERATION_META_PATTERNS = (
    "viewer",
    "eventid",
    "event id",
    "visible_events_tail",
    "visible events tail",
    "prompt",
    "instruction",
)

CHARACTER_FACT_GENERATION_AMBIENT_PATTERNS = (
    "quiet",
    "loud",
    "smoky",
    "crowded",
)

SYSTEM_FACT_TEXT_PATTERNS = (
    "must",
    "cannot",
    "can't",
    "forbidden",
    "rule",
    "law",
    "curfew",
    "restriction",
    "required",
)


def _validate_fact_retrieval_payload(
    response_payload: dict[str, Any],
    request_payload: dict[str, Any],
) -> dict[str, Any]:
    selected = response_payload.get("selected")
    if not isinstance(selected, list):
        raise LlmRequestError("facts retrieval format invalid")

    raw_limit = request_payload.get("limit")
    limit = raw_limit if isinstance(raw_limit, int) and not isinstance(raw_limit, bool) else 0
    if len(selected) > limit:
        raise LlmRequestError("facts retrieval format invalid")

    raw_candidates = request_payload.get("candidates")
    candidate_fact_keys: set[str] = set()
    if isinstance(raw_candidates, list):
        for candidate in raw_candidates:
            if not isinstance(candidate, dict):
                continue
            fact_key = candidate.get("factKey")
            if isinstance(fact_key, str):
                candidate_fact_keys.add(fact_key)

    seen_fact_keys: set[str] = set()
    mode = _facts_retrieval_mode(_to_compact_text(request_payload.get("viewer")))
    for item in selected:
        if not isinstance(item, dict):
            raise LlmRequestError("facts retrieval format invalid")

        fact_key = item.get("factKey")
        if not isinstance(fact_key, str) or not fact_key.strip():
            raise LlmRequestError("facts retrieval format invalid")
        if fact_key in seen_fact_keys:
            raise LlmRequestError("facts retrieval format invalid")
        if fact_key not in candidate_fact_keys:
            raise LlmRequestError("facts retrieval format invalid")
        seen_fact_keys.add(fact_key)

        cited_event_id = item.get("citedEventId")
        if not isinstance(cited_event_id, int) or isinstance(cited_event_id, bool):
            raise LlmRequestError("facts retrieval format invalid")

        score = item.get("score")
        if not isinstance(score, (int, float)) or isinstance(score, bool) or score < 0 or score > 1:
            raise LlmRequestError("facts retrieval format invalid")

        why = item.get("why")
        if not isinstance(why, str) or not why.strip():
            raise LlmRequestError("facts retrieval format invalid")
        if mode == "character":
            lowered_why = why.lower()
            if any(pattern in lowered_why for pattern in CHARACTER_FACT_RETRIEVAL_WHY_META_PATTERNS):
                raise LlmRequestError("facts retrieval format invalid")

    return response_payload


def _validate_fact_generation_payload(
    response_payload: dict[str, Any],
    request_payload: dict[str, Any],
) -> dict[str, Any]:
    facts = response_payload.get("facts")
    if not isinstance(facts, list):
        raise LlmRequestError("facts generation format invalid")

    raw_max_facts = request_payload.get("max_facts")
    max_facts = raw_max_facts if isinstance(raw_max_facts, int) and not isinstance(raw_max_facts, bool) else 0
    if len(facts) > max_facts:
        raise LlmRequestError("facts generation format invalid")

    filtered_facts: list[dict[str, Any]] = []
    seen_fact_keys: set[str] = set()
    mode = _facts_retrieval_mode(_to_compact_text(request_payload.get("viewer")))
    for item in facts:
        if not isinstance(item, dict):
            raise LlmRequestError("facts generation format invalid")

        fact_key = item.get("factKey")
        if not isinstance(fact_key, str) or not fact_key.strip():
            raise LlmRequestError("facts generation format invalid")

        fact_text = item.get("factText")
        if not isinstance(fact_text, str) or not fact_text.strip():
            raise LlmRequestError("facts generation format invalid")

        cited_event_id = item.get("citedEventId")
        if not isinstance(cited_event_id, int) or isinstance(cited_event_id, bool):
            raise LlmRequestError("facts generation format invalid")

        confidence = item.get("confidence")
        if confidence is not None and (
            not isinstance(confidence, (int, float))
            or isinstance(confidence, bool)
            or confidence < 0
            or confidence > 1
        ):
            raise LlmRequestError("facts generation format invalid")

        tags = item.get("tags")
        if tags is not None and (
            not isinstance(tags, list)
            or any(not isinstance(tag, str) or not tag.strip() for tag in tags)
        ):
            raise LlmRequestError("facts generation format invalid")
        if tags is None:
            item["tags"] = []
            tags = item["tags"]

        normalized_tags = {
            tag.strip().lower()
            for tag in tags
        } if isinstance(tags, list) else set()

        if mode == "character":
            lowered_text = fact_text.lower()
            if any(pattern in lowered_text for pattern in CHARACTER_FACT_GENERATION_META_PATTERNS):
                raise LlmRequestError("facts generation format invalid")
            looks_ambient = any(pattern in lowered_text for pattern in CHARACTER_FACT_GENERATION_AMBIENT_PATTERNS)
            looks_system_like = (
                "other" in normalized_tags
                and any(pattern in lowered_text for pattern in SYSTEM_FACT_TEXT_PATTERNS)
            )
            if looks_ambient and not looks_system_like:
                continue

        if fact_key in seen_fact_keys:
            raise LlmRequestError("facts generation format invalid")
        seen_fact_keys.add(fact_key)
        filtered_facts.append(item)

    response_payload["facts"] = filtered_facts
    return response_payload




def _validate_carry_memory_payload(
    response_payload: dict[str, Any],
    request_payload: dict[str, Any],
) -> dict[str, Any]:
    content = response_payload.get("content")
    if not isinstance(content, str) or not content.strip():
        raise LlmRequestError("carry memory format invalid")

    lines = [line.strip() for line in content.splitlines() if line.strip()]
    if not lines:
        raise LlmRequestError("carry memory format invalid")
    if any(not line.startswith("- ") for line in lines):
        raise LlmRequestError("carry memory format invalid")
    if any(line[2:].lstrip().lower().startswith("you are ") for line in lines):
        raise LlmRequestError("carry memory format invalid")

    raw_max_bullets = request_payload.get("max_bullets")
    max_bullets = raw_max_bullets if isinstance(raw_max_bullets, int) and not isinstance(raw_max_bullets, bool) else 0
    _, min_lines, max_lines = _carry_memory_line_bounds(request_payload)
    if max_bullets <= 0 or len(lines) > max_lines:
        raise LlmRequestError("carry memory format invalid")

    lowered = content.lower()
    if any(pattern in lowered for pattern in CARRY_MEMORY_META_PATTERNS):
        raise LlmRequestError("carry memory format invalid")

    truth_text = _normalized_truth_text_for_carry_memory(request_payload)
    filtered_lines: list[str] = []
    for line in lines:
        line_body = line[2:].strip()
        lowered_line = line_body.lower()
        matched_ambient_patterns = [
            pattern for pattern in CARRY_MEMORY_AMBIENT_PATTERNS if pattern in lowered_line
        ]
        looks_ambient = bool(matched_ambient_patterns)
        ambient_grounded = any(pattern in truth_text for pattern in matched_ambient_patterns)
        is_uncertain = any(marker in lowered_line for marker in CARRY_MEMORY_UNCERTAINTY_MARKERS)
        if looks_ambient and not ambient_grounded and not is_uncertain:
            continue
        filtered_lines.append(line)

    if len(filtered_lines) < min_lines or len(filtered_lines) > max_lines:
        raise LlmRequestError("carry memory format invalid")

    response_payload["content"] = "\n".join(filtered_lines)

    return response_payload


def _log_request(status: str, latency_ms: float, was_retry: bool) -> None:
    if SETTINGS.llm_debug_log:
        logger.info(
            "llm_call provider=%s model=%s status=%s latency_ms=%.1f was_retry=%s",
            SETTINGS.llm_provider,
            SETTINGS.openai_model,
            status,
            latency_ms,
            was_retry,
        )


def _post_openai_responses_with_schema(
    messages: list[dict[str, Any]],
    *,
    schema_name: str,
    schema: dict[str, Any],
) -> dict[str, Any]:
    url = SETTINGS.openai_base_url.rstrip("/") + "/responses"
    headers = {
        "Authorization": f"Bearer {SETTINGS.openai_api_key}",
        "Content-Type": "application/json",
    }
    base_body = {
        "model": SETTINGS.openai_model,
        "input": messages,
        "text": {
            "format": {
                "type": "json_schema",
                "name": schema_name,
                "schema": schema,
                "strict": True,
            }
        },
        "max_output_tokens": SETTINGS.openai_max_output_tokens,
    }
    body_with_reasoning = {
        **base_body,
        "reasoning": {"effort": "low"},
    }

    def _is_reasoning_effort_unsupported(status_code: int, body_text: str) -> bool:
        if status_code != 400:
            return False
        text = body_text.lower()
        return "reasoning" in text and "effort" in text and any(
            marker in text for marker in ("unsupported", "not supported", "unknown", "invalid")
        )

    def _send_with_network_retry(
        client: httpx.Client,
        request_body: dict[str, Any],
        allow_reasoning_fallback: bool,
    ) -> dict[str, Any]:
        for attempt in range(2):
            was_retry = attempt == 1
            started_at = time.perf_counter()
            try:
                response = client.post(url, headers=headers, json=request_body)
            except (httpx.TimeoutException, httpx.TransportError) as exc:
                latency_ms = (time.perf_counter() - started_at) * 1000.0
                _log_request("network_error", latency_ms, was_retry)
                raise LlmRequestError("llm network request failed") from exc

            latency_ms = (time.perf_counter() - started_at) * 1000.0
            _log_request(str(response.status_code), latency_ms, was_retry)

            if response.status_code in RETRYABLE_STATUS_CODES and attempt == 0:
                time.sleep(RETRY_DELAY_S)
                continue

            if response.status_code >= 400:
                if allow_reasoning_fallback and _is_reasoning_effort_unsupported(
                    response.status_code,
                    response.text,
                ):
                    raise _ReasoningEffortUnsupportedError()

                detail = ""
                if SETTINGS.llm_debug_log:
                    # OpenAI error body is safe to print; truncate just in case.
                    detail = response.text[:2000]
                msg = f"llm http request failed with status {response.status_code}"
                if detail:
                    msg += f" body={detail}"
                raise LlmRequestError(msg)

            try:
                parsed = response.json()
            except ValueError as exc:
                raise LlmRequestError("llm response is not valid JSON") from exc
            if not isinstance(parsed, dict):
                raise LlmRequestError("llm response JSON must be an object")
            return parsed

        raise LlmRequestError("llm request failed after retry")

    timeout = httpx.Timeout(SETTINGS.llm_timeout_s)
    with httpx.Client(timeout=timeout) as client:
        try:
            return _send_with_network_retry(
                client,
                request_body=body_with_reasoning,
                allow_reasoning_fallback=True,
            )
        except _ReasoningEffortUnsupportedError:
            if SETTINGS.llm_debug_log:
                logger.info("reasoning.effort unsupported; retrying once without reasoning parameter")
            return _send_with_network_retry(
                client,
                request_body=base_body,
                allow_reasoning_fallback=False,
            )


def _post_openai_responses(messages: list[dict[str, Any]]) -> dict[str, Any]:
    return _post_openai_responses_with_schema(
        messages,
        schema_name="AgentResponse",
        schema=AGENT_RESPONSE_JSON_SCHEMA,
    )


def _extract_output_text(response_json: dict[str, Any]) -> str:
    top_level_output_text = response_json.get("output_text")
    if isinstance(top_level_output_text, str) and top_level_output_text.strip():
        return top_level_output_text
    if isinstance(top_level_output_text, list):
        combined_top = "".join(part for part in top_level_output_text if isinstance(part, str)).strip()
        if combined_top:
            return combined_top

    top_level_text = _extract_text_value(response_json.get("text"))
    if isinstance(top_level_text, str) and top_level_text.strip():
        return top_level_text

    chunks: list[str] = []
    output_items = response_json.get("output")
    if isinstance(output_items, list):
        for item in output_items:
            if not isinstance(item, dict):
                continue
            item_text = _extract_text_value(item.get("text"))
            if item_text:
                chunks.append(item_text)
            item_output_text = _extract_text_value(item.get("output_text"))
            if item_output_text:
                chunks.append(item_output_text)

            content = item.get("content")
            if not isinstance(content, list):
                continue
            for chunk in content:
                if not isinstance(chunk, dict):
                    continue
                chunk_text = _extract_text_value(chunk.get("text"))
                if chunk_text:
                    chunks.append(chunk_text)
                chunk_output_text = _extract_text_value(chunk.get("output_text"))
                if chunk_output_text:
                    chunks.append(chunk_output_text)
                chunk_value = _extract_text_value(chunk.get("value"))
                if chunk_value:
                    chunks.append(chunk_value)

    combined = "".join(chunks).strip()
    if not combined:
        raise LlmRequestError("llm response output_text is empty")
    return combined


def _extract_output_object(response_json: dict[str, Any]) -> dict[str, Any] | None:
    for key in ("output_parsed", "parsed", "response"):
        candidate = response_json.get(key)
        if isinstance(candidate, dict):
            return candidate

    top_level_text = _extract_text_value(response_json.get("text"))
    if isinstance(top_level_text, str):
        parsed_top_level_text = _parse_json_object_from_string(top_level_text)
        if parsed_top_level_text is not None:
            return parsed_top_level_text

    output_items = response_json.get("output")
    if not isinstance(output_items, list):
        return None

    for item in output_items:
        if not isinstance(item, dict):
            continue

        for key in ("json", "parsed", "response"):
            item_candidate = item.get(key)
            if isinstance(item_candidate, dict):
                return item_candidate
        for key in ("text", "output_text", "value"):
            maybe_text = _extract_text_value(item.get(key))
            if isinstance(maybe_text, str):
                parsed_from_item_text = _parse_json_object_from_string(maybe_text)
                if parsed_from_item_text is not None:
                    return parsed_from_item_text

        content = item.get("content")
        if not isinstance(content, list):
            continue
        for chunk in content:
            if not isinstance(chunk, dict):
                continue
            chunk_json = chunk.get("json")
            if isinstance(chunk_json, dict):
                return chunk_json
            chunk_parsed = chunk.get("parsed")
            if isinstance(chunk_parsed, dict):
                return chunk_parsed
            for key in ("text", "output_text", "value"):
                maybe_text = _extract_text_value(chunk.get(key))
                if isinstance(maybe_text, str):
                    parsed_from_text = _parse_json_object_from_string(maybe_text)
                    if parsed_from_text is not None:
                        return parsed_from_text
    return None


def generate_summary_response(payload: dict[str, Any]) -> dict[str, Any]:
    provider = SETTINGS.llm_provider
    has_openai_key = bool(SETTINGS.openai_api_key)

    if provider != "openai" or not has_openai_key:
        raise LlmRequestError("summary llm provider unavailable")

    messages = _build_summary_messages(payload)
    response_json = _post_openai_responses_with_schema(
        messages,
        schema_name="SceneSummary",
        schema=SUMMARY_RESPONSE_JSON_SCHEMA,
    )

    parsed_object = _extract_output_object(response_json)
    if parsed_object is not None:
        if not isinstance(parsed_object, dict):
            raise LlmRequestError("llm summary parsed output must be a JSON object")
        return _validate_summary_payload(parsed_object, payload)

    output_text = _extract_output_text(response_json)
    parsed = _parse_json_object_from_string(output_text)
    if parsed is None:
        raise LlmRequestError("llm response is not valid summary JSON")

    if not isinstance(parsed, dict):
        raise LlmRequestError("llm summary must be a JSON object")
    return _validate_summary_payload(parsed, payload)


def generate_fact_retrieval_response(payload: dict[str, Any]) -> dict[str, Any]:
    provider = SETTINGS.llm_provider
    has_openai_key = bool(SETTINGS.openai_api_key)

    if provider != "openai" or not has_openai_key:
        raise LlmRequestError("facts retrieval llm provider unavailable")

    messages = _build_fact_retrieval_messages(payload)
    response_json = _post_openai_responses_with_schema(
        messages,
        schema_name="FactRetrieval",
        schema=FACT_RETRIEVAL_RESPONSE_JSON_SCHEMA,
    )

    parsed_object = _extract_output_object(response_json)
    if parsed_object is not None:
        if not isinstance(parsed_object, dict):
            raise LlmRequestError("llm facts retrieval parsed output must be a JSON object")
        return _validate_fact_retrieval_payload(parsed_object, payload)

    output_text = _extract_output_text(response_json)
    parsed = _parse_json_object_from_string(output_text)
    if parsed is None:
        raise LlmRequestError("llm response is not valid facts retrieval JSON")

    if not isinstance(parsed, dict):
        raise LlmRequestError("llm facts retrieval must be a JSON object")
    return _validate_fact_retrieval_payload(parsed, payload)


def generate_fact_generation_response(payload: dict[str, Any]) -> dict[str, Any]:
    provider = SETTINGS.llm_provider
    has_openai_key = bool(SETTINGS.openai_api_key)

    if provider != "openai" or not has_openai_key:
        raise LlmRequestError("facts generation llm provider unavailable")

    messages = _build_fact_generation_messages(payload)
    response_json = _post_openai_responses_with_schema(
        messages,
        schema_name="FactGeneration",
        schema=FACT_GENERATION_RESPONSE_JSON_SCHEMA,
    )

    parsed_object = _extract_output_object(response_json)
    if parsed_object is not None:
        if not isinstance(parsed_object, dict):
            raise LlmRequestError("llm facts generation parsed output must be a JSON object")
        return _validate_fact_generation_payload(parsed_object, payload)

    output_text = _extract_output_text(response_json)
    parsed = _parse_json_object_from_string(output_text)
    if parsed is None:
        raise LlmRequestError("llm response is not valid facts generation JSON")

    if not isinstance(parsed, dict):
        raise LlmRequestError("llm facts generation must be a JSON object")
    return _validate_fact_generation_payload(parsed, payload)




def generate_carry_memory_response(payload: dict[str, Any]) -> dict[str, Any]:
    provider = SETTINGS.llm_provider
    has_openai_key = bool(SETTINGS.openai_api_key)

    if provider != "openai" or not has_openai_key:
        raise LlmRequestError("carry memory llm provider unavailable")

    messages = _build_carry_memory_messages(payload)
    response_json = _post_openai_responses_with_schema(
        messages,
        schema_name="CarryMemory",
        schema=CARRY_MEMORY_RESPONSE_JSON_SCHEMA,
    )

    parsed_object = _extract_output_object(response_json)
    if parsed_object is not None:
        if not isinstance(parsed_object, dict):
            raise LlmRequestError("llm carry memory parsed output must be a JSON object")
        logger.info("carry raw content before validation: %s", parsed_object.get("content"))
        return _validate_carry_memory_payload(parsed_object, payload)

    output_text = _extract_output_text(response_json)
    parsed = _parse_json_object_from_string(output_text)
    if parsed is None:
        raise LlmRequestError("llm response is not valid carry memory JSON")

    if not isinstance(parsed, dict):
        raise LlmRequestError("llm carry memory must be a JSON object")
    return _validate_carry_memory_payload(parsed, payload)


def generate_agent_response(payload: dict[str, Any]) -> dict[str, Any]:
    provider = SETTINGS.llm_provider
    has_openai_key = bool(SETTINGS.openai_api_key)

    if provider == "none" or not has_openai_key:
        if SETTINGS.llm_debug_log:
            logger.info("stub/noop mode enabled (provider=%s, has_openai_key=%s)", provider, has_openai_key)
        return _dump_model(_stub_response(configured_provider=False))

    if provider != "openai":
        raise LlmRequestError(f"unsupported llm provider: {provider}")

    messages = _build_messages(payload)
    response_json = _post_openai_responses(messages)
    if SETTINGS.llm_debug_log:
        logger.info("openai response keys=%s", list(response_json.keys()))
        output = response_json.get("output")
        if isinstance(output, list):
            output_shape: list[dict[str, Any]] = []
            for item in output:
                if not isinstance(item, dict):
                    continue
                entry: dict[str, Any] = {"type": item.get("type")}
                content = item.get("content")
                if isinstance(content, list):
                    entry["content_types"] = [
                        chunk.get("type") for chunk in content if isinstance(chunk, dict)
                    ]
                output_shape.append(entry)
            logger.info("openai output shape=%s", output_shape)

    parsed_object = _extract_output_object(response_json)
    if parsed_object is not None:
        if not isinstance(parsed_object, dict):
            raise LlmRequestError("llm response parsed output must be a JSON object")
        return parsed_object

    output_text = _extract_output_text(response_json)
    parsed = _parse_json_object_from_string(output_text)
    if parsed is None:
        raise LlmRequestError("llm response is not valid AgentResponse JSON")

    if not isinstance(parsed, dict):
        raise LlmRequestError("llm response AgentResponse must be a JSON object")
    return parsed
