package app.model

import kotlinx.serialization.Serializable

@Serializable
data class SessionSceneSummary(
    val sceneId: String,
    val name: String,
    val createdAt: String? = null,
)

@Serializable
data class SessionScenesResponse(
    val sessionId: String,
    val scenes: List<SessionSceneSummary>,
)
