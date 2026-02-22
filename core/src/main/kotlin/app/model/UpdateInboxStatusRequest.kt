package app.model

import kotlinx.serialization.Serializable

@Serializable
data class UpdateInboxStatusRequest(
    val status: String,
)
