package app.model

import kotlinx.serialization.Serializable

@Serializable
data class FactResponse(
    val sceneId: String,
    val viewer: String,
    val kind: String,
    val factKey: String,
    val factText: String,
    val sourceEventId: Long? = null,
    val confidence: Double? = null,
    val tags: List<String> = emptyList(),
    val updatedAt: String,
)

@Serializable
data class FactWriteRequest(
    val viewer: String,
    val kind: String? = null,
    val factKey: String,
    val factText: String,
    val sourceEventId: Long? = null,
    val confidence: Double? = null,
    val tags: List<String>? = null,
)

@Serializable
data class FactRetrieveResponse(
    val factKey: String,
    val factText: String,
    val sourceEventId: Long? = null,
    val confidence: Double? = null,
    val updatedAt: String,
    val score: Double,
    val match: List<String>,
)

@Serializable
data class FactLlmRetrieveRequest(
    val viewer: String,
    val q: String,
    val kind: String? = null,
    val limit: Int? = null,
    val maxCandidates: Int? = null,
    val maxEvents: Int? = null,
)

@Serializable
data class FactLlmRetrieveResponse(
    val factKey: String,
    val factText: String,
    val sourceEventId: Long,
    val confidence: Double? = null,
    val tags: List<String> = emptyList(),
    val score: Double,
    val why: String,
)

@Serializable
data class FactGenerateRequest(
    val viewer: String,
    val kind: String? = null,
    val maxEvents: Int? = null,
    val maxFacts: Int? = null,
)
