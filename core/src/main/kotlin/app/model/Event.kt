package app.model

data class Event(
    val eventId: Long,
    val ts: String,
    val sessionId: String,
    val sceneId: String,
    val type: String,
    val actorId: String?,
    val payloadJson: String,
    val visibility: String,
)
