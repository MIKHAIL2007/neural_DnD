from typing import Literal

from pydantic import BaseModel, Field


class HealthResponse(BaseModel):
    ok: bool = True


class AgentResponse(BaseModel):
    # Must stay 1:1 compatible with core/src/main/kotlin/app/model/AgentResponse.kt
    observable_text: str
    private_thoughts: str
    ooc_to_dm: str
    plan_intent: str
    bid_to_speak: float = Field(ge=0, le=1)
    mode: Literal["say", "interrupt", "stay_silent", "side_talk", "action"]
    reason: str
    state_observable: str


class SummaryGenerateRequest(BaseModel):
    viewer: str
    kind: str = "mid_scene_v1"
    scene_id: str | None = None
    previous_summary: str | None = None
    scene_brief: str
    visible_events_tail: list[str] = Field(default_factory=list)
    from_event_id: int | None = None
    to_event_id: int | None = None


class SummaryGenerationResponse(BaseModel):
    content: str = Field(min_length=1)
    fromEventId: int | None = None
    toEventId: int | None = None


class FactLlmRetrieveCandidate(BaseModel):
    factKey: str
    factText: str
    sourceEventId: int
    confidence: float | None = None
    tags: list[str] = Field(default_factory=list)


class FactLlmRetrieveRequest(BaseModel):
    viewer: str
    query: str
    candidates: list[FactLlmRetrieveCandidate] = Field(default_factory=list)
    visible_events_tail: list[str] = Field(default_factory=list)
    limit: int = Field(ge=1)


class FactLlmRetrieveSelected(BaseModel):
    factKey: str
    citedEventId: int
    score: float = Field(ge=0, le=1)
    why: str


class FactLlmRetrieveResponse(BaseModel):
    selected: list[FactLlmRetrieveSelected] = Field(default_factory=list)


class FactGenerateExistingFact(BaseModel):
    factKey: str
    factText: str
    sourceEventId: int | None = None
    confidence: float | None = None
    tags: list[str] = Field(default_factory=list)


class FactGenerateRequest(BaseModel):
    viewer: str
    scene_brief: str
    visible_events_tail: list[str] = Field(default_factory=list)
    existing_facts: list[FactGenerateExistingFact] = Field(default_factory=list)
    max_facts: int = Field(ge=1)


class GeneratedFact(BaseModel):
    factKey: str
    factText: str
    citedEventId: int | None = None
    confidence: float | None = None
    tags: list[str] = Field(default_factory=list)


class FactGenerateResponse(BaseModel):
    facts: list[GeneratedFact] = Field(default_factory=list)


class CarryMemoryGenerateRequest(BaseModel):
    viewer: str
    scene_brief: str
    visible_events_tail: list[str] = Field(default_factory=list)
    previous_carry_memory: str | None = None
    max_bullets: int = Field(ge=4)


class CarryMemoryGenerateResponse(BaseModel):
    content: str = Field(min_length=1)
    fromEventId: int | None = None
    toEventId: int | None = None
