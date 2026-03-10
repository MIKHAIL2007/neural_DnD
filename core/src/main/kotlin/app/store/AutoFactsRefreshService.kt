package app.store

import app.agents.AgentClient
import app.model.AgentFactGenerateRequest
import app.model.AgentFactGenerateResponse
import app.model.Viewer

object AutoFactsRefreshService {
    const val DEFAULT_THRESHOLD = 15
    private const val COUNT_BATCH_SIZE = 500

    suspend fun refreshIfNeeded(
        sceneId: String,
        sessionId: String,
        viewer: Viewer,
        threshold: Int = DEFAULT_THRESHOLD,
        kind: String = FactsStore.DEFAULT_KIND,
        maxEvents: Int = FactsGenerationService.DEFAULT_MAX_EVENTS,
        maxFacts: Int = FactsGenerationService.DEFAULT_MAX_FACTS,
        generate: suspend (AgentFactGenerateRequest) -> AgentFactGenerateResponse = AgentClient::generateFacts,
    ): Boolean {
        require(threshold > 0) { "threshold must be positive" }

        val viewerKey = SummaryGenerationService.viewerKeyOf(viewer)
        val refreshPoint = FactsStore.maxSourceEventIdForScene(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = viewerKey,
            kind = kind,
        )
        val newVisible = countVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            sinceEventId = refreshPoint,
        )

        if (newVisible < threshold) {
            return false
        }

        val prepared = FactsGenerationService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = viewer,
            kind = kind,
            maxEvents = maxEvents,
            maxFacts = maxFacts,
        )
        if (prepared.visibleEventIds.isEmpty()) {
            return false
        }

        val generated = generate(prepared.agentRequest)
        val validated = FactsGenerationService.validateGeneratedFacts(prepared, generated)
        validated.forEach { fact ->
            FactsStore.upsert(
                sessionId = sessionId,
                sceneId = sceneId,
                viewerKey = prepared.viewerKey,
                kind = prepared.kind,
                factKey = fact.factKey,
                factText = fact.factText,
                sourceEventId = fact.citedEventId,
                confidence = fact.confidence,
                tags = fact.tags,
            )
        }

        return true
    }

    suspend fun refreshSceneViewersBestEffort(
        sceneId: String,
        sessionId: String,
        threshold: Int = DEFAULT_THRESHOLD,
        kind: String = FactsStore.DEFAULT_KIND,
        maxEvents: Int = FactsGenerationService.DEFAULT_MAX_EVENTS,
        maxFacts: Int = FactsGenerationService.DEFAULT_MAX_FACTS,
        generate: suspend (AgentFactGenerateRequest) -> AgentFactGenerateResponse = AgentClient::generateFacts,
        onWarn: (message: String, error: Throwable?) -> Unit,
    ) {
        val viewers = try {
            buildList<Viewer> {
                add(Viewer.DM)
                CharacterStore.listPcIds(sceneId).forEach { pcId ->
                    add(Viewer.Character(pcId))
                }
            }
        } catch (e: Exception) {
            onWarn(
                "auto facts refresh skipped: failed to list viewers for sceneId=$sceneId sessionId=$sessionId",
                e,
            )
            return
        }

        for (viewer in viewers) {
            try {
                refreshIfNeeded(
                    sceneId = sceneId,
                    sessionId = sessionId,
                    viewer = viewer,
                    threshold = threshold,
                    kind = kind,
                    maxEvents = maxEvents,
                    maxFacts = maxFacts,
                    generate = generate,
                )
            } catch (e: Exception) {
                val viewerKey = SummaryGenerationService.viewerKeyOf(viewer)
                onWarn(
                    "auto facts refresh skipped: sceneId=$sceneId sessionId=$sessionId viewer=$viewerKey",
                    e,
                )
            }
        }
    }

    private fun countVisibleEvents(
        viewer: Viewer,
        sceneId: String,
        sinceEventId: Long?,
    ): Int {
        var total = 0
        var cursor = sinceEventId

        while (true) {
            val page = VisibilityRouter.listVisibleEvents(
                viewer = viewer,
                sceneId = sceneId,
                sinceEventId = cursor,
                limit = COUNT_BATCH_SIZE,
            )
            if (page.isEmpty()) {
                return total
            }

            total += page.size
            cursor = page.last().eventId
            if (page.size < COUNT_BATCH_SIZE) {
                return total
            }
        }
    }
}
