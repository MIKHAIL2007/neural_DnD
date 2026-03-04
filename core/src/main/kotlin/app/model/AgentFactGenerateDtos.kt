package app.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AgentFactGenerateExistingFact(
    val factKey: String,
    val factText: String,
    val sourceEventId: Long? = null,
    val confidence: Double? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
data class AgentFactGenerateRequest(
    val viewer: String,
    @SerialName("scene_brief")
    val sceneBrief: String,
    @SerialName("visible_events_tail")
    val visibleEventsTail: List<String>,
    @SerialName("existing_facts")
    val existingFacts: List<AgentFactGenerateExistingFact> = emptyList(),
    @SerialName("max_facts")
    val maxFacts: Int,
)

@Serializable
data class AgentGeneratedFact(
    val factKey: String,
    val factText: String,
    val citedEventId: Long? = null,
    val confidence: Double? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
data class AgentFactGenerateResponse(
    val facts: List<AgentGeneratedFact>,
)
