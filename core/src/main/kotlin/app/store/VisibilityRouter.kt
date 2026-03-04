package app.store

import app.db.EventsTable
import app.model.Event
import app.model.Viewer
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

object VisibilityRouter {
    fun isEventVisible(
        viewer: Viewer,
        sceneId: String,
        event: Event,
    ): Boolean {
        if (event.sceneId != sceneId) {
            return false
        }

        if (viewer !is Viewer.Character) {
            return true
        }

        val viewerSceneId = CharacterStore.getCharacter(viewer.characterId)?.sceneId
        return when (event.visibility) {
            "scene:$sceneId" -> true
            "character:${viewer.characterId}" -> true
            "party" -> viewerSceneId != null && viewerSceneId == sceneId
            else -> false
        }
    }

    fun listVisibleEvents(
        viewer: Viewer,
        sceneId: String,
        sinceEventId: Long? = null,
        limit: Int = 200,
    ): List<Event> {
        val events = transaction {
            val query = EventsTable
                .selectAll()
                .andWhere { EventsTable.sceneId eq sceneId }

            if (sinceEventId != null) {
                query.andWhere { EventsTable.eventId greater sinceEventId }
            }

            if (viewer is Viewer.Character) {
                val allowedVisibility = listOf(
                    "scene:$sceneId",
                    "character:${viewer.characterId}",
                    "party",
                )
                query.andWhere { EventsTable.visibility inList allowedVisibility }
            }

            query
                .orderBy(EventsTable.eventId to SortOrder.ASC)
                .limit(limit)
                .map { row ->
                    Event(
                        eventId = row[EventsTable.eventId],
                        ts = row[EventsTable.ts],
                        sessionId = row[EventsTable.sessionId],
                        sceneId = row[EventsTable.sceneId],
                        type = row[EventsTable.type],
                        actorId = row[EventsTable.actorId],
                        payloadJson = row[EventsTable.payloadJson],
                        visibility = row[EventsTable.visibility],
                    )
                }
        }

        return events.filter { event -> isEventVisible(viewer, sceneId, event) }
    }
}
