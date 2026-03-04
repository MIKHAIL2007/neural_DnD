package app.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AgentCarryMemoryRequest(
    val viewer: String,
    @SerialName("scene_brief")
    val sceneBrief: String,
    @SerialName("visible_events_tail")
    val visibleEventsTail: List<String>,
    @SerialName("previous_carry_memory")
    val previousCarryMemory: String? = null,
    @SerialName("max_bullets")
    val maxBullets: Int,
)

@Serializable
data class AgentCarryMemoryResponse(
    val content: String,
    val fromEventId: Long? = null,
    val toEventId: Long? = null,
)
