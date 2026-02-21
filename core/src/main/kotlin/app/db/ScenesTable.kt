package app.db

import org.jetbrains.exposed.v1.core.Table

object ScenesTable : Table("scenes") {
    val sceneId = text("scene_id")
    val sessionId = text("session_id")
    val name = text("name")
    val createdAt = text("created_at")

    override val primaryKey = PrimaryKey(sceneId)
}
