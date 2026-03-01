package app.store

import app.Db
import app.model.Viewer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SummaryGenerationServiceTest {
    @Test
    fun buildRequestUsesViewerScopedVisibleEventsAndPreviousSummary() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId
        val pcId = seeded.pcIds.first()

        EventStore.appendEvent(
            ts = "2026-03-01T00:00:01Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_NARRATION",
            actorId = null,
            payloadJson = """{"text":"A barkeep wipes the counter."}""",
            visibility = "scene:$sceneId",
        )
        EventStore.appendEvent(
            ts = "2026-03-01T00:00:02Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = """{"text":"The DM notes a hidden latch behind the bar."}""",
            visibility = "dm_only",
        )
        EventStore.appendEvent(
            ts = "2026-03-01T00:00:03Z",
            sessionId = sessionId,
            sceneId = sceneId,
            type = "SYSTEM",
            actorId = null,
            payloadJson = """{"text":"PC1 notices a loose floorboard."}""",
            visibility = "character:$pcId",
        )

        SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = "dm",
            content = "DM summary so far",
            fromEventId = 1L,
            toEventId = 2L,
        )

        val dmRequest = SummaryGenerationService.buildRequest(
            sceneId = sceneId,
            viewer = Viewer.DM,
        )
        val pcRequest = SummaryGenerationService.buildRequest(
            sceneId = sceneId,
            viewer = Viewer.Character(pcId),
        )
        val dmVisibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.DM,
            sceneId = sceneId,
            limit = SummaryGenerationService.DEFAULT_MAX_EVENTS,
        )
        val pcVisibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(pcId),
            sceneId = sceneId,
            limit = SummaryGenerationService.DEFAULT_MAX_EVENTS,
        )

        assertEquals("dm", dmRequest.viewer)
        assertEquals("DM summary so far", dmRequest.previousSummary)
        assertEquals("You are in a quiet tavern. What do you do?", dmRequest.sceneBrief)
        assertTrue(dmRequest.visibleEventsTail.any { it.contains("hidden latch") })
        assertTrue(dmRequest.visibleEventsTail.any { it.contains("loose floorboard") })
        assertEquals(dmVisibleEvents.first().eventId, dmRequest.fromEventId)
        assertEquals(dmVisibleEvents.last().eventId, dmRequest.toEventId)

        assertEquals("character:$pcId", pcRequest.viewer)
        assertNull(pcRequest.previousSummary)
        assertEquals("You are in a quiet tavern. What do you do?", pcRequest.sceneBrief)
        assertFalse(pcRequest.visibleEventsTail.any { it.contains("hidden latch") })
        assertTrue(pcRequest.visibleEventsTail.any { it.contains("loose floorboard") })
        assertEquals(pcVisibleEvents.first().eventId, pcRequest.fromEventId)
        assertEquals(pcVisibleEvents.last().eventId, pcRequest.toEventId)
    }

    @Test
    fun extractTextMaybeFallsBackToNullForNonTextPayloads() {
        assertEquals("frame text", SummaryGenerationService.extractTextMaybe("""{"text":"frame text"}"""))
        assertNull(SummaryGenerationService.extractTextMaybe("""{"note":"no text here"}"""))
        assertNull(SummaryGenerationService.extractTextMaybe("""not-json"""))
    }
}
