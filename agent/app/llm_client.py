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

AGENT_RESPONSE_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "observable_text": {"type": "string"},
        "private_thoughts": {"type": "string"},
        "ooc_to_dm": {"type": "string"},
        "plan_intent": {"type": "string"},
        "bid_to_speak": {"type": "number", "minimum": 0, "maximum": 1},
        "mode": {"type": "string"},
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


class LlmRequestError(RuntimeError):
    """Raised when the OpenAI request fails or returns invalid output."""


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
        "DM is the only source of world truth. "
        "Do not invent world facts. "
        "Return ONLY JSON that matches schema AgentResponse. "
        "No extra text."
    )

    user_prompt = (
        f"sessionId: {session_id}\n"
        f"sceneId: {scene_id}\n"
        f"characterId: {character_id}\n\n"
        f"sceneBrief:\n{_truncate(scene_brief, 1200)}\n\n"
        f"visibleEventsTail (last {MAX_VISIBLE_EVENTS}):\n{events_block}\n\n"
        "Produce next response for this character."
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


def _post_openai_responses(messages: list[dict[str, Any]]) -> dict[str, Any]:
    url = SETTINGS.openai_base_url.rstrip("/") + "/responses"
    headers = {
        "Authorization": f"Bearer {SETTINGS.openai_api_key}",
        "Content-Type": "application/json",
    }
    body = {
        "model": SETTINGS.openai_model,
        "input": messages,
        "text": {
            "format": {
                "type": "json_schema",
                "name": "AgentResponse",
                "schema": AGENT_RESPONSE_JSON_SCHEMA,
                "strict": True,
            }
        },
        "max_output_tokens": SETTINGS.openai_max_output_tokens,
    }

    timeout = httpx.Timeout(SETTINGS.llm_timeout_s)
    with httpx.Client(timeout=timeout) as client:
        for attempt in range(2):
            was_retry = attempt == 1
            started_at = time.perf_counter()
            try:
                response = client.post(url, headers=headers, json=body)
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
