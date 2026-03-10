package app.store

import app.db.FactsTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

data class FactRecord(
    val sessionId: String,
    val sceneId: String,
    val viewerKey: String,
    val kind: String,
    val factKey: String,
    val factText: String,
    val sourceEventId: Long?,
    val confidence: Double?,
    val tags: List<String>,
    val updatedAt: String,
)

object FactsStore {
    const val DEFAULT_KIND = "fact_v1"

    fun upsert(
        sessionId: String,
        sceneId: String,
        viewerKey: String,
        kind: String = DEFAULT_KIND,
        factKey: String,
        factText: String,
        sourceEventId: Long?,
        confidence: Double?,
        tags: Iterable<String> = emptyList(),
    ): FactRecord = transaction {
        val updatedAt = Instant.now().toString()
        val normalizedTags = normalizeTags(tags)
        val predicate =
            (FactsTable.sessionId eq sessionId) and
                (FactsTable.viewerKey eq viewerKey) and
                (FactsTable.kind eq kind) and
                (FactsTable.factKey eq factKey)

        val exists = FactsTable
            .selectAll()
            .andWhere { FactsTable.sessionId eq sessionId }
            .andWhere { FactsTable.viewerKey eq viewerKey }
            .andWhere { FactsTable.kind eq kind }
            .andWhere { FactsTable.factKey eq factKey }
            .limit(1)
            .empty()
            .not()

        if (exists) {
            FactsTable.update({ predicate }) {
                it[FactsTable.sceneId] = sceneId
                it[FactsTable.factText] = factText
                it[FactsTable.sourceEventId] = sourceEventId
                it[FactsTable.confidence] = confidence
                it[FactsTable.tags] = serializeTags(normalizedTags)
                it[FactsTable.updatedAt] = updatedAt
            }
        } else {
            FactsTable.insert {
                it[FactsTable.sessionId] = sessionId
                it[FactsTable.sceneId] = sceneId
                it[FactsTable.viewerKey] = viewerKey
                it[FactsTable.kind] = kind
                it[FactsTable.factKey] = factKey
                it[FactsTable.factText] = factText
                it[FactsTable.sourceEventId] = sourceEventId
                it[FactsTable.confidence] = confidence
                it[FactsTable.tags] = serializeTags(normalizedTags)
                it[FactsTable.updatedAt] = updatedAt
            }
        }

        FactsTable
            .selectAll()
            .andWhere { FactsTable.sessionId eq sessionId }
            .andWhere { FactsTable.viewerKey eq viewerKey }
            .andWhere { FactsTable.kind eq kind }
            .andWhere { FactsTable.factKey eq factKey }
            .limit(1)
            .map(::toFactRecord)
            .first()
    }

    fun list(
        sessionId: String,
        viewerKey: String,
        kind: String = DEFAULT_KIND,
        limit: Int = 200,
    ): List<FactRecord> = transaction {
        FactsTable
            .selectAll()
            .andWhere { FactsTable.sessionId eq sessionId }
            .andWhere { FactsTable.viewerKey eq viewerKey }
            .andWhere { FactsTable.kind eq kind }
            .orderBy(FactsTable.updatedAt, SortOrder.DESC)
            .limit(limit)
            .map(::toFactRecord)
    }

    fun maxSourceEventIdForScene(
        sessionId: String,
        sceneId: String,
        viewerKey: String,
        kind: String = DEFAULT_KIND,
    ): Long? = transaction {
        FactsTable
            .selectAll()
            .andWhere { FactsTable.sessionId eq sessionId }
            .andWhere { FactsTable.sceneId eq sceneId }
            .andWhere { FactsTable.viewerKey eq viewerKey }
            .andWhere { FactsTable.kind eq kind }
            .mapNotNull { row -> row[FactsTable.sourceEventId] }
            .maxOrNull()
    }

    private fun toFactRecord(row: ResultRow): FactRecord {
        return FactRecord(
            sessionId = row[FactsTable.sessionId],
            sceneId = row[FactsTable.sceneId],
            viewerKey = row[FactsTable.viewerKey],
            kind = row[FactsTable.kind],
            factKey = row[FactsTable.factKey],
            factText = row[FactsTable.factText],
            sourceEventId = row[FactsTable.sourceEventId],
            confidence = row[FactsTable.confidence],
            tags = deserializeTags(row[FactsTable.tags]),
            updatedAt = row[FactsTable.updatedAt],
        )
    }

    private fun normalizeTags(tags: Iterable<String>): List<String> {
        return tags
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    private fun serializeTags(tags: List<String>): String? {
        return if (tags.isEmpty()) null else tags.joinToString(",")
    }

    private fun deserializeTags(raw: String?): List<String> {
        if (raw.isNullOrBlank()) {
            return emptyList()
        }
        return raw
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }
}
