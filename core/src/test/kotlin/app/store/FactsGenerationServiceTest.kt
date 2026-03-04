package app.store

import app.Db
import app.model.AgentFactGenerateResponse
import app.model.AgentGeneratedFact
import app.model.Viewer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FactsGenerationServiceTest {
    @Test
    fun validateGeneratedFactsHappyPathCanBeSaved() {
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

        val prepared = FactsGenerationService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            maxEvents = 10,
            maxFacts = 5,
        )

        val validated = FactsGenerationService.validateGeneratedFacts(
            prepared,
            AgentFactGenerateResponse(
                facts = listOf(
                    AgentGeneratedFact(
                        factKey = "npc:innkeeper",
                        factText = "The barkeep might be called Bran",
                        citedEventId = visibleEventId,
                        confidence = 0.6,
                        tags = listOf("npc", "rumor"),
                    ),
                ),
            ),
        )

        val saved = validated.map { fact ->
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

        assertEquals(1, saved.size)
        assertEquals("npc:innkeeper", saved.first().factKey)
        assertEquals(visibleEventId, saved.first().sourceEventId)
        assertEquals(listOf("npc", "rumor"), saved.first().tags)
    }

    @Test
    fun validateGeneratedFactsRejectsCitedEventIdOutsideVisibleWindow() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()
        val hiddenEventId = EventStore.appendEvent(
            ts = "2026-03-04T00:00:01Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = """{"text":"dm secret"}""",
            visibility = "dm_only",
        )

        val prepared = FactsGenerationService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            maxEvents = 10,
            maxFacts = 5,
        )

        assertFailsWith<FactsGenerationValidationError> {
            FactsGenerationService.validateGeneratedFacts(
                prepared,
                AgentFactGenerateResponse(
                    facts = listOf(
                        AgentGeneratedFact(
                            factKey = "rumor:hidden",
                            factText = "A hidden rumor",
                            citedEventId = hiddenEventId,
                        ),
                    ),
                ),
            )
        }
    }

    @Test
    fun validateGeneratedFactsRejectsMissingCitedEventId() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        val prepared = FactsGenerationService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
            maxEvents = 10,
            maxFacts = 5,
        )

        assertFailsWith<FactsGenerationValidationError> {
            FactsGenerationService.validateGeneratedFacts(
                prepared,
                AgentFactGenerateResponse(
                    facts = listOf(
                        AgentGeneratedFact(
                            factKey = "npc:innkeeper",
                            factText = "The barkeep might be called Bran",
                            citedEventId = null,
                        ),
                    ),
                ),
            )
        }
    }

    @Test
    fun buildRequestIncludesExistingFactsFromAnotherSceneInSameSession() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneA = seeded.sceneId
        val pcId = seeded.pcIds.first()

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneA,
            viewerKey = "character:$pcId",
            kind = FactsStore.DEFAULT_KIND,
            factKey = "npc:innkeeper",
            factText = "The barkeep might be called Bran",
            sourceEventId = 1L,
            confidence = 0.4,
            tags = listOf("npc"),
        )

        val sceneB = SceneStore.createScene(sessionId, "Scene B")
        CharacterStore.moveCharacter(pcId, sceneB.sceneId)

        val prepared = FactsGenerationService.buildRequest(
            sessionId = sessionId,
            sceneId = sceneB.sceneId,
            viewer = Viewer.Character(pcId),
            maxEvents = 10,
            maxFacts = 5,
        )

        assertEquals(listOf("npc:innkeeper"), prepared.agentRequest.existingFacts.map { it.factKey })
        assertEquals("The barkeep might be called Bran", prepared.agentRequest.existingFacts.first().factText)
    }
}
