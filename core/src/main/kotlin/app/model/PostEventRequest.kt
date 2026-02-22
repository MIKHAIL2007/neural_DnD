package app.model

import kotlinx.serialization.Serializable

@Serializable
data class PostEventRequest(
    val ts: String? = null,
    val sessionId: String,
    val type: String,
    val actorId: String? = null,
    val payloadJson: String,
    val visibility: String? = null
)