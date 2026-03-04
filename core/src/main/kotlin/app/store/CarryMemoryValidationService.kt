package app.store

data class CarryMemoryCharacterContext(
    val character: CharacterRecord,
    val sessionId: String,
)

class CharacterHasNoSceneException : RuntimeException("character has no scene")

class CharacterSessionMismatchException : RuntimeException("character does not belong to session")

class OriginSceneSessionMismatchException : RuntimeException("originSceneId does not belong to session")

object CarryMemoryValidationService {
    fun requireCharacterInSession(
        characterId: String,
        sessionId: String,
    ): CarryMemoryCharacterContext {
        val character = CharacterStore.getCharacter(characterId)
            ?: throw CharacterNotFoundException(characterId)

        val characterSceneId = character.sceneId
        if (characterSceneId.isBlank()) {
            throw CharacterHasNoSceneException()
        }

        val characterSessionId = SceneStore.getSessionId(characterSceneId)
            ?: throw CharacterHasNoSceneException()

        if (characterSessionId != sessionId) {
            throw CharacterSessionMismatchException()
        }

        return CarryMemoryCharacterContext(
            character = character,
            sessionId = characterSessionId,
        )
    }

    fun requireOriginSceneInSession(
        originSceneId: String,
        sessionId: String,
    ) {
        val originSessionId = SceneStore.getSessionId(originSceneId)
            ?: throw SceneNotFoundException(originSceneId)

        if (originSessionId != sessionId) {
            throw OriginSceneSessionMismatchException()
        }
    }
}
