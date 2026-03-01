package app.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AgentSummaryRequest(
    val viewer: String,
    val kind: String,
    @SerialName("scene_id")
    val sceneId: String? = null,
    @SerialName("previous_summary")
    val previousSummary: String? = null,
    @SerialName("scene_brief")
    val sceneBrief: String,
    @SerialName("visible_events_tail")
    val visibleEventsTail: List<String>,
    @SerialName("from_event_id")
    val fromEventId: Long? = null,
    @SerialName("to_event_id")
    val toEventId: Long? = null,
)

@Serializable
data class AgentSummaryResponse(
    val content: String,
    val fromEventId: Long? = null,
    val toEventId: Long? = null,
)
