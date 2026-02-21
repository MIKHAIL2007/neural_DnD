from typing import Any, Optional, Literal
from fastapi import FastAPI
from pydantic import BaseModel, Field

app = FastAPI(title="dnd-neural-agent", version="0.1.0")


class HealthResponse(BaseModel):
    ok: bool = True


class ContextPacket(BaseModel):
    # MVP0: пока принимаем произвольный контекст.
    # Позже зафиксируем строгую схему под Global Spec v0.3 (6.3).
    data: dict[str, Any] = Field(default_factory=dict)


class AgentResponse(BaseModel):
    # Каналы (Global Spec 7.2)
    observable_text: str
    private_thoughts: str
    ooc_to_dm: str
    plan_intent: str

    # Bids/meta (Global Spec 8.x)
    bid_to_speak: float = Field(ge=0.0, le=1.0)
    mode: Literal["say", "interrupt", "stay_silent", "side_talk", "action"]
    reason: str
    state_observable: Optional[str] = None


@app.get("/health", response_model=HealthResponse)
def health() -> HealthResponse:
    return HealthResponse(ok=True)


@app.post("/agent/respond", response_model=AgentResponse)
def respond(_: ContextPacket) -> AgentResponse:
    # Заглушка для MVP0.2: вместо LLM возвращаем валидный формат.
    return AgentResponse(
        observable_text="(Заглушка) Я внимательно слушаю и киваю.",
        private_thoughts="(Заглушка) Надо понять, чего хочет NPC.",
        ooc_to_dm="(Заглушка) Есть ли у меня возможность осмотреться внимательнее?",
        plan_intent="(Заглушка) Поддержать разговор и собрать информацию.",
        bid_to_speak=0.6,
        mode="say",
        reason="Уместно отреагировать на реплику DM/NPC.",
        state_observable="Слегка наклоняется вперёд, показывая интерес."
    )