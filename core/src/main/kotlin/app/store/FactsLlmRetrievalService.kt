package app.store

import app.model.Event
import app.model.AgentFactRetrieveCandidate
import app.model.AgentFactRetrieveRequest
import app.model.AgentFactRetrieveResponse
import app.model.FactLlmRetrieveResponse
import app.model.Viewer

class FactsLlmRetrievalValidationError(message: String) : RuntimeException(message)

data class PreparedFactsLlmRetrievalRequest(
    val agentRequest: AgentFactRetrieveRequest,
    val candidatesByKey: Map<String, FactRecord>,
    val viewer: Viewer,
)

object FactsLlmRetrievalService {
    const val DEFAULT_LIMIT = 20
    const val DEFAULT_MAX_CANDIDATES = 200
    const val DEFAULT_MAX_EVENTS = 120
    private const val MAX_EVENT_LINE_LEN = 260

    fun buildRequest(
        sessionId: String,
        sceneId: String,
        viewer: Viewer,
        q: String,
        kind: String = FactsStore.DEFAULT_KIND,
        limit: Int = DEFAULT_LIMIT,
        maxCandidates: Int = DEFAULT_MAX_CANDIDATES,
        maxEvents: Int = DEFAULT_MAX_EVENTS,
    ): PreparedFactsLlmRetrievalRequest {
        val viewerKey = SummaryGenerationService.viewerKeyOf(viewer)
        val visibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            sinceEventId = null,
            limit = maxEvents,
        )
        val factCandidates = FactsStore.list(
            sessionId = sessionId,
            viewerKey = viewerKey,
            kind = kind,
            limit = maxCandidates,
        )
            .filter { it.sourceEventId != null }

        val candidates = factCandidates.map { fact ->
                AgentFactRetrieveCandidate(
                    factKey = fact.factKey,
                    factText = fact.factText,
                    sourceEventId = fact.sourceEventId!!,
                    confidence = fact.confidence,
                    tags = fact.tags,
                )
            }

        return PreparedFactsLlmRetrievalRequest(
            agentRequest = AgentFactRetrieveRequest(
                viewer = viewerKey,
                query = q,
                candidates = candidates,
                visibleEventsTail = visibleEvents.map(::renderVisibleEventLine),
                limit = limit,
            ),
            candidatesByKey = factCandidates.associateBy { it.factKey },
            viewer = viewer,
        )
    }

    fun validateAndProject(
        prepared: PreparedFactsLlmRetrievalRequest,
        llmResponse: AgentFactRetrieveResponse,
    ): List<FactLlmRetrieveResponse> {
        return llmResponse.selected.map { selected ->
            val candidate = prepared.candidatesByKey[selected.factKey]
                ?: throw FactsLlmRetrievalValidationError("unknown factKey: ${selected.factKey}")

            val sourceEventId = candidate.sourceEventId
                ?: throw FactsLlmRetrievalValidationError("fact missing sourceEventId: ${selected.factKey}")

            if (selected.citedEventId != sourceEventId) {
                throw FactsLlmRetrievalValidationError("citedEventId mismatch for ${selected.factKey}")
            }

            val citedEvent = EventStore.getById(selected.citedEventId)
                ?: throw FactsLlmRetrievalValidationError("citedEventId missing for ${selected.factKey}")
            if (!VisibilityRouter.isEventVisible(prepared.viewer, candidate.sceneId, citedEvent)) {
                throw FactsLlmRetrievalValidationError("citedEventId not visible for ${selected.factKey}")
            }

            FactLlmRetrieveResponse(
                factKey = candidate.factKey,
                factText = candidate.factText,
                sourceEventId = sourceEventId,
                confidence = candidate.confidence,
                tags = candidate.tags,
                score = selected.score,
                why = selected.why,
            )
        }
    }

    private fun renderVisibleEventLine(event: Event): String {
        val payload = truncate(event.payloadJson, MAX_EVENT_LINE_LEN)
        val actor = event.actorId ?: "-"
        return "[eventId=${event.eventId}] type=${event.type} actor=$actor visibility=${event.visibility} payload=$payload"
    }

    private fun truncate(value: String, limit: Int): String {
        if (value.length <= limit) {
            return value
        }
        return value.take(limit - 3) + "..."
    }
}
