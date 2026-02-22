package app.store

import app.db.ScenesTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

object SceneStore {
    fun getSessionId(sceneId: String): String? = transaction {
        ScenesTable
            .selectAll()
            .andWhere { ScenesTable.sceneId eq sceneId }
            .limit(1)
            .map { row -> row[ScenesTable.sessionId] }
            .firstOrNull()
    }
}
