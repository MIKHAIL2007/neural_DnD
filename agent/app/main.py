import logging
from typing import Any

from fastapi import FastAPI
from fastapi import HTTPException

from .config import SETTINGS
from .llm_client import generate_agent_response
from .models import AgentResponse, HealthResponse


if SETTINGS.llm_debug_log:
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s %(message)s",
        force=True,
    )

logger = logging.getLogger(__name__)
app = FastAPI(title="dnd-neural-agent", version="0.2.0")


@app.get("/health", response_model=HealthResponse)
def health() -> HealthResponse:
    return HealthResponse(ok=True)


@app.post("/agent/respond", response_model=AgentResponse)
def respond(payload: dict[str, Any]) -> AgentResponse:
    try:
        raw_response = generate_agent_response(payload)
    except Exception as exc:
        if SETTINGS.llm_debug_log:
            logger.exception("llm request failed")
        raise HTTPException(status_code=502, detail="llm request failed") from exc
    if hasattr(AgentResponse, "model_validate"):
        return AgentResponse.model_validate(raw_response)
    return AgentResponse.parse_obj(raw_response)
