package app.db

import org.jetbrains.exposed.v1.core.Table

object EventsTable : Table("events") {
    val eventId = long("event_id").autoIncrement()
    val ts = text("ts")
    val sessionId = text("session_id")
    val sceneId = text("scene_id")
    val type = text("type")
    val actorId = text("actor_id").nullable()
    val payloadJson = text("payload_json")
    val visibility = text("visibility")

    override val primaryKey = PrimaryKey(eventId)
}
