package app.store

import app.model.AgentCarryMemoryRequest
import app.model.AgentCarryMemoryResponse
import app.model.Event
import app.model.Viewer

class CarryMemoryGenerationValidationError(message: String) : RuntimeException(message)

data class PreparedCarryMemoryGenerationRequest(
    val agentRequest: AgentCarryMemoryRequest,
    val fromEventId: Long?,
    val toEventId: Long?,
    val visibleEventCount: Int,
    val previousCarry: String?,
)

object CarryMemoryGenerationService {
    const val DEFAULT_MAX_EVENTS = 120
    const val DEFAULT_MAX_BULLETS = 8
    private const val MAX_EVENT_LINE_LEN = 260

    private val META_PATTERNS = listOf(
        "viewer",
        "eventid",
        "event id",
        "visible_events_tail",
        "prompt",
        "instruction",
        "scene_id",
        "merge",
        "previous carry",
        "previous_carry_memory",
    )

    fun buildRequest(
        sceneId: String,
        sessionId: String,
        viewer: Viewer.Character,
        maxEvents: Int = DEFAULT_MAX_EVENTS,
        maxBullets: Int = DEFAULT_MAX_BULLETS,
    ): PreparedCarryMemoryGenerationRequest {
        val visibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            sinceEventId = null,
            limit = maxEvents,
        )
        val lastFramePayload = visibleEvents.lastOrNull { it.type == "DM_FRAME" }?.payloadJson
        val sceneBrief = lastFramePayload?.let { SummaryGenerationService.extractTextMaybe(it) ?: it }
            ?: "No scene brief"
        val previousCarry = CarryMemoryStore.getLatest(
            characterId = viewer.characterId,
            sessionId = sessionId,
        )?.content
        val carryRelevantEvents = visibleEvents.filterNot { it.type == "DM_FRAME" }

        return PreparedCarryMemoryGenerationRequest(
            agentRequest = AgentCarryMemoryRequest(
                viewer = "character:${viewer.characterId}",
                sceneBrief = sceneBrief,
                visibleEventsTail = carryRelevantEvents.map(::renderVisibleEventLine),
                previousCarryMemory = previousCarry,
                maxBullets = maxBullets,
            ),
            fromEventId = visibleEvents.firstOrNull()?.eventId,
            toEventId = visibleEvents.lastOrNull()?.eventId,
            visibleEventCount = carryRelevantEvents.count { renderVisibleEventLine(it).isNotBlank() },
            previousCarry = previousCarry,
        )
    }

    fun validate(
        prepared: PreparedCarryMemoryGenerationRequest,
        response: AgentCarryMemoryResponse,
    ): String {
        val content = response.content.trim()
        if (content.isEmpty()) {
            throw CarryMemoryGenerationValidationError("content is required")
        }

        val lines = content.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            throw CarryMemoryGenerationValidationError("content is required")
        }
        if (lines.any { !it.startsWith("- ") }) {
            throw CarryMemoryGenerationValidationError("invalid bullet format")
        }

        val allowShort = prepared.previousCarry.isNullOrBlank() && prepared.visibleEventCount <= 1
        val minLines = if (allowShort) 2 else 4
        val maxLines = if (allowShort) minOf(4, prepared.agentRequest.maxBullets) else prepared.agentRequest.maxBullets
        if (lines.size < minLines || lines.size > maxLines) {
            throw CarryMemoryGenerationValidationError("invalid bullet count")
        }

        val lowered = content.lowercase()
        if (META_PATTERNS.any { it in lowered }) {
            throw CarryMemoryGenerationValidationError("meta content is not allowed")
        }

        return content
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
