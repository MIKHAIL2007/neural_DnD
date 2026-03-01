package app.store

import app.db.SummariesTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

data class SummaryRecord(
    val sceneId: String,
    val viewerKey: String,
    val kind: String,
    val content: String,
    val fromEventId: Long?,
    val toEventId: Long?,
    val updatedAt: String,
)

object SummariesStore {
    const val DEFAULT_KIND = "mid_scene_v1"

    fun getLatest(
        sceneId: String,
        viewerKey: String,
        kind: String = DEFAULT_KIND,
    ): SummaryRecord? = transaction {
        SummariesTable
            .selectAll()
            .andWhere { SummariesTable.sceneId eq sceneId }
            .andWhere { SummariesTable.viewerKey eq viewerKey }
            .andWhere { SummariesTable.kind eq kind }
            .limit(1)
            .map(::toSummaryRecord)
            .firstOrNull()
    }

    fun upsert(
        sceneId: String,
        viewerKey: String,
        kind: String = DEFAULT_KIND,
        content: String,
        fromEventId: Long?,
        toEventId: Long?,
    ): SummaryRecord = transaction {
        val updatedAt = Instant.now().toString()
        val predicate =
            (SummariesTable.sceneId eq sceneId) and
                (SummariesTable.viewerKey eq viewerKey) and
                (SummariesTable.kind eq kind)

        val exists = SummariesTable
            .selectAll()
            .andWhere { SummariesTable.sceneId eq sceneId }
            .andWhere { SummariesTable.viewerKey eq viewerKey }
            .andWhere { SummariesTable.kind eq kind }
            .limit(1)
            .empty()
            .not()

        if (exists) {
            SummariesTable.update({ predicate }) {
                it[SummariesTable.content] = content
                it[SummariesTable.fromEventId] = fromEventId
                it[SummariesTable.toEventId] = toEventId
                it[SummariesTable.updatedAt] = updatedAt
            }
        } else {
            SummariesTable.insert {
                it[SummariesTable.sceneId] = sceneId
                it[SummariesTable.viewerKey] = viewerKey
                it[SummariesTable.kind] = kind
                it[SummariesTable.content] = content
                it[SummariesTable.fromEventId] = fromEventId
                it[SummariesTable.toEventId] = toEventId
                it[SummariesTable.updatedAt] = updatedAt
            }
        }

        SummariesTable
            .selectAll()
            .andWhere { SummariesTable.sceneId eq sceneId }
            .andWhere { SummariesTable.viewerKey eq viewerKey }
            .andWhere { SummariesTable.kind eq kind }
            .limit(1)
            .map(::toSummaryRecord)
            .first()
    }

    private fun toSummaryRecord(row: ResultRow): SummaryRecord {
        return SummaryRecord(
            sceneId = row[SummariesTable.sceneId],
            viewerKey = row[SummariesTable.viewerKey],
            kind = row[SummariesTable.kind],
            content = row[SummariesTable.content],
            fromEventId = row[SummariesTable.fromEventId],
            toEventId = row[SummariesTable.toEventId],
            updatedAt = row[SummariesTable.updatedAt],
        )
    }
}
