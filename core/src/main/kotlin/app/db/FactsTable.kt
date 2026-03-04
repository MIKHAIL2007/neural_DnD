package app.db

import org.jetbrains.exposed.v1.core.Table

object FactsTable : Table("facts") {
    val factId = long("fact_id").autoIncrement()
    val sessionId = text("session_id")
    val sceneId = text("scene_id")
    val viewerKey = text("viewer_key")
    val kind = text("kind")
    val factKey = text("fact_key")
    val factText = text("fact_text")
    val sourceEventId = long("source_event_id").nullable()
    val confidence = double("confidence").nullable()
    val tags = text("tags").nullable()
    val updatedAt = text("updated_at")

    override val primaryKey = PrimaryKey(factId)
}
