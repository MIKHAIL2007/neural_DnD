package app.store

import java.time.Duration
import java.time.Instant

data class RetrievedFact(
    val fact: FactRecord,
    val score: Double,
    val matchedTokens: List<String>,
)

object FactsRetrievalService {
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun retrieve(
        sessionId: String,
        viewerKey: String,
        q: String,
        kind: String = FactsStore.DEFAULT_KIND,
        limit: Int = 20,
        tags: Set<String> = emptySet(),
        now: Instant = Instant.now(),
    ): List<RetrievedFact> {
        val queryTokens = tokenize(q)
        if (queryTokens.isEmpty()) {
            return emptyList()
        }

        val normalizedTags = tags
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

        val candidates = FactsStore.list(
            sessionId = sessionId,
            viewerKey = viewerKey,
            kind = kind,
            limit = 200,
        ).filter { fact ->
            normalizedTags.isEmpty() || fact.tags.any { tag -> tag in normalizedTags }
        }

        val maxSourceEventId = candidates.mapNotNull { it.sourceEventId }.maxOrNull()
        val useSourceEventRecency = maxSourceEventId != null && maxSourceEventId > 0L

        return candidates
            .mapNotNull { fact ->
                val lowerFactKey = fact.factKey.lowercase()
                val lowerFactText = fact.factText.lowercase()

                var keywordScore = 0
                val matchedTokens = mutableListOf<String>()
                for (token in queryTokens) {
                    var matched = false
                    if (lowerFactKey.contains(token)) {
                        keywordScore += 3
                        matched = true
                    }
                    if (lowerFactText.contains(token)) {
                        keywordScore += 1
                        matched = true
                    }
                    if (matched) {
                        matchedTokens += token
                    }
                }

                if (keywordScore == 0) {
                    return@mapNotNull null
                }

                val recencyScore = if (useSourceEventRecency) {
                    (fact.sourceEventId?.toDouble() ?: 0.0) / maxSourceEventId.toDouble()
                } else {
                    updatedAtRecencyScore(fact.updatedAt, now)
                }
                val confidenceScore = fact.confidence ?: 0.0
                val totalScore = keywordScore + (0.75 * recencyScore) + (0.25 * confidenceScore)

                RetrievedFact(
                    fact = fact,
                    score = totalScore,
                    matchedTokens = matchedTokens,
                )
            }
            .sortedWith(
                compareByDescending<RetrievedFact> { it.score }
                    .thenByDescending { it.fact.sourceEventId ?: Long.MIN_VALUE }
                    .thenByDescending { parseUpdatedAt(it.fact.updatedAt)?.toEpochMilli() ?: Long.MIN_VALUE }
                    .thenBy { it.fact.factKey },
            )
            .take(limit)
    }

    private fun tokenize(query: String): List<String> {
        return NON_ALNUM
            .split(query.lowercase())
            .filter { it.length > 2 }
            .distinct()
    }

    private fun updatedAtRecencyScore(updatedAt: String, now: Instant): Double {
        val parsed = parseUpdatedAt(updatedAt) ?: return 0.0
        val age = Duration.between(parsed, now)
        val ageHours = (age.toMinutes().coerceAtLeast(0) / 60.0)
        return 1.0 / (1.0 + ageHours)
    }

    private fun parseUpdatedAt(updatedAt: String): Instant? {
        return try {
            Instant.parse(updatedAt)
        } catch (_: Exception) {
            null
        }
    }
}
