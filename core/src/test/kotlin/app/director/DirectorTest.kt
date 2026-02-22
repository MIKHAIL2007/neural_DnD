package app.director

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DirectorTest {
    @Test
    fun pauseWhenAllBidsBelowThreshold() {
        val decision = Director.decide(
            candidates = listOf(
                Candidate(characterId = "pc1", bidToSpeak = 0.10, mode = "say", reason = "low"),
                Candidate(characterId = "pc2", bidToSpeak = 0.20, mode = "say", reason = "low"),
            ),
            silenceThreshold = 0.25,
        )

        assertTrue(decision.selected.isEmpty())
    }

    @Test
    fun primarySelectedWhenAboveThreshold() {
        val decision = Director.decide(
            candidates = listOf(
                Candidate(characterId = "pc1", bidToSpeak = 0.30, mode = "say", reason = "speak"),
                Candidate(characterId = "pc2", bidToSpeak = 0.10, mode = "say", reason = "wait"),
            ),
            silenceThreshold = 0.25,
        )

        assertEquals(1, decision.selected.size)
        assertEquals("pc1", decision.selected[0].characterId)
    }

    @Test
    fun interruptSelectedWhenDeltaSatisfied() {
        val decision = Director.decide(
            candidates = listOf(
                Candidate(characterId = "pc1", bidToSpeak = 0.50, mode = "say", reason = "main line"),
                Candidate(characterId = "pc2", bidToSpeak = 0.70, mode = "interrupt", reason = "urgent"),
            ),
            silenceThreshold = 0.25,
            interruptDelta = 0.15,
        )

        assertEquals(2, decision.selected.size)
        assertEquals("pc1", decision.selected[0].characterId)
        assertEquals("pc2", decision.selected[1].characterId)
    }

    @Test
    fun noInterruptIfDeltaNotSatisfied() {
        val decision = Director.decide(
            candidates = listOf(
                Candidate(characterId = "pc1", bidToSpeak = 0.50, mode = "say", reason = "main line"),
                Candidate(characterId = "pc2", bidToSpeak = 0.60, mode = "interrupt", reason = "not enough delta"),
            ),
            silenceThreshold = 0.25,
            interruptDelta = 0.15,
        )

        assertEquals(1, decision.selected.size)
        assertEquals("pc1", decision.selected[0].characterId)
    }

    @Test
    fun deterministicTieBreakForPrimary() {
        val decision = Director.decide(
            candidates = listOf(
                Candidate(characterId = "pcB", bidToSpeak = 0.50, mode = "say", reason = "tie"),
                Candidate(characterId = "pcA", bidToSpeak = 0.50, mode = "say", reason = "tie"),
            ),
            silenceThreshold = 0.25,
        )

        assertEquals(1, decision.selected.size)
        assertEquals("pcA", decision.selected[0].characterId)
    }

    @Test
    fun staySilentExcluded() {
        val decision = Director.decide(
            candidates = listOf(
                Candidate(characterId = "pc1", bidToSpeak = 0.90, mode = "stay_silent", reason = "silent"),
                Candidate(characterId = "pc2", bidToSpeak = 0.30, mode = "say", reason = "speak"),
            ),
            silenceThreshold = 0.25,
        )

        assertEquals(1, decision.selected.size)
        assertEquals("pc2", decision.selected[0].characterId)
    }
}
