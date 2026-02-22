package app.model

import kotlinx.serialization.Serializable

@Serializable
data class PublishInboxResponse(
    val ok: Boolean,
    val inboxId: Long,
    val eventId: Long,
)
