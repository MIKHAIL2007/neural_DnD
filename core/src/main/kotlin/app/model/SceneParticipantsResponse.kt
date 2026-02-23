package app.model

import kotlinx.serialization.Serializable

@Serializable
data class SceneParticipantSummary(
    val characterId: String,
    val role: String,
    val name: String,
)

@Serializable
data class SceneParticipantsResponse(
    val sceneId: String,
    val participants: List<SceneParticipantSummary>,
)
