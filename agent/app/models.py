from typing import Optional

from pydantic import BaseModel


class HealthResponse(BaseModel):
    ok: bool = True


class AgentResponse(BaseModel):
    # Must stay 1:1 compatible with core/src/main/kotlin/app/model/AgentResponse.kt
    observable_text: str
    private_thoughts: str
    ooc_to_dm: str
    plan_intent: str
    bid_to_speak: float
    mode: str
    reason: str
    state_observable: Optional[str] = None
