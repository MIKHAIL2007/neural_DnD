package app.store

import app.Db
import app.model.AgentFactRetrieveResponse
import app.model.AgentFactRetrieveSelected
import app.model.AgentResponse
import app.model.Viewer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuntimeRespondFlowRegressionTest {
    @Test
    fun directLikeRespondFlowUsesRetrievedFactsSubset() = runBlocking {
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
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = viewerKey,
            factKey = "rumor:captain",
            factText = "A captain has debts.",
            sourceEventId = citedEventId,
            confidence = 0.2,
        )

        val baseContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 60,
            viewer = viewer,
        )
        val runtimeContext = RuntimeFactsForRespondService.withRetrievedFacts(
            baseContext = baseContext,
            viewer = viewer,
            retrieveFacts = {
                AgentFactRetrieveResponse(
                    selected = listOf(
                        AgentFactRetrieveSelected(
                            factKey = "npc:innkeeper",
                            citedEventId = citedEventId,
                            score = 0.91,
                            why = "Most relevant fact.",
                        ),
                    ),
                )
            },
            onWarn = { _, _ -> },
        )

        var respondCalled = false
        val response = respondStub(runtimeContext) { runtimeFacts ->
            respondCalled = true
            assertEquals(listOf("npc:innkeeper"), runtimeFacts)
        }

        assertTrue(respondCalled)
        assertEquals("stay_silent", response.mode)
    }

    @Test
    fun directLikeRespondFlowIsFailOpenAndStillCallsRespond() = runBlocking {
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
        val runtimeContext = RuntimeFactsForRespondService.withRetrievedFacts(
            baseContext = baseContext,
            viewer = viewer,
            retrieveFacts = { throw RuntimeException("retrieval unavailable") },
            onWarn = { _, _ -> },
        )

        var respondCalled = false
        val response = respondStub(runtimeContext) { runtimeFacts ->
            respondCalled = true
            assertTrue(runtimeFacts.isEmpty())
        }

        assertTrue(respondCalled)
        assertEquals("stay_silent", response.mode)
    }

    private fun respondStub(
        context: app.model.ContextPacket,
        assertFacts: (List<String>) -> Unit,
    ): AgentResponse {
        assertFacts(context.facts.map { it.factKey })
        return AgentResponse(
            observable_text = "",
            private_thoughts = "",
            ooc_to_dm = "",
            plan_intent = "",
            bid_to_speak = 0.1,
            mode = "stay_silent",
            reason = "test",
            state_observable = "",
        )
    }
}
