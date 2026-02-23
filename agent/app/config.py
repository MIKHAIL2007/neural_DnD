import os
from dataclasses import dataclass


try:
    from dotenv import load_dotenv
except Exception:  # pragma: no cover - optional helper for local dev
    load_dotenv = None

if load_dotenv is not None:
    load_dotenv()


def _parse_timeout(raw: str, default: float = 20.0) -> float:
    try:
        value = float(raw)
        if value <= 0:
            return default
        return value
    except (TypeError, ValueError):
        return default


def _parse_bool(raw: str) -> bool:
    return raw.strip().lower() in {"1", "true", "yes", "on"}


def _parse_int(raw: str, default: int) -> int:
    try:
        value = int(raw)
        if value <= 0:
            return default
        return value
    except (TypeError, ValueError):
        return default


def _parse_float(raw: str, default: float) -> float:
    try:
        value = float(raw)
        if value < 0:
            return default
        return value
    except (TypeError, ValueError):
        return default


@dataclass(frozen=True)
class Settings:
    llm_provider: str
    openai_api_key: str
    openai_model: str
    openai_base_url: str
    openai_max_output_tokens: int
    openai_temperature: float
    llm_timeout_s: float
    llm_debug_log: bool


def load_settings() -> Settings:
    default_model = "gpt-5-mini-2025-08-07"
    return Settings(
        llm_provider=os.getenv("LLM_PROVIDER", "none").strip().lower() or "none",
        openai_api_key=os.getenv("OPENAI_API_KEY", "").strip(),
        openai_model=os.getenv("OPENAI_MODEL", default_model).strip() or default_model,
        openai_base_url=os.getenv("OPENAI_BASE_URL", "https://api.openai.com/v1").strip()
        or "https://api.openai.com/v1",
        openai_max_output_tokens=_parse_int(os.getenv("OPENAI_MAX_OUTPUT_TOKENS", "600"), default=600),
        openai_temperature=_parse_float(os.getenv("OPENAI_TEMPERATURE", "0.7"), default=0.7),
        llm_timeout_s=_parse_timeout(os.getenv("LLM_TIMEOUT_S", "20"), default=20.0),
        llm_debug_log=_parse_bool(os.getenv("LLM_DEBUG_LOG", "0")),
    )


SETTINGS = load_settings()
