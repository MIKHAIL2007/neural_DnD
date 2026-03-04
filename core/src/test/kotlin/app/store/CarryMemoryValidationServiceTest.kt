package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CarryMemoryValidationServiceTest {
    @Test
    fun requireOriginSceneInSessionRejectsSceneFromAnotherSession() {
        Db.init()

        val seededA = SeedService.seedMvp0()
        val seededB = SeedService.seedMvp0()

        assertFailsWith<OriginSceneSessionMismatchException> {
            CarryMemoryValidationService.requireOriginSceneInSession(
                originSceneId = seededB.sceneId,
                sessionId = seededA.sessionId,
            )
        }
    }

    @Test
    fun requireCharacterInSessionRejectsCharacterFromAnotherSession() {
        Db.init()

        val seededA = SeedService.seedMvp0()
        val seededB = SeedService.seedMvp0()
        val characterId = seededA.pcIds.first()

        assertFailsWith<CharacterSessionMismatchException> {
            CarryMemoryValidationService.requireCharacterInSession(
                characterId = characterId,
                sessionId = seededB.sessionId,
            )
        }
    }

    @Test
    fun validationHappyPathAcceptsMatchingSessionAndOriginScene() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val characterId = seeded.pcIds.first()

        val characterContext = CarryMemoryValidationService.requireCharacterInSession(
            characterId = characterId,
            sessionId = seeded.sessionId,
        )
        CarryMemoryValidationService.requireOriginSceneInSession(
            originSceneId = seeded.sceneId,
            sessionId = seeded.sessionId,
        )

        assertEquals(characterId, characterContext.character.characterId)
        assertEquals(seeded.sessionId, characterContext.sessionId)
    }
}
