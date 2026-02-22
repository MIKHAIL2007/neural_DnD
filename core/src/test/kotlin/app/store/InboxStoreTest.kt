package app.store

import app.Db
import app.model.AgentResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InboxStoreTest {
    @Test
    fun addPendingListAndSetStatus() {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val pcId = seeded.pcIds.first()

        val agentResponse = AgentResponse(
            observable_text = "I quietly watch the room.",
            private_thoughts = "The barkeep seems nervous.",
            ooc_to_dm = "Can I roll Insight on the barkeep?",
            plan_intent = "{\"intent\":\"observe_barkeep\"}",
            bid_to_speak = 0.41,
            mode = "say",
            reason = "A cautious remark feels appropriate now.",
            state_observable = "leans_forward",
        )

        val inboxId = InboxStore.addPending(
            sceneId = sceneId,
            characterId = pcId,
            agentResponse = agentResponse,
        )

        val pendingItems = InboxStore.listByScene(sceneId = sceneId, status = "pending")
        val insertedPending = assertNotNull(pendingItems.firstOrNull { it.inboxId == inboxId })
        assertEquals("pending", insertedPending.status)
        assertEquals(pcId, insertedPending.characterId)
        assertEquals(agentResponse.observable_text, insertedPending.agentResponse.observable_text)

        val updatedRows = InboxStore.setStatus(inboxId = inboxId, status = "rejected")
        assertEquals(1, updatedRows)

        val pendingAfterUpdate = InboxStore.listByScene(sceneId = sceneId, status = "pending")
        assertFalse(pendingAfterUpdate.any { it.inboxId == inboxId })

        val allItems = InboxStore.listByScene(sceneId = sceneId, status = null)
        val rejectedItem = assertNotNull(allItems.firstOrNull { it.inboxId == inboxId })
        assertEquals("rejected", rejectedItem.status)
        assertTrue(rejectedItem.inboxId > 0)
    }
}
