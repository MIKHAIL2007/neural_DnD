package app.db

import org.jetbrains.exposed.v1.core.Table

object SummariesTable : Table("summaries") {
    val summaryId = long("summary_id").autoIncrement()
    val sceneId = text("scene_id")
    val viewerKey = text("viewer_key")
    val kind = text("kind")
    val content = text("content")
    val fromEventId = long("from_event_id").nullable()
    val toEventId = long("to_event_id").nullable()
    val updatedAt = text("updated_at")

    override val primaryKey = PrimaryKey(summaryId)
}
