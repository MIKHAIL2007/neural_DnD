package app.store

import app.db.ScenesTable
import app.db.SessionsTable
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Instant
import java.util.UUID

data class SceneListRecord(
    val sceneId: String,
    val name: String,
    val createdAt: String,
)

class SessionNotFoundException(sessionId: String) :
    RuntimeException("Session not found: $sessionId")

object SceneStore {
    fun sessionExists(sessionId: String): Boolean = transaction {
        SessionsTable
            .selectAll()
            .andWhere { SessionsTable.sessionId eq sessionId }
            .limit(1)
            .empty()
            .not()
    }

    fun sceneExists(sceneId: String): Boolean = transaction {
        ScenesTable
            .selectAll()
            .andWhere { ScenesTable.sceneId eq sceneId }
            .limit(1)
            .empty()
            .not()
    }

    fun listScenes(sessionId: String): List<SceneListRecord> = transaction {
        ScenesTable
            .selectAll()
            .andWhere { ScenesTable.sessionId eq sessionId }
            .orderBy(ScenesTable.createdAt to SortOrder.ASC)
            .map { row ->
                SceneListRecord(
                    sceneId = row[ScenesTable.sceneId],
                    name = row[ScenesTable.name],
                    createdAt = row[ScenesTable.createdAt],
                )
            }
    }

    fun createScene(sessionId: String, name: String): SceneListRecord = transaction {
        val exists = SessionsTable
            .selectAll()
            .andWhere { SessionsTable.sessionId eq sessionId }
            .limit(1)
            .empty()
            .not()

        if (!exists) throw SessionNotFoundException(sessionId)
        val sceneId = UUID.randomUUID().toString()
        val createdAt = Instant.now().toString()

        ScenesTable.insert {
            it[ScenesTable.sceneId] = sceneId
            it[ScenesTable.sessionId] = sessionId
            it[ScenesTable.name] = name
            it[ScenesTable.createdAt] = createdAt
        }

        SceneListRecord(
            sceneId = sceneId,
            name = name,
            createdAt = createdAt,
        )
    }

    fun getSessionId(sceneId: String): String? = transaction {
        ScenesTable
            .selectAll()
            .andWhere { ScenesTable.sceneId eq sceneId }
            .limit(1)
            .map { row -> row[ScenesTable.sessionId] }
            .firstOrNull()
    }
}
