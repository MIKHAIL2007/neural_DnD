package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContextBuilderTest {
    @Test
    fun buildDoesNotLeakHiddenEventsToOtherCharacters() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pc1 = seeded.pcIds[0]
        val pc2 = seeded.pcIds[1]

        EventStore.appendEvent(
            ts = "2026-02-22T10:00:00Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"text\":\"dm secret\"}",
            visibility = "dm_only",
        )

        EventStore.appendEvent(
            ts = "2026-02-22T10:00:01Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"text\":\"pc1 secret\"}",
            visibility = "character:$pc1",
        )

        val ctx = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pc2,
            maxEvents = 200,
        )

        assertTrue(ctx.visibleEventsTail.any { it.visibility == "scene:$sceneId" })
        assertFalse(ctx.visibleEventsTail.any { it.visibility == "dm_only" })
        assertFalse(ctx.visibleEventsTail.any { it.visibility == "character:$pc1" })
    }
}
