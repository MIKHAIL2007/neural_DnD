package app.store

import app.db.InboxItemsTable
import app.model.AgentResponse
import app.model.InboxItem
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

object InboxStore {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    fun addPending(
        sceneId: String,
        characterId: String,
        agentResponse: AgentResponse,
        directorRank: Int? = null,
    ): Long = transaction {
        val createdAt = Instant.now().toString()
        val agentResponseJson = json.encodeToString(AgentResponse.serializer(), agentResponse)

        val inserted = InboxItemsTable.insert {
            it[InboxItemsTable.sceneId] = sceneId
            it[InboxItemsTable.characterId] = characterId
            it[InboxItemsTable.createdAt] = createdAt
            it[InboxItemsTable.status] = "pending"
            it[InboxItemsTable.agentResponseJson] = agentResponseJson
            it[InboxItemsTable.directorRank] = directorRank
        }

        inserted[InboxItemsTable.inboxId]
    }

    fun listByScene(
        sceneId: String,
        status: String? = "pending",
        limit: Int = 50,
    ): List<InboxItem> = transaction {
        val query = InboxItemsTable
            .selectAll()
            .andWhere { InboxItemsTable.sceneId eq sceneId }

        if (status != null) {
            query.andWhere { InboxItemsTable.status eq status }
        }

        query
            .orderBy(InboxItemsTable.inboxId to SortOrder.DESC)
            .limit(limit)
            .map(::toInboxItem)
    }

    fun getById(inboxId: Long): InboxItem? = transaction {
        InboxItemsTable
            .selectAll()
            .andWhere { InboxItemsTable.inboxId eq inboxId }
            .limit(1)
            .map(::toInboxItem)
            .firstOrNull()
    }

    fun setStatus(inboxId: Long, status: String): Int = transaction {
        InboxItemsTable.update({ InboxItemsTable.inboxId eq inboxId }) {
            it[InboxItemsTable.status] = status
        }
    }

    private fun toInboxItem(row: org.jetbrains.exposed.v1.core.ResultRow): InboxItem {
        return InboxItem(
            inboxId = row[InboxItemsTable.inboxId],
            sceneId = row[InboxItemsTable.sceneId],
            characterId = row[InboxItemsTable.characterId],
            createdAt = row[InboxItemsTable.createdAt],
            status = row[InboxItemsTable.status],
            agentResponse = json.decodeFromString(
                AgentResponse.serializer(),
                row[InboxItemsTable.agentResponseJson],
            ),
            directorRank = row[InboxItemsTable.directorRank],
        )
    }
}
