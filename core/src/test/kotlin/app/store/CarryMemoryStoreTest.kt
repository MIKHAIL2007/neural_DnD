package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class CarryMemoryStoreTest {
    @Test
    fun upsertCreatesAndUpdatesLatestCarryMemory() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val characterId = seeded.pcIds.first()
        val originSceneId = seeded.sceneId

        val created = CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = characterId,
            originSceneId = originSceneId,
            content = "Initial carry memory",
            fromEventId = 1L,
            toEventId = 2L,
        )

        Thread.sleep(5)

        val updated = CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = characterId,
            originSceneId = originSceneId,
            content = "Updated carry memory",
            fromEventId = 2L,
            toEventId = 3L,
        )

        val loaded = assertNotNull(CarryMemoryStore.getLatest(characterId = characterId, sessionId = sessionId))

        assertEquals("Updated carry memory", loaded.content)
        assertEquals(2L, loaded.fromEventId)
        assertEquals(3L, loaded.toEventId)
        assertNotEquals(created.updatedAt, updated.updatedAt)
        assertEquals(updated.updatedAt, loaded.updatedAt)
    }

    @Test
    fun differentCharactersDoNotOverwriteEachOther() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pc1 = seeded.pcIds[0]
        val pc2 = seeded.pcIds[1]

        CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = pc1,
            originSceneId = sceneId,
            content = "PC1 carry memory",
            fromEventId = 1L,
            toEventId = 2L,
        )
        CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = pc2,
            originSceneId = sceneId,
            content = "PC2 carry memory",
            fromEventId = 3L,
            toEventId = 4L,
        )

        assertEquals("PC1 carry memory", CarryMemoryStore.getLatest(pc1, sessionId)?.content)
        assertEquals("PC2 carry memory", CarryMemoryStore.getLatest(pc2, sessionId)?.content)
    }

    @Test
    fun sameCharacterIdIsIsolatedBySessionAndUpsertsWithinSession() {
        Db.init()

        val seededA = SeedService.seedMvp0()
        val seededB = SeedService.seedMvp0()
        val characterId = seededA.pcIds.first()
        val sceneA = seededA.sceneId
        val sceneB = seededB.sceneId

        CarryMemoryStore.upsert(
            sessionId = seededA.sessionId,
            characterId = characterId,
            originSceneId = sceneA,
            content = "Session A carry memory",
            fromEventId = 1L,
            toEventId = 2L,
        )
        CarryMemoryStore.upsert(
            sessionId = seededB.sessionId,
            characterId = characterId,
            originSceneId = sceneB,
            content = "Session B carry memory",
            fromEventId = 3L,
            toEventId = 4L,
        )
        CarryMemoryStore.upsert(
            sessionId = seededA.sessionId,
            characterId = characterId,
            originSceneId = sceneA,
            content = "Session A updated carry memory",
            fromEventId = 5L,
            toEventId = 6L,
        )

        assertEquals(
            "Session A updated carry memory",
            CarryMemoryStore.getLatest(characterId, seededA.sessionId)?.content,
        )
        assertEquals(
            "Session B carry memory",
            CarryMemoryStore.getLatest(characterId, seededB.sessionId)?.content,
        )
    }
}
