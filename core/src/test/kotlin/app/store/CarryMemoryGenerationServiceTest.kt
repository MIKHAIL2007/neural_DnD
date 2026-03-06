package app.store

import app.Db
import app.model.AgentCarryMemoryResponse
import app.model.Viewer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CarryMemoryGenerationServiceTest {
    @Test
    fun buildRequestKeepsSceneBriefButExcludesDmFrameFromVisibleEventsTail() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val characterId = seeded.pcIds.first()

        EventStore.appendEvent(
            ts = "2026-03-04T00:00:10Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_FRAME",
            actorId = null,
            payloadJson = """{"text":"FRAME_2"}""",
            visibility = "scene:$sceneId",
        )
        EventStore.appendEvent(
            ts = "2026-03-04T00:00:11Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "NPC_SAY",
            actorId = null,
            payloadJson = """{"text":"Branna mentions a debt."}""",
            visibility = "scene:$sceneId",
        )

        val prepared = CarryMemoryGenerationService.buildRequest(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.Character(characterId),
            maxEvents = 120,
            maxBullets = 8,
        )

        assertEquals("FRAME_2", prepared.agentRequest.sceneBrief)
        assertEquals(1, prepared.agentRequest.visibleEventsTail.size)
        assertEquals(1, prepared.visibleEventCount)
        assertEquals(false, prepared.agentRequest.visibleEventsTail.any { "type=DM_FRAME" in it })
        assertEquals(true, prepared.agentRequest.visibleEventsTail.first().contains("type=NPC_SAY"))
    }

    @Test
    fun validateHappyPathCanBeSavedAndThenLoadedIntoContext() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val characterId = seeded.pcIds.first()

        val prepared = CarryMemoryGenerationService.buildRequest(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.Character(characterId),
            maxEvents = 120,
            maxBullets = 8,
        )

        val content = CarryMemoryGenerationService.validate(
            prepared,
            AgentCarryMemoryResponse(
                content = "- I remember the tavern around me.\n- I should stay alert to what is said here.",
                fromEventId = null,
                toEventId = null,
            ),
        )

        CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = characterId,
            originSceneId = sceneId,
            content = content,
            fromEventId = prepared.fromEventId,
            toEventId = prepared.toEventId,
        )

        val context = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = characterId,
            maxEvents = 200,
            viewer = Viewer.Character(characterId),
        )

        assertEquals(content, context.carryMemory)
    }

    @Test
    fun validateRejectsMetaAndDoesNotWriteAnything() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val characterId = seeded.pcIds.first()

        val prepared = CarryMemoryGenerationService.buildRequest(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.Character(characterId),
            maxEvents = 120,
            maxBullets = 8,
        )

        assertFailsWith<CarryMemoryGenerationValidationError> {
            CarryMemoryGenerationService.validate(
                prepared,
                AgentCarryMemoryResponse(
                    content = "- The prompt says the viewer saw this.\n- I should merge that memory.",
                    fromEventId = null,
                    toEventId = null,
                ),
            )
        }

        assertNull(CarryMemoryStore.getLatest(characterId = characterId, sessionId = sessionId))
    }

    @Test
    fun shortFormatIsAllowedOnlyForSparseContextWithoutPreviousCarry() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val characterId = seeded.pcIds.first()

        val preparedWithoutPrevious = CarryMemoryGenerationService.buildRequest(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.Character(characterId),
            maxEvents = 120,
            maxBullets = 8,
        )

        val shortContent = "- I remember the current scene.\n- I should keep listening."
        assertEquals(
            shortContent,
            CarryMemoryGenerationService.validate(
                preparedWithoutPrevious,
                AgentCarryMemoryResponse(
                    content = shortContent,
                    fromEventId = null,
                    toEventId = null,
                ),
            ),
        )

        CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = characterId,
            originSceneId = sceneId,
            content = "Existing carry memory",
            fromEventId = 1L,
            toEventId = 1L,
        )

        val preparedWithPrevious = CarryMemoryGenerationService.buildRequest(
            sceneId = sceneId,
            sessionId = sessionId,
            viewer = Viewer.Character(characterId),
            maxEvents = 120,
            maxBullets = 8,
        )

        assertFailsWith<CarryMemoryGenerationValidationError> {
            CarryMemoryGenerationService.validate(
                preparedWithPrevious,
                AgentCarryMemoryResponse(
                    content = shortContent,
                    fromEventId = null,
                    toEventId = null,
                ),
            )
        }
    }
}
