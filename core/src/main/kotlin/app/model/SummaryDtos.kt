package app.model

import kotlinx.serialization.Serializable

@Serializable
data class SummaryResponse(
    val sceneId: String,
    val viewer: String,
    val kind: String,
    val content: String,
    val fromEventId: Long? = null,
    val toEventId: Long? = null,
    val updatedAt: String,
)

@Serializable
data class SummaryWriteRequest(
    val viewer: String,
    val kind: String? = null,
    val content: String,
    val fromEventId: Long? = null,
    val toEventId: Long? = null,
)

@Serializable
data class SummaryGenerateRequest(
    val viewer: String,
    val kind: String? = null,
    val maxEvents: Int? = null,
)
