package app.store

import app.db.CarryMemoriesTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

data class CarryMemoryRecord(
    val sessionId: String,
    val characterId: String,
    val originSceneId: String,
    val content: String,
    val fromEventId: Long?,
    val toEventId: Long?,
    val updatedAt: String,
)

object CarryMemoryStore {
    fun getLatest(characterId: String, sessionId: String): CarryMemoryRecord? = transaction {
        CarryMemoriesTable
            .selectAll()
            .andWhere { CarryMemoriesTable.characterId eq characterId }
            .andWhere { CarryMemoriesTable.sessionId eq sessionId }
            .limit(1)
            .map(::toCarryMemoryRecord)
            .firstOrNull()
    }

    fun upsert(
        sessionId: String,
        characterId: String,
        originSceneId: String,
        content: String,
        fromEventId: Long?,
        toEventId: Long?,
    ): CarryMemoryRecord = transaction {
        val updatedAt = Instant.now().toString()
        val predicate =
            (CarryMemoriesTable.sessionId eq sessionId) and
                (CarryMemoriesTable.characterId eq characterId)

        val exists = CarryMemoriesTable
            .selectAll()
            .andWhere { CarryMemoriesTable.sessionId eq sessionId }
            .andWhere { CarryMemoriesTable.characterId eq characterId }
            .limit(1)
            .empty()
            .not()

        if (exists) {
            CarryMemoriesTable.update({ predicate }) {
                it[CarryMemoriesTable.originSceneId] = originSceneId
                it[CarryMemoriesTable.content] = content
                it[CarryMemoriesTable.fromEventId] = fromEventId
                it[CarryMemoriesTable.toEventId] = toEventId
                it[CarryMemoriesTable.updatedAt] = updatedAt
            }
        } else {
            CarryMemoriesTable.insert {
                it[CarryMemoriesTable.sessionId] = sessionId
                it[CarryMemoriesTable.characterId] = characterId
                it[CarryMemoriesTable.originSceneId] = originSceneId
                it[CarryMemoriesTable.content] = content
                it[CarryMemoriesTable.fromEventId] = fromEventId
                it[CarryMemoriesTable.toEventId] = toEventId
                it[CarryMemoriesTable.updatedAt] = updatedAt
            }
        }

        CarryMemoriesTable
            .selectAll()
            .andWhere { CarryMemoriesTable.sessionId eq sessionId }
            .andWhere { CarryMemoriesTable.characterId eq characterId }
            .limit(1)
            .map(::toCarryMemoryRecord)
            .first()
    }

    private fun toCarryMemoryRecord(row: ResultRow): CarryMemoryRecord {
        return CarryMemoryRecord(
            sessionId = row[CarryMemoriesTable.sessionId],
            characterId = row[CarryMemoriesTable.characterId],
            originSceneId = row[CarryMemoriesTable.originSceneId],
            content = row[CarryMemoriesTable.content],
            fromEventId = row[CarryMemoriesTable.fromEventId],
            toEventId = row[CarryMemoriesTable.toEventId],
            updatedAt = row[CarryMemoriesTable.updatedAt],
        )
    }
}
