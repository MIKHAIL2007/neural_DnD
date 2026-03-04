package app.db

import org.jetbrains.exposed.v1.core.Table

object CarryMemoriesTable : Table("carry_memories") {
    val carryMemoryId = long("carry_memory_id").autoIncrement()
    val sessionId = text("session_id")
    val characterId = text("character_id")
    val originSceneId = text("origin_scene_id")
    val content = text("content")
    val fromEventId = long("from_event_id").nullable()
    val toEventId = long("to_event_id").nullable()
    val updatedAt = text("updated_at")

    override val primaryKey = PrimaryKey(carryMemoryId)
}
