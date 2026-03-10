package app.store

import app.agents.AgentClient
import app.model.AgentSummaryRequest
import app.model.AgentSummaryResponse
import app.model.Viewer

object MidSummaryAutoRefreshService {
    const val DEFAULT_THRESHOLD = 8
    private const val COUNT_BATCH_SIZE = 500

    suspend fun refreshIfNeeded(
        sceneId: String,
        sessionId: String,
        viewer: Viewer,
        threshold: Int = DEFAULT_THRESHOLD,
        kind: String = SummariesStore.DEFAULT_KIND,
        summarize: suspend (AgentSummaryRequest) -> AgentSummaryResponse = AgentClient::summarize,
    ): Boolean {
        require(threshold > 0) { "threshold must be positive" }

        val viewerKey = SummaryGenerationService.viewerKeyOf(viewer)
        val latestSummary = SummariesStore.getLatest(
            sceneId = sceneId,
            viewerKey = viewerKey,
            kind = kind,
        )

        val newVisible = if (latestSummary?.toEventId != null) {
            countVisibleEvents(
                viewer = viewer,
                sceneId = sceneId,
                sinceEventId = latestSummary.toEventId,
            )
        } else {
            countVisibleEvents(
                viewer = viewer,
                sceneId = sceneId,
                sinceEventId = null,
            )
        }

        if (newVisible < threshold) {
            return false
        }

        val summaryRequest = SummaryGenerationService.buildRequest(
            sceneId = sceneId,
            viewer = viewer,
            kind = kind,
            maxEvents = SummaryGenerationService.DEFAULT_MAX_EVENTS,
        )
        val generated = summarize(summaryRequest)
        SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = summaryRequest.viewer,
            kind = kind,
            content = generated.content,
            fromEventId = generated.fromEventId,
            toEventId = generated.toEventId,
        )
        return true
    }

    suspend fun refreshSceneViewersBestEffort(
        sceneId: String,
        sessionId: String,
        threshold: Int = DEFAULT_THRESHOLD,
        kind: String = SummariesStore.DEFAULT_KIND,
        summarize: suspend (AgentSummaryRequest) -> AgentSummaryResponse = AgentClient::summarize,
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
                "mid summary auto-refresh skipped: failed to list viewers for sceneId=$sceneId sessionId=$sessionId",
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
                    summarize = summarize,
                )
            } catch (e: Exception) {
                val viewerKey = SummaryGenerationService.viewerKeyOf(viewer)
                onWarn(
                    "mid summary auto-refresh skipped: sceneId=$sceneId sessionId=$sessionId viewer=$viewerKey",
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
