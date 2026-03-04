package app.store

import app.Db
import app.model.AgentFactRetrieveResponse
import app.model.AgentFactRetrieveSelected
import app.model.Viewer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FactsLlmRetrievalServiceTest {
    @Test
    fun buildRequestUsesViewerScopedCandidatesOnly() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        val visibleEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(pcId),
            sceneId = sceneId,
            limit = 10,
        ).first().eventId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:innkeeper",
            factText = "DM fact",
            sourceEventId = visibleEventId,
            confidence = 0.8,
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "PC fact",
            sourceEventId = visibleEventId,
            confidence = 0.4,
        )

        val prepared = FactsLlmRetrievalService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            q = "innkeeper",
        )

        assertEquals(listOf("npc:innkeeper"), prepared.agentRequest.candidates.map { it.factKey })
        assertEquals("PC fact", prepared.agentRequest.candidates.first().factText)
        assertTrue(prepared.candidatesByKey.values.none { it.factText == "DM fact" })
    }

    @Test
    fun validateAndProjectRejectsMismatchedCitedEventId() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()
        val visibleEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(pcId),
            sceneId = sceneId,
            limit = 10,
        ).first().eventId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "PC fact",
            sourceEventId = visibleEventId,
            confidence = 0.4,
        )

        val prepared = FactsLlmRetrievalService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            q = "innkeeper",
        )

        assertFailsWith<FactsLlmRetrievalValidationError> {
            FactsLlmRetrievalService.validateAndProject(
                prepared,
                AgentFactRetrieveResponse(
                    selected = listOf(
                        AgentFactRetrieveSelected(
                            factKey = "npc:innkeeper",
                            citedEventId = visibleEventId + 999,
                            score = 0.8,
                            why = "Relevant memory",
                        ),
                    ),
                ),
            )
        }
    }

    @Test
    fun validateAndProjectRejectsNonVisibleCitedEventId() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        val hiddenEventId = EventStore.appendEvent(
            ts = "2026-03-03T00:00:01Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = """{"text":"DM-only hidden clue"}""",
            visibility = "dm_only",
        )

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            factKey = "rumor:hidden",
            factText = "A hidden rumor",
            sourceEventId = hiddenEventId,
            confidence = 0.2,
        )

        val prepared = FactsLlmRetrievalService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            q = "rumor",
        )

        assertFailsWith<FactsLlmRetrievalValidationError> {
            FactsLlmRetrievalService.validateAndProject(
                prepared,
                AgentFactRetrieveResponse(
                    selected = listOf(
                        AgentFactRetrieveSelected(
                            factKey = "rumor:hidden",
                            citedEventId = hiddenEventId,
                            score = 0.7,
                            why = "Relevant memory",
                        ),
                    ),
                ),
            )
        }
    }

    @Test
    fun validateAndProjectAcceptsVisibleOlderEventOutsideTailWindow() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()
        val olderVisibleEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(pcId),
            sceneId = sceneId,
            limit = 10,
        ).first().eventId

        EventStore.appendEvent(
            ts = "2026-03-03T00:00:05Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_NARRATION",
            actorId = null,
            payloadJson = """{"text":"A new visible scene detail appears."}""",
            visibility = "scene:$sceneId",
        )

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "The barkeep might be called Bran",
            sourceEventId = olderVisibleEventId,
            confidence = 0.4,
        )

        val prepared = FactsLlmRetrievalService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            q = "innkeeper",
            maxEvents = 1,
        )

        val response = FactsLlmRetrievalService.validateAndProject(
            prepared,
            AgentFactRetrieveResponse(
                selected = listOf(
                    AgentFactRetrieveSelected(
                        factKey = "npc:innkeeper",
                        citedEventId = olderVisibleEventId,
                        score = 0.81,
                        why = "This is still relevant.",
                    ),
                ),
            ),
        )

        assertEquals(1, response.size)
        assertEquals(olderVisibleEventId, response.first().sourceEventId)
    }

    @Test
    fun validateAndProjectReturnsFactsOnHappyPath() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()
        val visibleEventId = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(pcId),
            sceneId = sceneId,
            limit = 10,
        ).first().eventId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "The barkeep might be called Bran",
            sourceEventId = visibleEventId,
            confidence = 0.4,
            tags = listOf("npc", "rumor"),
        )

        val prepared = FactsLlmRetrievalService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            q = "innkeeper",
        )

        val response = FactsLlmRetrievalService.validateAndProject(
            prepared,
            AgentFactRetrieveResponse(
                selected = listOf(
                    AgentFactRetrieveSelected(
                        factKey = "npc:innkeeper",
                        citedEventId = visibleEventId,
                        score = 0.73,
                        why = "This matches the current question.",
                    ),
                ),
            ),
        )

        assertEquals(1, response.size)
        assertEquals("npc:innkeeper", response.first().factKey)
        assertEquals("The barkeep might be called Bran", response.first().factText)
        assertEquals(visibleEventId, response.first().sourceEventId)
        assertEquals(listOf("npc", "rumor"), response.first().tags)
        assertEquals(0.73, response.first().score)
    }

    @Test
    fun buildRequestIncludesCandidatesFromAnotherSceneInSameSession() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneA = seeded.sceneId
        val pcId = seeded.pcIds.first()

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneA,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "The barkeep might be called Bran",
            sourceEventId = 1L,
            confidence = 0.4,
        )

        val sceneB = SceneStore.createScene(sessionId, "Scene B")
        CharacterStore.moveCharacter(pcId, sceneB.sceneId)

        val prepared = FactsLlmRetrievalService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneB.sceneId,
            viewer = Viewer.Character(pcId),
            q = "innkeeper",
            maxEvents = 1,
        )

        assertEquals(listOf("npc:innkeeper"), prepared.agentRequest.candidates.map { it.factKey })
        assertEquals(sceneA, prepared.candidatesByKey.getValue("npc:innkeeper").sceneId)
    }
}
