package app.store

import app.db.CharactersTable
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

data class CharacterRecord(
    val characterId: String,
    val sceneId: String,
    val bibleImmutable: String,
    val bibleMutable: String,
)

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

    fun listPcIds(sceneId: String): List<String> = transaction {
        CharactersTable
            .selectAll()
            .andWhere { CharactersTable.sceneId eq sceneId }
            .andWhere { CharactersTable.role eq "PC" }
            .orderBy(CharactersTable.characterId to SortOrder.ASC)
            .map { row -> row[CharactersTable.characterId] }
    }
}
