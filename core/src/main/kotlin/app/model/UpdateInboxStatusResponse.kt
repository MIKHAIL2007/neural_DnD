package app.model

import kotlinx.serialization.Serializable

@Serializable
data class UpdateInboxStatusResponse(
    val ok: Boolean,
    val updated: Int
)