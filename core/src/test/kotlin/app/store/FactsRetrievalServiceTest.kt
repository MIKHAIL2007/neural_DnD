package app.store

import app.Db
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FactsRetrievalServiceTest {
    @Test
    fun retrieveRespectsViewerIsolation() {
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
            sourceEventId = 10L,
            confidence = 0.8,
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            factKey = "npc:innkeeper",
            factText = "The barkeep might be called Bran",
            sourceEventId = 10L,
            confidence = 0.4,
        )

        val dmResults = FactsRetrievalService.retrieve(
            sessionId = sessionId,
            viewerKey = "dm",
            q = "innkeeper",
        )
        val pcResults = FactsRetrievalService.retrieve(
            sessionId = sessionId,
            viewerKey = "character:$pcId",
            q = "innkeeper",
        )

        assertEquals(1, dmResults.size)
        assertEquals(1, pcResults.size)
        assertEquals("Innkeeper is named Brann", dmResults.first().fact.factText)
        assertEquals("The barkeep might be called Bran", pcResults.first().fact.factText)
    }

    @Test
    fun retrieveRanksFactKeyMatchesAboveFactTextOnlyMatches() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:innkeeper",
            factText = "Brann serves ale",
            sourceEventId = 10L,
            confidence = 0.5,
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:host",
            factText = "The innkeeper watches quietly",
            sourceEventId = 10L,
            confidence = 0.5,
        )

        val results = FactsRetrievalService.retrieve(
            sessionId = sessionId,
            viewerKey = "dm",
            q = "innkeeper",
        )

        assertEquals(listOf("npc:innkeeper", "npc:host"), results.map { it.fact.factKey })
    }

    @Test
    fun retrieveBoostsMoreRecentSourceEventId() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:one",
            factText = "Brann owes a favor",
            sourceEventId = 10L,
            confidence = 0.2,
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:two",
            factText = "Brann keeps the cellar locked",
            sourceEventId = 20L,
            confidence = 0.2,
        )

        val results = FactsRetrievalService.retrieve(
            sessionId = sessionId,
            viewerKey = "dm",
            q = "brann",
        )

        assertEquals(listOf("npc:two", "npc:one"), results.map { it.fact.factKey })
    }

    @Test
    fun retrieveFiltersByTagIntersection() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:innkeeper",
            factText = "Brann keeps a ledger",
            sourceEventId = 10L,
            confidence = 0.5,
            tags = listOf("npc"),
        )
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "location:tavern",
            factText = "Brann works in the tavern",
            sourceEventId = 11L,
            confidence = 0.5,
            tags = listOf("location"),
        )

        val results = FactsRetrievalService.retrieve(
            sessionId = sessionId,
            viewerKey = "dm",
            q = "brann",
            tags = setOf("npc"),
        )

        assertEquals(listOf("npc:innkeeper"), results.map { it.fact.factKey })
    }

    @Test
    fun retrieveFallsBackToUpdatedAtRecencyWhenSourceEventIdMissing() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId

        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:older",
            factText = "Brann wears a ring",
            sourceEventId = null,
            confidence = 0.1,
        )
        Thread.sleep(5)
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "npc:newer",
            factText = "Brann keeps careful notes",
            sourceEventId = null,
            confidence = 0.1,
        )

        val results = FactsRetrievalService.retrieve(
            sessionId = sessionId,
            viewerKey = "dm",
            q = "brann",
            now = Instant.now(),
        )

        assertEquals(listOf("npc:newer", "npc:older"), results.map { it.fact.factKey })
        assertTrue(results.first().score >= results.last().score)
    }

    @Test
    fun retrieveFindsFactsAcrossScenesWithinSameSession() {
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

        val results = FactsRetrievalService.retrieve(
            sessionId = sessionId,
            viewerKey = "character:$pcId",
            q = "innkeeper",
        )

        assertEquals(1, results.size)
        assertEquals("npc:innkeeper", results.first().fact.factKey)
        assertEquals(sceneA, results.first().fact.sceneId)
    }
}
