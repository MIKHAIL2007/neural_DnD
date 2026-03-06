package app.store

import app.Db
import app.model.AgentCarryMemoryRequest
import app.model.AgentCarryMemoryResponse
import app.model.Viewer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CarryMemorySnapshotOnMoveServiceTest {
    @Test
    fun snapshotOnMoveSavesCarryMemoryAndContextInNewSceneSeesIt() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneA = seeded.sceneId
        val characterId = seeded.pcIds.first()
        val sceneB = SceneStore.createScene(sessionId = sessionId, name = "Scene B").sceneId

        EventStore.appendEvent(
            ts = "2026-03-05T00:00:01Z",
            sessionId = sessionId,
            sceneId = sceneA,
            type = "DM_NARRATION",
            actorId = null,
            payloadJson = """{"text":"Branna mentions a debt to a captain."}""",
            visibility = "scene:$sceneA",
        )

        val generatedContent = "- Branna mentioned a debt to a captain.\n- I should remember this rumor."
        CarryMemorySnapshotOnMoveService.snapshotOnExitIfNeeded(
            characterId = characterId,
            sessionId = sessionId,
            fromSceneId = sceneA,
            toSceneId = sceneB,
            generate = { _: AgentCarryMemoryRequest ->
                AgentCarryMemoryResponse(
                    content = generatedContent,
                    fromEventId = null,
                    toEventId = null,
                )
            },
            onWarn = { _, _ -> },
        )

        CharacterStore.moveCharacter(characterId = characterId, toSceneId = sceneB)

        val carry = assertNotNull(
            CarryMemoryStore.getLatest(characterId = characterId, sessionId = sessionId),
        )
        assertEquals(sceneA, carry.originSceneId)
        assertEquals(generatedContent, carry.content)

        val context = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneB,
            characterId = characterId,
            maxEvents = 120,
            viewer = Viewer.Character(characterId),
        )
        assertEquals(generatedContent, context.carryMemory)
    }

    @Test
    fun snapshotFailureIsFailOpenAndMoveStillSucceeds() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneA = seeded.sceneId
        val characterId = seeded.pcIds.first()
        val sceneB = SceneStore.createScene(sessionId = sessionId, name = "Scene B").sceneId

        EventStore.appendEvent(
            ts = "2026-03-05T00:00:02Z",
            sessionId = sessionId,
            sceneId = sceneA,
            type = "DM_NARRATION",
            actorId = null,
            payloadJson = """{"text":"A relevant detail appears."}""",
            visibility = "scene:$sceneA",
        )

        CarryMemorySnapshotOnMoveService.snapshotOnExitIfNeeded(
            characterId = characterId,
            sessionId = sessionId,
            fromSceneId = sceneA,
            toSceneId = sceneB,
            generate = { _: AgentCarryMemoryRequest ->
                throw RuntimeException("llm unavailable")
            },
            onWarn = { _, _ -> },
        )

        val moved = CharacterStore.moveCharacter(characterId = characterId, toSceneId = sceneB)
        assertEquals(sceneB, moved.toSceneId)
        assertNull(CarryMemoryStore.getLatest(characterId = characterId, sessionId = sessionId))
    }
}
