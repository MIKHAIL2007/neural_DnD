package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EventStoreTest {
    @Test
    fun listEventsFiltersBySinceEventId() {
        Db.init()
        val store = EventStore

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

    @Test
    fun listEventsFiltersBySceneIdAndRespectsLimit() {
        Db.init()
        val store = EventStore

        val suffix = System.currentTimeMillis().toString()
        val sessionId = "test-session-$suffix"
        val targetSceneId = "test-scene-target-$suffix"
        val otherSceneId = "test-scene-other-$suffix"

        store.appendEvent(
            ts = "2026-02-21T12:00:00Z",
            sessionId = sessionId,
            sceneId = otherSceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"other-1\"}",
            visibility = "scene:$otherSceneId",
        )
        val targetFirstId = store.appendEvent(
            ts = "2026-02-21T12:00:01Z",
            sessionId = sessionId,
            sceneId = targetSceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"target-1\"}",
            visibility = "scene:$targetSceneId",
        )
        val targetSecondId = store.appendEvent(
            ts = "2026-02-21T12:00:02Z",
            sessionId = sessionId,
            sceneId = targetSceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"target-2\"}",
            visibility = "scene:$targetSceneId",
        )

        val firstOnly = store.listEvents(sceneId = targetSceneId, limit = 1)
        assertEquals(listOf(targetFirstId), firstOnly.map { it.eventId })

        val allForTargetScene = store.listEvents(sceneId = targetSceneId)
        assertEquals(listOf(targetFirstId, targetSecondId), allForTargetScene.map { it.eventId })
    }
}
