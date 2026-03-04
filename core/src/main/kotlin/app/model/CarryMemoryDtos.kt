package app.model

import kotlinx.serialization.Serializable

@Serializable
data class CarryMemoryResponse(
    val sessionId: String,
    val characterId: String,
    val originSceneId: String,
    val content: String,
    val fromEventId: Long? = null,
    val toEventId: Long? = null,
    val updatedAt: String,
)

@Serializable
data class CarryMemoryWriteRequest(
    val sessionId: String,
    val originSceneId: String,
    val content: String,
    val fromEventId: Long? = null,
    val toEventId: Long? = null,
)

@Serializable
data class CarryMemoryGenerateRequest(
    val maxEvents: Int? = null,
    val maxBullets: Int? = null,
)
