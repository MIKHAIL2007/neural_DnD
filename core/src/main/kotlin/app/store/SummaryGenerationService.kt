package app.store

import app.model.AgentSummaryRequest
import app.model.Event
import app.model.Viewer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object SummaryGenerationService {
    const val DEFAULT_MAX_EVENTS = 120
    private const val MAX_EVENT_LINE_LEN = 260

    fun viewerKeyOf(viewer: Viewer): String {
        return when (viewer) {
            Viewer.DM -> "dm"
            is Viewer.Character -> "character:${viewer.characterId}"
        }
    }

    fun buildRequest(
        sceneId: String,
        viewer: Viewer,
        kind: String = SummariesStore.DEFAULT_KIND,
        maxEvents: Int = DEFAULT_MAX_EVENTS,
    ): AgentSummaryRequest {
        require(maxEvents > 0) { "maxEvents must be positive" }

        val visibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            sinceEventId = null,
            limit = maxEvents,
        )
        val viewerKey = viewerKeyOf(viewer)
        val previousSummary = SummariesStore.getLatest(
            sceneId = sceneId,
            viewerKey = viewerKey,
            kind = kind,
        )?.content
        val lastFramePayload = visibleEvents.lastOrNull { it.type == "DM_FRAME" }?.payloadJson

        return AgentSummaryRequest(
            viewer = viewerKey,
            kind = kind,
            sceneId = sceneId,
            previousSummary = previousSummary,
            sceneBrief = lastFramePayload?.let { extractTextMaybe(it) ?: it } ?: "No scene brief",
            visibleEventsTail = visibleEvents.map(::renderVisibleEventLine),
            fromEventId = visibleEvents.firstOrNull()?.eventId,
            toEventId = visibleEvents.lastOrNull()?.eventId,
        )
    }

    fun extractTextMaybe(payloadJson: String): String? {
        return try {
            Json.parseToJsonElement(payloadJson)
                .jsonObject["text"]
                ?.jsonPrimitive
                ?.contentOrNull
        } catch (_: Exception) {
            null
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
