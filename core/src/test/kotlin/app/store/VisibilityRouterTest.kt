package app.store

import app.Db
import app.db.CharactersTable
import app.db.ScenesTable
import app.db.SessionsTable
import app.model.Viewer
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisibilityRouterTest {
    @Test
    fun listVisibleEventsEnforcesVisibilityRouting() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pc1Id = seeded.pcIds[0]
        val pc2Id = seeded.pcIds[1]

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

    @Test
    fun partyVisibilityIsSceneScopedForSplitParty() {
        Db.init()

        val suffix = UUID.randomUUID().toString()
        val sessionId = "test-session-$suffix"
        val sceneAId = "scene-a-$suffix"
        val sceneBId = "scene-b-$suffix"
        val a1Id = "pc-a1-$suffix"
        val b1Id = "pc-b1-$suffix"
        val now = "2026-02-23T10:00:00Z"

        transaction {
            SessionsTable.insert {
                it[SessionsTable.sessionId] = sessionId
                it[SessionsTable.title] = "Split Party Session"
                it[SessionsTable.createdAt] = now
            }

            ScenesTable.insert {
                it[ScenesTable.sceneId] = sceneAId
                it[ScenesTable.sessionId] = sessionId
                it[ScenesTable.name] = "Scene A"
                it[ScenesTable.createdAt] = now
            }

            ScenesTable.insert {
                it[ScenesTable.sceneId] = sceneBId
                it[ScenesTable.sessionId] = sessionId
                it[ScenesTable.name] = "Scene B"
                it[ScenesTable.createdAt] = now
            }

            CharactersTable.insert {
                it[CharactersTable.characterId] = a1Id
                it[CharactersTable.sceneId] = sceneAId
                it[CharactersTable.role] = "PC"
                it[CharactersTable.name] = "A1"
                it[CharactersTable.bibleImmutable] = "{\"archetype\":\"adventurer\"}"
                it[CharactersTable.bibleMutable] = "{\"notes\":\"\"}"
            }

            CharactersTable.insert {
                it[CharactersTable.characterId] = b1Id
                it[CharactersTable.sceneId] = sceneBId
                it[CharactersTable.role] = "PC"
                it[CharactersTable.name] = "B1"
                it[CharactersTable.bibleImmutable] = "{\"archetype\":\"adventurer\"}"
                it[CharactersTable.bibleMutable] = "{\"notes\":\"\"}"
            }
        }

        val partyEventId = EventStore.appendEvent(
            ts = "2026-02-23T10:00:01Z",
            sessionId = sessionId,
            sceneId = sceneAId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"scene-a-party\"}",
            visibility = "party",
        )
        val b1SecretId = EventStore.appendEvent(
            ts = "2026-02-23T10:00:02Z",
            sessionId = sessionId,
            sceneId = sceneAId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = "{\"msg\":\"b1-secret-in-scene-a\"}",
            visibility = "character:$b1Id",
        )

        val a1Events = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(a1Id),
            sceneId = sceneAId,
        )
        val b1Events = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(b1Id),
            sceneId = sceneAId,
        )

        assertTrue(a1Events.any { it.eventId == partyEventId })
        assertFalse(b1Events.any { it.eventId == partyEventId })
        assertTrue(b1Events.any { it.eventId == b1SecretId })
    }
}
