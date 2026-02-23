package app.model

import kotlinx.serialization.Serializable

@Serializable
data class MoveCharacterRequest(
    val toSceneId: String,
)
