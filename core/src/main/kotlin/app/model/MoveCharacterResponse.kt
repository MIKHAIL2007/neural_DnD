package app.model

import kotlinx.serialization.Serializable

@Serializable
data class MoveCharacterResponse(
    val characterId: String,
    val fromSceneId: String,
    val toSceneId: String,
)
