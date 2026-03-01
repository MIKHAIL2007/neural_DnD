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
