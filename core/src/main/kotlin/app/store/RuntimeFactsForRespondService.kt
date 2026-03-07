package app.store

import app.model.AgentFactRetrieveRequest
import app.model.AgentFactRetrieveResponse
import app.model.ContextEvent
import app.model.ContextFact
import app.model.ContextPacket
import app.model.Viewer

object RuntimeFactsForRespondService {
    private const val RUNTIME_LIMIT = FactsLlmRetrievalService.DEFAULT_LIMIT
    private const val RUNTIME_MAX_CANDIDATES = FactsLlmRetrievalService.DEFAULT_MAX_CANDIDATES
    private const val MAX_QUERY_EVENTS = 10
    private const val MAX_EVENT_SNIPPET_LEN = 180
    private const val MAX_QUERY_LEN = 1200
    private val WHITESPACE = Regex("\\s+")

    suspend fun withRetrievedFacts(
        baseContext: ContextPacket,
        viewer: Viewer,
        retrieveFacts: suspend (AgentFactRetrieveRequest) -> AgentFactRetrieveResponse,
        onWarn: (message: String, error: Throwable?) -> Unit,
    ): ContextPacket {
        val retrievalQuery = buildRetrievalQuery(baseContext)
        if (retrievalQuery.isBlank()) {
            return baseContext.copy(facts = emptyList())
        }

        val maxEvents = baseContext.visibleEventsTail
            .size
            .coerceAtLeast(1)
            .coerceAtMost(FactsLlmRetrievalService.DEFAULT_MAX_EVENTS)

        val prepared = try {
            FactsLlmRetrievalService.buildRequest(
                sessionId = baseContext.sessionId,
                sceneId = baseContext.sceneId,
                viewer = viewer,
                q = retrievalQuery,
                limit = RUNTIME_LIMIT,
                maxCandidates = RUNTIME_MAX_CANDIDATES,
                maxEvents = maxEvents,
            )
        } catch (e: Exception) {
            onWarn("runtime facts retrieval skipped: failed to prepare request", e)
            return baseContext.copy(facts = emptyList())
        }

        if (prepared.agentRequest.candidates.isEmpty()) {
            return baseContext.copy(facts = emptyList())
        }

        val llmResponse = try {
            retrieveFacts(prepared.agentRequest)
        } catch (e: Exception) {
            onWarn("runtime facts retrieval skipped: agent call failed", e)
            return baseContext.copy(facts = emptyList())
        }

        val selected = try {
            FactsLlmRetrievalService.validateAndProject(prepared, llmResponse)
        } catch (e: Exception) {
            val reason = if (e is FactsLlmRetrievalValidationError) {
                "invalid llm response: ${e.message}"
            } else {
                "projection failed"
            }
            onWarn("runtime facts retrieval skipped: $reason", e)
            return baseContext.copy(facts = emptyList())
        }

        val retrievedFacts = selected.mapNotNull { selectedFact ->
            prepared.candidatesByKey[selectedFact.factKey]?.let { candidate ->
                ContextFact(
                    factKey = candidate.factKey,
                    factText = candidate.factText,
                    sourceEventId = candidate.sourceEventId,
                    confidence = candidate.confidence,
                    updatedAt = candidate.updatedAt,
                )
            }
        }

        return baseContext.copy(facts = retrievedFacts)
    }

    private fun buildRetrievalQuery(context: ContextPacket): String {
        val parts = mutableListOf<String>()
        val sceneBrief = normalize(context.sceneBrief)
        if (sceneBrief.isNotEmpty()) {
            parts += "scene_brief: $sceneBrief"
        }

        val eventSnippets = context.visibleEventsTail
            .takeLast(MAX_QUERY_EVENTS)
            .mapNotNull(::eventSnippet)
        if (eventSnippets.isNotEmpty()) {
            parts += "visible_events: ${eventSnippets.joinToString(" | ")}"
        }

        return truncate(parts.joinToString("\n"), MAX_QUERY_LEN)
    }

    private fun eventSnippet(event: ContextEvent): String? {
        val payload = SummaryGenerationService.extractTextMaybe(event.payloadJson) ?: event.payloadJson
        val normalizedPayload = normalize(payload)
        if (normalizedPayload.isEmpty()) {
            return null
        }
        return "${event.type}: ${truncate(normalizedPayload, MAX_EVENT_SNIPPET_LEN)}"
    }

    private fun normalize(value: String): String {
        return value.trim().replace(WHITESPACE, " ")
    }

    private fun truncate(value: String, limit: Int): String {
        if (value.length <= limit) {
            return value
        }
        return value.take(limit - 3) + "..."
    }
}
