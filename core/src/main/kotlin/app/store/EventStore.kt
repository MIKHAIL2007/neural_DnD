package app.store

import app.db.EventsTable
import app.model.Event
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

object EventStore {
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
        val query = EventsTable
            .selectAll()
            .andWhere { EventsTable.sceneId eq sceneId }

        if (sinceEventId != null) {
            query.andWhere { EventsTable.eventId greater sinceEventId }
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

    fun getById(eventId: Long): Event? = transaction {
        EventsTable
            .selectAll()
            .andWhere { EventsTable.eventId eq eventId }
            .limit(1)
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
            .firstOrNull()
    }
}
