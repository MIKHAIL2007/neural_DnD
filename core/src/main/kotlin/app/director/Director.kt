package app.director

object Director {
    fun decide(
        candidates: List<Candidate>,
        silenceThreshold: Double = 0.25,
        interruptDelta: Double = 0.15,
    ): Decision {
        val active = candidates.filter { candidate ->
            candidate.mode != "stay_silent" && candidate.bidToSpeak > 0.0
        }
        if (active.isEmpty()) {
            return Decision(selected = emptyList())
        }

        val primaryPool = active.filter { it.mode != "interrupt" }
        val primary = selectHighest(primaryPool.ifEmpty { active })

        if (primary.bidToSpeak < silenceThreshold) {
            return Decision(selected = emptyList())
        }

        val secondary = active
            .asSequence()
            .filter { candidate ->
                candidate.characterId != primary.characterId &&
                    candidate.mode == "interrupt" &&
                    candidate.bidToSpeak >= primary.bidToSpeak + interruptDelta
            }
            .toList()
            .let(::selectHighestOrNull)

        return if (secondary != null) {
            Decision(selected = listOf(primary, secondary))
        } else {
            Decision(selected = listOf(primary))
        }
    }

    private fun selectHighest(candidates: List<Candidate>): Candidate {
        return requireNotNull(selectHighestOrNull(candidates))
    }

    private fun selectHighestOrNull(candidates: List<Candidate>): Candidate? {
        return candidates
            .sortedWith(
                compareByDescending<Candidate> { it.bidToSpeak }
                    .thenBy { it.characterId },
            )
            .firstOrNull()
    }
}
