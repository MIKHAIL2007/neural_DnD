package app.tick

import kotlinx.serialization.Serializable

@Serializable
data class CandidateDto(
    val characterId: String,
    val bidToSpeak: Double,
    val mode: String,
    val reason: String,
)

@Serializable
data class DecisionDto(
    val selectedCharacterIds: List<String>,
)

@Serializable
data class TickResultDto(
    val candidates: List<CandidateDto>,
    val decision: DecisionDto,
    val createdInboxIds: List<Long>,
)
