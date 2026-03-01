package app.model

import kotlinx.serialization.Serializable

@Serializable
data class ContextEvent(
    val eventId: Long,
    val ts: String,
    val type: String,
    val actorId: String?,
    val payloadJson: String,
    val visibility: String
)

@Serializable
data class ContextPacket(
    val sessionId: String,
    val sceneId: String,
    val characterId: String,

    // 1–3 lines "what is happening now"
    val sceneBrief: String,

    // ONLY events visible to this character (Global Spec 6.3)
    val visibleEventsTail: List<ContextEvent>,

    // MVP0: bible is stored as raw JSON strings
    val characterBibleImmutable: String,
    val characterBibleMutable: String,

    // viewer-scoped mid-term scene summary, if present
    val midSummary: String? = null,

    // short instruction string to enforce output format and rules
    val outputContract: String
)
