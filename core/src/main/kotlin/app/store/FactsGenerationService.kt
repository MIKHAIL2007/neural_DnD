package app.store

import app.model.AgentFactGenerateExistingFact
import app.model.AgentFactGenerateRequest
import app.model.AgentFactGenerateResponse
import app.model.Event
import app.model.Viewer

class FactsGenerationValidationError(message: String) : RuntimeException(message)

data class PreparedFactsGenerationRequest(
    val viewerKey: String,
    val kind: String,
    val agentRequest: AgentFactGenerateRequest,
    val visibleEventIds: Set<Long>,
)

data class ValidatedGeneratedFact(
    val factKey: String,
    val factText: String,
    val citedEventId: Long,
    val confidence: Double?,
    val tags: List<String>,
)

object FactsGenerationService {
    const val DEFAULT_MAX_EVENTS = 120
    const val DEFAULT_MAX_FACTS = 12
    private const val MAX_EVENT_LINE_LEN = 260
    private const val MAX_FACT_TEXT_LEN = 500

    fun buildRequest(
        sessionId: String,
        sceneId: String,
        viewer: Viewer,
        kind: String = FactsStore.DEFAULT_KIND,
        maxEvents: Int = DEFAULT_MAX_EVENTS,
        maxFacts: Int = DEFAULT_MAX_FACTS,
    ): PreparedFactsGenerationRequest {
        val viewerKey = SummaryGenerationService.viewerKeyOf(viewer)
        val visibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            sinceEventId = null,
            limit = maxEvents,
        )
        val visibleEventIds = visibleEvents.map { it.eventId }.toSet()
        val lastFramePayload = visibleEvents.lastOrNull { it.type == "DM_FRAME" }?.payloadJson
        val sceneBrief = lastFramePayload?.let { SummaryGenerationService.extractTextMaybe(it) ?: it }
            ?: "No scene brief"
        val existingFacts = FactsStore.list(
            sessionId = sessionId,
            viewerKey = viewerKey,
            kind = kind,
            limit = 200,
        ).map { fact ->
            AgentFactGenerateExistingFact(
                factKey = fact.factKey,
                factText = fact.factText,
                sourceEventId = fact.sourceEventId,
                confidence = fact.confidence,
                tags = fact.tags,
            )
        }

        return PreparedFactsGenerationRequest(
            viewerKey = viewerKey,
            kind = kind,
            agentRequest = AgentFactGenerateRequest(
                viewer = viewerKey,
                sceneBrief = sceneBrief,
                visibleEventsTail = visibleEvents.map(::renderVisibleEventLine),
                existingFacts = existingFacts,
                maxFacts = maxFacts,
            ),
            visibleEventIds = visibleEventIds,
        )
    }

    fun validateGeneratedFacts(
        prepared: PreparedFactsGenerationRequest,
        response: AgentFactGenerateResponse,
    ): List<ValidatedGeneratedFact> {
        if (response.facts.size > prepared.agentRequest.maxFacts) {
            throw FactsGenerationValidationError("too many generated facts")
        }

        val seenKeys = mutableSetOf<String>()
        return response.facts.map { fact ->
            val factKey = fact.factKey.trim()
            if (factKey.isEmpty()) {
                throw FactsGenerationValidationError("factKey is required")
            }
            if (!seenKeys.add(factKey)) {
                throw FactsGenerationValidationError("duplicate factKey: $factKey")
            }

            val factText = fact.factText.trim()
            if (factText.isEmpty()) {
                throw FactsGenerationValidationError("factText is required")
            }
            if (factText.length > MAX_FACT_TEXT_LEN) {
                throw FactsGenerationValidationError("factText too long: $factKey")
            }

            val citedEventId = fact.citedEventId
                ?: throw FactsGenerationValidationError("citedEventId is required: $factKey")

            if (citedEventId !in prepared.visibleEventIds) {
                throw FactsGenerationValidationError("citedEventId not visible: $factKey")
            }

            ValidatedGeneratedFact(
                factKey = factKey,
                factText = factText,
                citedEventId = citedEventId,
                confidence = fact.confidence,
                tags = fact.tags,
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
