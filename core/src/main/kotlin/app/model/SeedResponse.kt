package app.model

import kotlinx.serialization.Serializable

@Serializable
data class SeedResponse(
    val sessionId: String,
    val sceneId: String,
    val pcIds: List<String>,
)
