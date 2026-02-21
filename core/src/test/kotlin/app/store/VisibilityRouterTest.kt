package app.store

import app.Db
import app.model.Viewer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisibilityRouterTest {
    @Test
    fun listVisibleEventsEnforcesVisibilityRouting() {
        Db.init()

        val suffix = UUID.randomUUID().toString()
        val sessionId = "test-session-$suffix"
        val sceneId = "test-scene-$suffix"
        val pc1Id = "pc1-$suffix"
        val pc2Id = "pc2-$suffix"

        val sceneEventId = EventStore.appendEvent(
            ts = "2026-02-21T13:00:00Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_NARRATION",
            actorId = null,
            payloadJson = "{\"msg\":\"scene\"}",
            visibility = "scene:$sceneId",
        )

        val pc1SecretId = EventStore.appendEvent(
            ts = "2026-02-21T13:00:01Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"pc1-secret\"}",
            visibility = "character:$pc1Id",
        )

        val dmOnlyId = EventStore.appendEvent(
            ts = "2026-02-21T13:00:02Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"dm-only\"}",
            visibility = "dm_only",
        )

        val partyId = EventStore.appendEvent(
            ts = "2026-02-21T13:00:03Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"party\"}",
            visibility = "party",
        )

        val pc2Events = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(pc2Id),
            sceneId = sceneId,
        )

        assertTrue(pc2Events.any { it.eventId == sceneEventId })
        assertTrue(pc2Events.any { it.eventId == partyId })
        assertFalse(pc2Events.any { it.eventId == pc1SecretId })
        assertFalse(pc2Events.any { it.eventId == dmOnlyId })

        val pc1Events = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(pc1Id),
            sceneId = sceneId,
        )

        assertTrue(pc1Events.any { it.eventId == pc1SecretId })
        assertFalse(pc1Events.any { it.eventId == dmOnlyId })

        val dmEvents = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.DM,
            sceneId = sceneId,
        )

        assertTrue(dmEvents.any { it.eventId == dmOnlyId })
        assertTrue(dmEvents.any { it.eventId == pc1SecretId })
    }
}
