import json
import logging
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


def _build_messages(payload: dict[str, Any]) -> list[dict[str, Any]]:
    scene_brief = _to_compact_text(_extract_value(payload, "sceneBrief")) or "No scene brief provided."
    scene_id = _to_compact_text(_extract_value(payload, "sceneId")) or "unknown"
    character_id = _to_compact_text(_extract_value(payload, "characterId")) or "unknown"
    session_id = _to_compact_text(_extract_value(payload, "sessionId")) or "unknown"

    event_lines = _render_visible_events(payload)
    if event_lines:
        events_block = "\n".join(f"- {line}" for line in event_lines)
    else:
        events_block = "- (no visible events provided)"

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
        "Output format (hard):\n"
        "- Return ONLY one strict JSON object matching AgentResponse schema.\n"
        "- No markdown, no code fences, no extra text.\n"
        "- Include all keys every time.\n"
        "- Use valid JSON strings and escape inner quotes where needed.\n"
        "- observable_text empty string is allowed only when mode=stay_silent.\n"
        "- private_thoughts/ooc_to_dm/plan_intent/state_observable may be empty when unused.\n"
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
        f"sceneBrief:\n{_truncate(scene_brief, 1200)}\n\n"
        f"visibleEventsTail (last {MAX_VISIBLE_EVENTS}):\n{events_block}\n\n"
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


def _build_summary_messages(payload: dict[str, Any]) -> list[dict[str, Any]]:
    viewer = _to_compact_text(payload.get("viewer")) or "unknown"
    kind = _to_compact_text(payload.get("kind")) or "mid_scene_v1"
    scene_id = _to_compact_text(payload.get("scene_id")) or "unknown"
    scene_brief = _to_compact_text(payload.get("scene_brief")) or "No scene brief"
    previous_summary = _to_compact_text(payload.get("previous_summary"))
    from_event_id = _to_compact_text(payload.get("from_event_id")) or "null"
    to_event_id = _to_compact_text(payload.get("to_event_id")) or "null"

    event_lines = _render_summary_visible_events(payload)
    if event_lines:
        events_block = "\n".join(f"- {line}" for line in event_lines)
    else:
        events_block = "- (no visible events provided)"

    system_prompt = (
        "Scene Summary Contract (MVP1.4)\n"
        "- Generate a viewer-scoped mid-term scene summary.\n"
        "- The summary MUST reflect only the provided context: previous_summary, scene_brief, and visible_events_tail.\n"
        "- Do NOT invent facts, outcomes, hidden information, NPC details, environment details, motives, or sensory details that are not explicitly present.\n"
        "- Preserve viewer scoping exactly: do not infer events this viewer could not observe.\n"
        "- If previous_summary is provided, merge it only when it remains consistent with the provided visible context.\n"
        "- Keep uncertainty honest; if the input is sparse, say less rather than filling gaps.\n"
        "- content must be 8-12 short bullet lines, separated by newline characters, and each line must start with \"- \".\n"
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


def _validate_summary_content_format(content: str) -> None:
    lines = content.strip().splitlines()
    line_count = len(lines)
    sample = [_truncate(line, 80) for line in lines[:2]]

    if line_count < 8 or line_count > 12:
        if SETTINGS.llm_debug_log:
            logger.info(
                "summary format invalid reason=line_count line_count=%s sample=%s",
                line_count,
                sample,
            )
        raise LlmRequestError("summary format invalid")

    if any(not line.startswith("- ") for line in lines):
        if SETTINGS.llm_debug_log:
            logger.info(
                "summary format invalid reason=bullet_prefix line_count=%s sample=%s",
                line_count,
                sample,
            )
        raise LlmRequestError("summary format invalid")


def _validate_summary_payload(payload: dict[str, Any]) -> dict[str, Any]:
    content = payload.get("content")
    if not isinstance(content, str):
        raise LlmRequestError("summary format invalid")

    _validate_summary_content_format(content)
    return payload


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
        return _validate_summary_payload(parsed_object)

    output_text = _extract_output_text(response_json)
    parsed = _parse_json_object_from_string(output_text)
    if parsed is None:
        raise LlmRequestError("llm response is not valid summary JSON")

    if not isinstance(parsed, dict):
        raise LlmRequestError("llm summary must be a JSON object")
    return _validate_summary_payload(parsed)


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
