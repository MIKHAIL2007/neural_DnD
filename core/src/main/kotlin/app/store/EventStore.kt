package app.store

import app.db.EventsTable
import app.model.Event
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

class EventStore {
    fun appendEvent(
        ts: String,
        sessionId: String,
        sceneId: String,
        type: String,
        actorId: String?,
        payloadJson: String,
        visibility: String,
    ): Long = transaction {
        val inserted = EventsTable.insert {
            it[EventsTable.ts] = ts
            it[EventsTable.sessionId] = sessionId
            it[EventsTable.sceneId] = sceneId
            it[EventsTable.type] = type
            it[EventsTable.actorId] = actorId
            it[EventsTable.payloadJson] = payloadJson
            it[EventsTable.visibility] = visibility
        }

        inserted[EventsTable.eventId]
    }

    fun listEvents(
        sceneId: String,
        sinceEventId: Long? = null,
        limit: Int = 200,
    ): List<Event> = transaction {
        EventsTable
            .selectAll()
            .orderBy(EventsTable.eventId to SortOrder.ASC)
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
            .asSequence()
            .filter { it.sceneId == sceneId }
            .filter { sinceEventId == null || it.eventId > sinceEventId }
            .take(limit)
            .toList()
    }
}
