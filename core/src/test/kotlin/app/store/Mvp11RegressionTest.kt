package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Mvp11RegressionTest {
    @Test
    fun membershipMismatchThrowsForCharacterInDifferentScene() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val pcId = seeded.pcIds.first()

        assertFailsWith<CharacterSceneMismatchException> {
            CharacterStore.requireCharacterInScene(
                characterId = pcId,
                sceneId = "NOT_A_REAL_SCENE",
            )
        }
    }

    @Test
    fun moveWithinSameSessionUpdatesSceneParticipants() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneAId = seeded.sceneId
        val pc1Id = seeded.pcIds.first()
        val sceneBId = SceneStore.createScene(sessionId = sessionId, name = "Scene B").sceneId

        assertTrue(CharacterStore.listByScene(sceneAId).any { it.characterId == pc1Id })
        assertFalse(CharacterStore.listByScene(sceneBId).any { it.characterId == pc1Id })

        val moved = CharacterStore.moveCharacter(characterId = pc1Id, toSceneId = sceneBId)

        assertEquals(pc1Id, moved.characterId)
        assertEquals(sceneAId, moved.fromSceneId)
        assertEquals(sceneBId, moved.toSceneId)
        assertFalse(CharacterStore.listByScene(sceneAId).any { it.characterId == pc1Id })
        assertTrue(CharacterStore.listByScene(sceneBId).any { it.characterId == pc1Id })
    }

    @Test
    fun moveAcrossSessionsThrows() {
        Db.init()

        val seeded1 = SeedService.seedMvp0()
        val seeded2 = SeedService.seedMvp0()
        val pc1Id = seeded1.pcIds.first()
        val targetSceneOtherSession = seeded2.sceneId

        assertFailsWith<CannotMoveAcrossSessionsException> {
            CharacterStore.moveCharacter(
                characterId = pc1Id,
                toSceneId = targetSceneOtherSession,
            )
        }

        assertTrue(CharacterStore.listByScene(seeded1.sceneId).any { it.characterId == pc1Id })
        assertFalse(CharacterStore.listByScene(targetSceneOtherSession).any { it.characterId == pc1Id })
    }
}
