package app.model

import kotlinx.serialization.Serializable

@Serializable
data class InboxItem(
    val inboxId: Long,
    val sceneId: String,
    val characterId: String,
    val createdAt: String,
    val status: String,
    val agentResponse: AgentResponse,
    val directorRank: Int? = null,
)
