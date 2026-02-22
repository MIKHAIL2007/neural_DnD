package app.db

import org.jetbrains.exposed.v1.core.Table

object InboxItemsTable : Table("inbox_items") {
    val inboxId = long("inbox_id").autoIncrement()
    val sceneId = text("scene_id")
    val characterId = text("character_id")
    val createdAt = text("created_at")
    val status = text("status")
    val agentResponseJson = text("agent_response_json")
    val directorRank = integer("director_rank").nullable()

    override val primaryKey = PrimaryKey(inboxId)
}
