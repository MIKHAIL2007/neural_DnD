package app.store

import app.Db
import app.model.AgentFactGenerateRequest
import app.model.AgentFactGenerateResponse
import app.model.AgentGeneratedFact
import app.model.Viewer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoFactsRefreshServiceTest {
    @Test
    fun refreshIfNeededGeneratesWhenNewVisibleEventsReachThreshold() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val initialEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.DM,
            sceneId = sceneId,
            limit = 10,
        ).last().eventId
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            kind = FactsStore.DEFAULT_KIND,
            factKey = "refresh:pointer",
            factText = "initial pointer",
            sourceEventId = initialEventId,
            confidence = null,
        )

        repeat(15) { idx ->
            EventStore.appendEvent(
                ts = "2026-03-10T00:00:${10 + idx}Z",
                sessionId = sessionId,
                sceneId = sceneId,
                type = "DM_NARRATION",
                actorId = null,
                payloadJson = """{"text":"narration #$idx"}""",
                visibility = "scene:$sceneId",
            )
        }

        var generateCalls = 0
        val refreshed = AutoFactsRefreshService.refreshIfNeeded(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.DM,
            threshold = 15,
            generate = { request ->
                generateCalls += 1
                AgentFactGenerateResponse(
                    facts = listOf(
                        AgentGeneratedFact(
                            factKey = "auto:dm",
                            factText = "dm fact",
                            citedEventId = extractLastEventId(request),
                        ),
                    ),
                )
            },
        )

        assertTrue(refreshed)
        assertEquals(1, generateCalls)
        val saved = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "dm",
            kind = FactsStore.DEFAULT_KIND,
            limit = 200,
        ).firstOrNull { it.sceneId == sceneId && it.factKey == "auto:dm" }
        assertNotNull(saved)
        assertNotNull(saved.sourceEventId)
        Unit
    }

    @Test
    fun refreshIfNeededSkipsWhenNewVisibleEventsBelowThreshold() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val initialEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.DM,
            sceneId = sceneId,
            limit = 10,
        ).last().eventId
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            kind = FactsStore.DEFAULT_KIND,
            factKey = "refresh:pointer",
            factText = "initial pointer",
            sourceEventId = initialEventId,
            confidence = null,
        )

        repeat(14) { idx ->
            EventStore.appendEvent(
                ts = "2026-03-10T00:01:${10 + idx}Z",
                sessionId = sessionId,
                sceneId = sceneId,
                type = "DM_NARRATION",
                actorId = null,
                payloadJson = """{"text":"narration #$idx"}""",
                visibility = "scene:$sceneId",
            )
        }

        var generateCalls = 0
        val refreshed = AutoFactsRefreshService.refreshIfNeeded(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.DM,
            threshold = 15,
            generate = { _ ->
                generateCalls += 1
                AgentFactGenerateResponse(facts = emptyList())
            },
        )

        assertFalse(refreshed)
        assertEquals(0, generateCalls)
    }

    @Test
    fun refreshSceneViewersBestEffortIsFailOpen() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val warnings = mutableListOf<String>()
        val calledViewers = mutableListOf<String>()

        AutoFactsRefreshService.refreshSceneViewersBestEffort(
            sceneId = sceneId,
            sessionId = sessionId,
            threshold = 1,
            generate = { request ->
                calledViewers += request.viewer
                if (request.viewer == "dm") {
                    throw IllegalStateException("facts backend down")
                }
                AgentFactGenerateResponse(
                    facts = listOf(
                        AgentGeneratedFact(
                            factKey = "auto:${request.viewer}",
                            factText = "ok",
                            citedEventId = extractLastEventId(request),
                        ),
                    ),
                )
            },
            onWarn = { message, _ -> warnings += message },
        )

        assertTrue(calledViewers.contains("dm"))
        seeded.pcIds.forEach { pcId ->
            assertTrue(calledViewers.contains("character:$pcId"))
            val saved = assertNotNull(
                FactsStore.list(
                    sessionId = sessionId,
                    viewerKey = "character:$pcId",
                    kind = FactsStore.DEFAULT_KIND,
                    limit = 200,
                ).firstOrNull { it.factKey == "auto:character:$pcId" },
            )
            assertEquals(sceneId, saved.sceneId)
        }
        assertEquals(1, warnings.size)
        assertTrue(warnings.first().contains("viewer=dm"))
        val dmFact = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "dm",
            kind = FactsStore.DEFAULT_KIND,
            limit = 200,
        ).firstOrNull { it.factKey == "auto:dm" }
        assertNull(dmFact)
    }

    @Test
    fun refreshSceneViewersBestEffortRespectsViewerVisibilityScope() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val pc1 = seeded.pcIds.first()
        val pc2 = seeded.pcIds.last()

        repeat(15) { idx ->
            EventStore.appendEvent(
                ts = "2026-03-10T00:02:${10 + idx}Z",
                sessionId = sessionId,
                sceneId = sceneId,
                type = "SYSTEM",
                actorId = null,
                payloadJson = """{"text":"pc1 secret #$idx"}""",
                visibility = "character:$pc1",
            )
        }

        val calledViewers = mutableSetOf<String>()
        AutoFactsRefreshService.refreshSceneViewersBestEffort(
            sceneId = sceneId,
            sessionId = sessionId,
            threshold = 15,
            generate = { request ->
                calledViewers += request.viewer
                AgentFactGenerateResponse(
                    facts = listOf(
                        AgentGeneratedFact(
                            factKey = "scope:${request.viewer}",
                            factText = "scope fact",
                            citedEventId = extractLastEventId(request),
                        ),
                    ),
                )
            },
            onWarn = { _, _ -> },
        )

        assertTrue(calledViewers.contains("dm"))
        assertTrue(calledViewers.contains("character:$pc1"))
        assertFalse(calledViewers.contains("character:$pc2"))

        val dmFact = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "dm",
            kind = FactsStore.DEFAULT_KIND,
            limit = 200,
        ).firstOrNull { it.factKey == "scope:dm" }
        assertNotNull(dmFact)
        val pc1Fact = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "character:$pc1",
            kind = FactsStore.DEFAULT_KIND,
            limit = 200,
        ).firstOrNull { it.factKey == "scope:character:$pc1" }
        assertNotNull(pc1Fact)
        val pc2Fact = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "character:$pc2",
            kind = FactsStore.DEFAULT_KIND,
            limit = 200,
        ).firstOrNull { it.factKey == "scope:character:$pc2" }
        assertNull(pc2Fact)
    }

    @Test
    fun refreshIfNeededUsesSceneLocalRefreshPoint() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneA = seeded.sceneId
        val sceneB = SceneStore.createScene(sessionId = sessionId, name = "Scene B").sceneId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneA,
            viewerKey = "dm",
            kind = FactsStore.DEFAULT_KIND,
            factKey = "other-scene:pointer",
            factText = "pointer in another scene",
            sourceEventId = 9_000_000L,
            confidence = null,
        )

        repeat(15) { idx ->
            EventStore.appendEvent(
                ts = "2026-03-10T00:03:${10 + idx}Z",
                sessionId = sessionId,
                sceneId = sceneB,
                type = "DM_NARRATION",
                actorId = null,
                payloadJson = """{"text":"scene-b narration #$idx"}""",
                visibility = "scene:$sceneB",
            )
        }

        var generateCalls = 0
        val refreshed = AutoFactsRefreshService.refreshIfNeeded(
            sceneId = sceneB,
            sessionId = sessionId,
            viewer = Viewer.DM,
            threshold = 15,
            generate = { request ->
                generateCalls += 1
                AgentFactGenerateResponse(
                    facts = listOf(
                        AgentGeneratedFact(
                            factKey = "scene-b:auto",
                            factText = "scene-b fact",
                            citedEventId = extractLastEventId(request),
                        ),
                    ),
                )
            },
        )

        assertTrue(refreshed)
        assertEquals(1, generateCalls)
        val sceneBFact = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "dm",
            kind = FactsStore.DEFAULT_KIND,
            limit = 200,
        ).firstOrNull { it.factKey == "scene-b:auto" }
        assertNotNull(sceneBFact)
        assertEquals(sceneB, sceneBFact.sceneId)
    }

    private fun extractLastEventId(request: AgentFactGenerateRequest): Long {
        val tail = request.visibleEventsTail.lastOrNull()
            ?: error("visibleEventsTail is empty")
        val eventId = EVENT_ID_REGEX.find(tail)?.groupValues?.get(1)?.toLongOrNull()
        return eventId ?: error("failed to parse eventId from: $tail")
    }

    companion object {
        private val EVENT_ID_REGEX = """eventId=(\d+)""".toRegex()
    }
}
