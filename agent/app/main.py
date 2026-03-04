import logging
from typing import Any

from fastapi import FastAPI
from fastapi import HTTPException

from .config import SETTINGS
from .llm_client import (
    generate_agent_response,
    generate_carry_memory_response,
    generate_fact_generation_response,
    generate_fact_retrieval_response,
    generate_summary_response,
)
from .models import (
    AgentResponse,
    CarryMemoryGenerateRequest,
    CarryMemoryGenerateResponse,
    FactGenerateRequest,
    FactGenerateResponse,
    FactLlmRetrieveRequest,
    FactLlmRetrieveResponse,
    HealthResponse,
    SummaryGenerateRequest,
    SummaryGenerationResponse,
)


if SETTINGS.llm_debug_log:
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s %(message)s",
        force=True,
    )

logger = logging.getLogger(__name__)
app = FastAPI(title="dnd-neural-agent", version="0.2.0")


def _model_dump(model: Any) -> dict[str, Any]:
    if hasattr(model, "model_dump"):
        return model.model_dump()
    return model.dict()


@app.get("/health", response_model=HealthResponse)
def health() -> HealthResponse:
    return HealthResponse(ok=True)


@app.post("/agent/respond", response_model=AgentResponse)
def respond(payload: dict[str, Any]) -> AgentResponse:
    try:
        raw_response = generate_agent_response(payload)
        if hasattr(AgentResponse, "model_validate"):
            return AgentResponse.model_validate(raw_response)
        return AgentResponse.parse_obj(raw_response)
    except Exception as exc:
        if SETTINGS.llm_debug_log:
            logger.exception("llm request failed")
        raise HTTPException(status_code=502, detail="llm request failed") from exc


@app.post("/agent/summarize", response_model=SummaryGenerationResponse)
def summarize(payload: SummaryGenerateRequest) -> SummaryGenerationResponse:
    try:
        raw_response = generate_summary_response(_model_dump(payload))
        if hasattr(SummaryGenerationResponse, "model_validate"):
            return SummaryGenerationResponse.model_validate(raw_response)
        return SummaryGenerationResponse.parse_obj(raw_response)
    except Exception as exc:
        if SETTINGS.llm_debug_log:
            logger.exception("summary llm request failed")
        raise HTTPException(status_code=502, detail="summary llm request failed") from exc


@app.post("/agent/facts/retrieve", response_model=FactLlmRetrieveResponse)
def retrieve_facts(payload: FactLlmRetrieveRequest) -> FactLlmRetrieveResponse:
    try:
        raw_response = generate_fact_retrieval_response(_model_dump(payload))
        if hasattr(FactLlmRetrieveResponse, "model_validate"):
            return FactLlmRetrieveResponse.model_validate(raw_response)
        return FactLlmRetrieveResponse.parse_obj(raw_response)
    except Exception as exc:
        if SETTINGS.llm_debug_log:
            logger.exception("facts retrieval llm request failed")
        raise HTTPException(status_code=502, detail="facts retrieval llm request failed") from exc


@app.post("/agent/facts/generate", response_model=FactGenerateResponse)
def generate_facts(payload: FactGenerateRequest) -> FactGenerateResponse:
    try:
        raw_response = generate_fact_generation_response(_model_dump(payload))
        if hasattr(FactGenerateResponse, "model_validate"):
            return FactGenerateResponse.model_validate(raw_response)
        return FactGenerateResponse.parse_obj(raw_response)
    except Exception as exc:
        if SETTINGS.llm_debug_log:
            logger.exception("facts generation llm request failed")
        raise HTTPException(status_code=502, detail="facts generation llm request failed") from exc


@app.post("/agent/carry_memory/generate", response_model=CarryMemoryGenerateResponse)
def generate_carry_memory(payload: CarryMemoryGenerateRequest) -> CarryMemoryGenerateResponse:
    try:
        raw_response = generate_carry_memory_response(_model_dump(payload))
        if hasattr(CarryMemoryGenerateResponse, "model_validate"):
            return CarryMemoryGenerateResponse.model_validate(raw_response)
        return CarryMemoryGenerateResponse.parse_obj(raw_response)
    except Exception as exc:
        if SETTINGS.llm_debug_log:
            logger.exception("carry memory llm request failed")
        raise HTTPException(status_code=502, detail="carry memory llm request failed") from exc
