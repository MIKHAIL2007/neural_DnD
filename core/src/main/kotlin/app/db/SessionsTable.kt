package app.db

import org.jetbrains.exposed.v1.core.Table

object SessionsTable : Table("sessions") {
    val sessionId = text("session_id")
    val title = text("title")
    val createdAt = text("created_at")

    override val primaryKey = PrimaryKey(sessionId)
}
