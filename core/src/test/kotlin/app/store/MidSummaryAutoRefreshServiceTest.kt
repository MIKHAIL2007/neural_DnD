package app.store

import app.Db
import app.model.AgentSummaryRequest
import app.model.AgentSummaryResponse
import app.model.Viewer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MidSummaryAutoRefreshServiceTest {
    @Test
    fun refreshIfNeededGeneratesWhenNewVisibleEventsReachThreshold() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val initialToEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.DM,
            sceneId = sceneId,
            limit = 10,
        ).last().eventId

        SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = "dm",
            content = "existing summary",
            fromEventId = initialToEventId,
            toEventId = initialToEventId,
        )

        repeat(8) { idx ->
            EventStore.appendEvent(
                ts = "2026-03-01T00:00:${10 + idx}Z",
                sessionId = sessionId,
                sceneId = sceneId,
                type = "DM_NARRATION",
                actorId = null,
                payloadJson = """{"text":"Narration #$idx"}""",
                visibility = "scene:$sceneId",
            )
        }

        var summarizeCalls = 0
        var capturedRequest: AgentSummaryRequest? = null
        val refreshed = MidSummaryAutoRefreshService.refreshIfNeeded(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.DM,
            threshold = 8,
            summarize = { request ->
                summarizeCalls += 1
                capturedRequest = request
                AgentSummaryResponse(
                    content = "auto refreshed summary",
                    fromEventId = request.fromEventId,
                    toEventId = request.toEventId,
                )
            },
        )

        assertTrue(refreshed)
        assertEquals(1, summarizeCalls)
        val saved = assertNotNull(SummariesStore.getLatest(sceneId = sceneId, viewerKey = "dm"))
        assertEquals("auto refreshed summary", saved.content)
        assertEquals(capturedRequest?.toEventId, saved.toEventId)
    }

    @Test
    fun refreshIfNeededSkipsWhenNewVisibleEventsAreBelowThreshold() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val initialToEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.DM,
            sceneId = sceneId,
            limit = 10,
        ).last().eventId

        SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = "dm",
            content = "existing summary",
            fromEventId = initialToEventId,
            toEventId = initialToEventId,
        )

        repeat(7) { idx ->
            EventStore.appendEvent(
                ts = "2026-03-01T00:01:${10 + idx}Z",
                sessionId = sessionId,
                sceneId = sceneId,
                type = "DM_NARRATION",
                actorId = null,
                payloadJson = """{"text":"Narration #$idx"}""",
                visibility = "scene:$sceneId",
            )
        }

        var summarizeCalls = 0
        val refreshed = MidSummaryAutoRefreshService.refreshIfNeeded(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.DM,
            threshold = 8,
            summarize = { _ ->
                summarizeCalls += 1
                AgentSummaryResponse(content = "should not be generated")
            },
        )

        assertFalse(refreshed)
        assertEquals(0, summarizeCalls)
        val saved = assertNotNull(SummariesStore.getLatest(sceneId = sceneId, viewerKey = "dm"))
        assertEquals("existing summary", saved.content)
        assertEquals(initialToEventId, saved.toEventId)
    }

    @Test
    fun refreshSceneViewersBestEffortContinuesWhenOneViewerFails() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val warnings = mutableListOf<String>()
        val calledViewers = mutableListOf<String>()

        MidSummaryAutoRefreshService.refreshSceneViewersBestEffort(
            sceneId = sceneId,
            sessionId = sessionId,
            threshold = 1,
            summarize = { request ->
                calledViewers += request.viewer
                if (request.viewer == "dm") {
                    throw IllegalStateException("summary backend down")
                }
                AgentSummaryResponse(
                    content = "summary for ${request.viewer}",
                    fromEventId = request.fromEventId,
                    toEventId = request.toEventId,
                )
            },
            onWarn = { message, _ -> warnings += message },
        )

        assertTrue(calledViewers.contains("dm"))
        seeded.pcIds.forEach { pcId ->
            assertTrue(calledViewers.contains("character:$pcId"))
        }

        assertEquals(1, warnings.size)
        assertTrue(warnings.first().contains("viewer=dm"))
        assertNull(SummariesStore.getLatest(sceneId = sceneId, viewerKey = "dm"))
        seeded.pcIds.forEach { pcId ->
            val saved = assertNotNull(
                SummariesStore.getLatest(
                    sceneId = sceneId,
                    viewerKey = "character:$pcId",
                ),
            )
            assertEquals("summary for character:$pcId", saved.content)
        }
    }

    @Test
    fun refreshIfNeededUsesSummaryPipelineBuildRequestAndUpsert() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val expectedRequest = SummaryGenerationService.buildRequest(
            sceneId = sceneId,
            viewer = Viewer.DM,
            kind = SummariesStore.DEFAULT_KIND,
            maxEvents = SummaryGenerationService.DEFAULT_MAX_EVENTS,
        )

        var capturedRequest: AgentSummaryRequest? = null
        val refreshed = MidSummaryAutoRefreshService.refreshIfNeeded(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.DM,
            threshold = 1,
            summarize = { request ->
                capturedRequest = request
                AgentSummaryResponse(
                    content = "pipeline summary",
                    fromEventId = 777L,
                    toEventId = 888L,
                )
            },
        )

        assertTrue(refreshed)
        assertEquals(expectedRequest, capturedRequest)
        val saved = assertNotNull(SummariesStore.getLatest(sceneId = sceneId, viewerKey = "dm"))
        assertEquals("pipeline summary", saved.content)
        assertEquals(777L, saved.fromEventId)
        assertEquals(888L, saved.toEventId)
    }
}
