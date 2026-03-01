package app.store

import app.Db
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class SummariesStoreTest {
    @Test
    fun upsertIsViewerScopedAndUpdatesExistingSummary() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        val dmSummary = SummariesStore.upsert(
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

        val loadedDm = assertNotNull(SummariesStore.getLatest(sceneId = sceneId, viewerKey = "dm"))
        val loadedPc = assertNotNull(
            SummariesStore.getLatest(sceneId = sceneId, viewerKey = "character:$pcId"),
        )

        assertEquals("DM summary", loadedDm.content)
        assertEquals("PC summary", loadedPc.content)
        assertEquals(SummariesStore.DEFAULT_KIND, loadedDm.kind)
        assertEquals(SummariesStore.DEFAULT_KIND, loadedPc.kind)

        Thread.sleep(5)

        val updatedDm = SummariesStore.upsert(
            sceneId = sceneId,
            viewerKey = "dm",
            content = "DM summary updated",
            fromEventId = 2L,
            toEventId = 3L,
        )

        val loadedDmAfterUpdate = assertNotNull(SummariesStore.getLatest(sceneId = sceneId, viewerKey = "dm"))
        assertEquals("DM summary updated", loadedDmAfterUpdate.content)
        assertEquals(2L, loadedDmAfterUpdate.fromEventId)
        assertEquals(3L, loadedDmAfterUpdate.toEventId)
        assertNotEquals(dmSummary.updatedAt, updatedDm.updatedAt)
        assertEquals(updatedDm.updatedAt, loadedDmAfterUpdate.updatedAt)
    }
}
