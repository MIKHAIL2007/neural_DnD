package app.store

import app.db.CharactersTable
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

data class CharacterRecord(
    val characterId: String,
    val sceneId: String,
    val bibleImmutable: String,
    val bibleMutable: String,
)

data class SceneParticipantRecord(
    val characterId: String,
    val role: String,
    val name: String,
)

data class CharacterMoveRecord(
    val characterId: String,
    val fromSceneId: String,
    val toSceneId: String,
)

typealias Character = CharacterRecord

class CharacterNotFoundException(characterId: String) :
    RuntimeException("Character not found: $characterId")

class SceneNotFoundException(sceneId: String) :
    RuntimeException("Scene not found: $sceneId")

class CharacterSceneMismatchException(
    characterId: String,
    requestedSceneId: String,
    actualSceneId: String,
) : RuntimeException(
    "Character $characterId belongs to scene $actualSceneId, not scene $requestedSceneId",
)

class CannotMoveAcrossSessionsException : RuntimeException("cannot move across sessions")

object CharacterStore {
    fun getCharacter(characterId: String): CharacterRecord? = transaction {
        CharactersTable
            .selectAll()
            .andWhere { CharactersTable.characterId eq characterId }
            .limit(1)
            .map { row ->
                CharacterRecord(
                    characterId = row[CharactersTable.characterId],
                    sceneId = row[CharactersTable.sceneId],
                    bibleImmutable = row[CharactersTable.bibleImmutable],
                    bibleMutable = row[CharactersTable.bibleMutable],
                )
            }
            .firstOrNull()
    }

    fun requireCharacterInScene(characterId: String, sceneId: String): Character {
        val character = getCharacter(characterId)
            ?: throw CharacterNotFoundException(characterId)

        if (character.sceneId != sceneId) {
            throw CharacterSceneMismatchException(
                characterId = characterId,
                requestedSceneId = sceneId,
                actualSceneId = character.sceneId,
            )
        }

        return character
    }

    fun listByScene(sceneId: String): List<SceneParticipantRecord> = transaction {
        CharactersTable
            .selectAll()
            .andWhere { CharactersTable.sceneId eq sceneId }
            .orderBy(CharactersTable.characterId to SortOrder.ASC)
            .map { row ->
                SceneParticipantRecord(
                    characterId = row[CharactersTable.characterId],
                    role = row[CharactersTable.role],
                    name = row[CharactersTable.name],
                )
            }
    }

    fun moveCharacter(characterId: String, toSceneId: String): CharacterMoveRecord {
        val character = getCharacter(characterId)
            ?: throw CharacterNotFoundException(characterId)

        val fromSceneId = character.sceneId
        val sourceSessionId = SceneStore.getSessionId(fromSceneId)
            ?: throw IllegalStateException("Source scene not found for character: $characterId")
        val targetSessionId = SceneStore.getSessionId(toSceneId)
            ?: throw SceneNotFoundException(toSceneId)

        if (sourceSessionId != targetSessionId) {
            throw CannotMoveAcrossSessionsException()
        }

        if (fromSceneId != toSceneId) {
            transaction {
                CharactersTable.update({ CharactersTable.characterId eq characterId }) {
                    it[sceneId] = toSceneId
                }
            }
        }

        return CharacterMoveRecord(
            characterId = characterId,
            fromSceneId = fromSceneId,
            toSceneId = toSceneId,
        )
    }

    fun listPcIds(sceneId: String): List<String> = transaction {
        CharactersTable
            .selectAll()
            .andWhere { CharactersTable.sceneId eq sceneId }
            .andWhere { CharactersTable.role eq "PC" }
            .orderBy(CharactersTable.characterId to SortOrder.ASC)
            .map { row -> row[CharactersTable.characterId] }
    }
}
