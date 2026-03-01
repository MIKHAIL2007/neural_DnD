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
