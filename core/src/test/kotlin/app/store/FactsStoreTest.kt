package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class FactsStoreTest {
    @Test
    fun upsertUpdatesExistingFactForSameScopedKey() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId

        val created = FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:innkeeper",
            factText = "Innkeeper is named Brann",
            sourceEventId = 1L,
            confidence = 0.8,
        )

        Thread.sleep(5)

        val updated = FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:innkeeper",
            factText = "Innkeeper is named Branna",
            sourceEventId = 2L,
            confidence = 0.95,
        )

        val listed = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "dm",
        )

        assertEquals(1, listed.size)
        assertEquals("npc:innkeeper", listed.first().factKey)
        assertEquals("Innkeeper is named Branna", listed.first().factText)
        assertEquals(2L, listed.first().sourceEventId)
        assertEquals(0.95, listed.first().confidence)
        assertNotEquals(created.updatedAt, updated.updatedAt)
        assertEquals(updated.updatedAt, listed.first().updatedAt)
    }

    @Test
    fun viewerScopedFactsDoNotOverwriteEachOther() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:innkeeper",
            factText = "Innkeeper is named Brann",
            sourceEventId = 1L,
            confidence = 0.9,
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "The barkeep might be called Bran",
            sourceEventId = 1L,
            confidence = 0.4,
        )

        val dmFacts = FactsStore.list(sessionId = sessionId, viewerKey = "dm")
        val pcFacts = FactsStore.list(sessionId = sessionId, viewerKey = "character:$pcId")

        assertEquals(1, dmFacts.size)
        assertEquals(1, pcFacts.size)
        assertEquals("Innkeeper is named Brann", dmFacts.first().factText)
        assertEquals("The barkeep might be called Bran", pcFacts.first().factText)
        assertEquals(FactsStore.DEFAULT_KIND, dmFacts.first().kind)
        assertEquals(FactsStore.DEFAULT_KIND, pcFacts.first().kind)
    }

    @Test
    fun upsertNormalizesAndPersistsTags() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:innkeeper",
            factText = "Innkeeper is named Brann",
            sourceEventId = 1L,
            confidence = 0.8,
            tags = listOf(" NPC ", "rumor", "npc", "", "Quest "),
        )

        val listed = FactsStore.list(sessionId = sessionId, viewerKey = "dm")

        assertEquals(listOf("npc", "quest", "rumor"), listed.first().tags)
    }

    @Test
    fun factsSurviveSceneSwitchWithinSameSession() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneA = seeded.sceneId
        val pcId = seeded.pcIds.first()

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneA,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "The barkeep might be called Bran",
            sourceEventId = 1L,
            confidence = 0.4,
        )

        val sceneB = SceneStore.createScene(sessionId, "Scene B")
        CharacterStore.moveCharacter(pcId, sceneB.sceneId)

        val listed = FactsStore.list(
            sessionId = sessionId,
            viewerKey = "character:$pcId",
        )

        assertEquals(1, listed.size)
        assertEquals("npc:innkeeper", listed.first().factKey)
        assertEquals("The barkeep might be called Bran", listed.first().factText)
        assertEquals(sceneA, listed.first().sceneId)
        assertEquals(sessionId, listed.first().sessionId)
    }
}
