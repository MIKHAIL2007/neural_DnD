package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EventStoreTest {
    @Test
    fun listEventsFiltersBySinceEventId() {
        Db.init()
        val store = EventStore()

        val suffix = System.currentTimeMillis().toString()
        val sessionId = "test-session-$suffix"
        val sceneId = "test-scene-$suffix"

        val firstId = store.appendEvent(
            ts = "2026-02-21T12:00:00Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"first\"}",
            visibility = "scene:$sceneId",
        )
        val secondId = store.appendEvent(
            ts = "2026-02-21T12:00:01Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"second\"}",
            visibility = "scene:$sceneId",
        )

        assertTrue(secondId > firstId)

        val allEvents = store.listEvents(sceneId = sceneId)
        assertEquals(listOf(firstId, secondId), allEvents.map { it.eventId })

        val eventsSinceFirst = store.listEvents(sceneId = sceneId, sinceEventId = firstId)
        assertEquals(listOf(secondId), eventsSinceFirst.map { it.eventId })
    }
}
