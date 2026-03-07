package app.store

import app.Db
import app.model.AgentFactRetrieveRequest
import app.model.AgentFactRetrieveResponse
import app.model.AgentFactRetrieveSelected
import app.model.Viewer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class RuntimeFactsForRespondServiceTest {
    @Test
    fun withRetrievedFactsUsesRetrievedSubsetAndQueryComesFromCurrentTruthOnly() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()
        val viewerKey = "character:$pcId"
        val viewer = Viewer.Character(pcId)
        val citedEventId = VisibilityRouter.listVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            limit = 10,
        ).first().eventId

        SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = viewerKey,
            kind = SummariesStore.DEFAULT_KIND,
            content = "MID_SUMMARY_ONLY_MARKER",
            fromEventId = null,
            toEventId = null,
        )
        CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = pcId,
            originSceneId = sceneId,
            content = "- CARRY_MEMORY_ONLY_MARKER",
            fromEventId = null,
            toEventId = null,
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = viewerKey,
            factKey = "npc:innkeeper",
            factText = "Innkeeper might know about the captain's debt.",
            sourceEventId = citedEventId,
            confidence = 0.7,
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = viewerKey,
            factKey = "rumor:marker",
            factText = "FACT_MEMORY_ONLY_MARKER",
            sourceEventId = citedEventId,
            confidence = 0.4,
        )
        EventStore.appendEvent(
            ts = "2026-03-07T00:00:10Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_NARRATION",
            actorId = null,
            payloadJson = """{"text":"TRUTH_EVENT_ONLY_MARKER"}""",
            visibility = "scene:$sceneId",
        )

        val baseContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 60,
            viewer = viewer,
        )
        assertEquals(2, baseContext.facts.size)
        var capturedRequest: AgentFactRetrieveRequest? = null

        val runtimeContext = RuntimeFactsForRespondService.withRetrievedFacts(
            baseContext = baseContext,
            viewer = viewer,
            retrieveFacts = { request ->
                capturedRequest = request
                AgentFactRetrieveResponse(
                    selected = listOf(
                        AgentFactRetrieveSelected(
                            factKey = "npc:innkeeper",
                            citedEventId = citedEventId,
                            score = 0.92,
                            why = "Most relevant fact.",
                        ),
                    ),
                )
            },
            onWarn = { message, error ->
                fail("unexpected warning: $message ${error?.message.orEmpty()}")
            },
        )

        assertEquals(listOf("npc:innkeeper"), runtimeContext.facts.map { it.factKey })
        val query = capturedRequest?.query ?: fail("retrieve request should be captured")
        assertTrue(query.contains(baseContext.sceneBrief))
        assertTrue(query.contains("TRUTH_EVENT_ONLY_MARKER"))
        assertFalse(query.contains("FACT_MEMORY_ONLY_MARKER"))
        assertFalse(query.contains("MID_SUMMARY_ONLY_MARKER"))
        assertFalse(query.contains("CARRY_MEMORY_ONLY_MARKER"))
    }

    @Test
    fun withRetrievedFactsIsFailOpenAndFallsBackToEmptyFacts() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()
        val viewerKey = "character:$pcId"
        val viewer = Viewer.Character(pcId)
        val citedEventId = VisibilityRouter.listVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            limit = 10,
        ).first().eventId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = viewerKey,
            factKey = "npc:innkeeper",
            factText = "Innkeeper might know about the captain's debt.",
            sourceEventId = citedEventId,
            confidence = 0.7,
        )

        val baseContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 60,
            viewer = viewer,
        )
        assertEquals(1, baseContext.facts.size)

        val warnings = mutableListOf<String>()
        val runtimeContext = RuntimeFactsForRespondService.withRetrievedFacts(
            baseContext = baseContext,
            viewer = viewer,
            retrieveFacts = {
                throw RuntimeException("agent unavailable")
            },
            onWarn = { message, _ -> warnings += message },
        )

        assertTrue(warnings.any { it.contains("agent call failed") })
        assertTrue(runtimeContext.facts.isEmpty())
    }
}
