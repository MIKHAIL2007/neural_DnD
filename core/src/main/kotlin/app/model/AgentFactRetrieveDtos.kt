package app.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AgentFactRetrieveCandidate(
    val factKey: String,
    val factText: String,
    val sourceEventId: Long,
    val confidence: Double? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
data class AgentFactRetrieveRequest(
    val viewer: String,
    val query: String,
    val candidates: List<AgentFactRetrieveCandidate>,
    @SerialName("visible_events_tail")
    val visibleEventsTail: List<String>,
    val limit: Int,
)

@Serializable
data class AgentFactRetrieveSelected(
    val factKey: String,
    val citedEventId: Long,
    val score: Double,
    val why: String,
)

@Serializable
data class AgentFactRetrieveResponse(
    val selected: List<AgentFactRetrieveSelected>,
)
