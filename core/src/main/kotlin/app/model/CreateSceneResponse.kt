package app.model

import kotlinx.serialization.Serializable

@Serializable
data class CreateSceneResponse(
    val sessionId: String,
    val sceneId: String,
    val name: String,
    val createdAt: String,
)
