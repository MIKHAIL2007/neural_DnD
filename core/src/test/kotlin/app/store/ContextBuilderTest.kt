package app.store

import app.Db
import app.model.Viewer
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertEquals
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

    @Test
    fun buildIncludesViewerScopedMidSummaryWhenPresent() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = "dm",
            content = "DM summary",
            fromEventId = 1L,
            toEventId = 2L,
        )
        SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = "character:$pcId",
            content = "PC summary",
            fromEventId = 1L,
            toEventId = 2L,
        )

        val dmContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
            viewer = Viewer.DM,
        )
        val pcContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
            viewer = Viewer.Character(pcId),
        )

        assertEquals("DM summary", dmContext.midSummary)
        assertEquals("PC summary", pcContext.midSummary)
    }

    @Test
    fun buildLeavesMidSummaryNullWhenNoSummaryExists() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val context = ContextBuilder.build(
            sessionId = seeded.sessionId,
            sceneId = seeded.sceneId,
            characterId = seeded.pcIds.first(),
            maxEvents = 200,
        )

        assertNull(context.midSummary)
    }

    @Test
    fun buildIncludesViewerScopedFactsOnly() {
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
            factText = "Innkeeper is named Branna",
            sourceEventId = 1L,
            confidence = 0.95,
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
        FactsStore.upsert(
            sessionId = sessionId,
            sceneId = sceneId,
            viewerKey = "dm",
            factKey = "location:tavern",
            factText = "This is the Broken Mug tavern",
            sourceEventId = 2L,
            confidence = 0.8,
        )

        val dmContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
            viewer = Viewer.DM,
        )
        val pcContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
            viewer = Viewer.Character(pcId),
        )

        assertEquals(listOf("location:tavern", "npc:innkeeper"), dmContext.facts.map { it.factKey })
        assertEquals("Innkeeper is named Branna", dmContext.facts.first { it.factKey == "npc:innkeeper" }.factText)
        assertFalse(dmContext.facts.any { it.factText == "The barkeep might be called Bran" })

        assertEquals(listOf("npc:innkeeper"), pcContext.facts.map { it.factKey })
        assertEquals("The barkeep might be called Bran", pcContext.facts.first().factText)
        assertFalse(pcContext.facts.any { it.factText == "Innkeeper is named Branna" })
    }

    @Test
    fun buildIncludesCarryMemoryWhenPresent() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        CarryMemoryStore.upsert(
            sessionId = sessionId,
            characterId = pcId,
            originSceneId = sceneId,
            content = "Carry memory text",
            fromEventId = 1L,
            toEventId = 2L,
        )

        val context = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
            viewer = Viewer.Character(pcId),
        )

        assertEquals("Carry memory text", context.carryMemory)
    }

    @Test
    fun buildLeavesCarryMemoryNullWhenNoCarryMemoryExists() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val context = ContextBuilder.build(
            sessionId = seeded.sessionId,
            sceneId = seeded.sceneId,
            characterId = seeded.pcIds.first(),
            maxEvents = 200,
        )

        assertNull(context.carryMemory)
    }

    @Test
    fun buildUsesSessionScopedCarryMemoryKeying() {
        Db.init()

        val seededA = SeedService.seedMvp0()
        val seededB = SeedService.seedMvp0()
        val sceneIdA = seededA.sceneId
        val pcId = seededA.pcIds.first()

        CarryMemoryStore.upsert(
            sessionId = seededB.sessionId,
            characterId = pcId,
            originSceneId = seededB.sceneId,
            content = "Wrong session carry memory",
            fromEventId = 1L,
            toEventId = 2L,
        )

        val context = ContextBuilder.build(
            sessionId = seededA.sessionId,
            sceneId = sceneIdA,
            characterId = pcId,
            maxEvents = 200,
            viewer = Viewer.Character(pcId),
        )

        assertNull(context.carryMemory)
    }

    @Test
    fun buildUsesLatestVisibleDmFrameTextAsPlainSceneBrief() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        EventStore.appendEvent(
            ts = "2026-03-02T00:00:01Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_FRAME",
            actorId = null,
            payloadJson = """{"text":"FRAME_1"}""",
            visibility = "scene:$sceneId",
        )
        EventStore.appendEvent(
            ts = "2026-03-02T00:00:02Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_FRAME",
            actorId = null,
            payloadJson = """{"text":"FRAME_2"}""",
            visibility = "scene:$sceneId",
        )

        val context = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
        )

        assertEquals("FRAME_2", context.sceneBrief)
    }

    @Test
    fun buildFallsBackToRawDmFramePayloadWhenTextExtractionFails() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sessionId = seeded.sessionId
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        EventStore.appendEvent(
            ts = "2026-03-02T00:00:03Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_FRAME",
            actorId = null,
            payloadJson = """{"note":"NO_TEXT_FIELD"}""",
            visibility = "scene:$sceneId",
        )

        val jsonWithoutTextContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
        )

        assertEquals("""{"note":"NO_TEXT_FIELD"}""", jsonWithoutTextContext.sceneBrief)

        EventStore.appendEvent(
            ts = "2026-03-02T00:00:04Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_FRAME",
            actorId = null,
            payloadJson = "RAW_FRAME_TEXT",
            visibility = "scene:$sceneId",
        )

        val rawPayloadContext = ContextBuilder.build(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = pcId,
            maxEvents = 200,
        )

        assertEquals("RAW_FRAME_TEXT", rawPayloadContext.sceneBrief)
    }
}
