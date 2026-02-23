package app.model

import kotlinx.serialization.Serializable

@Serializable
data class CreateSceneRequest(
    val name: String,
)
