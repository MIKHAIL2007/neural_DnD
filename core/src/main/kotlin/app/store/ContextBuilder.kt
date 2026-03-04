package app.store

import app.model.ContextEvent
import app.model.ContextFact
import app.model.ContextPacket
import app.model.Viewer

object ContextBuilder {
    fun build(
        sessionId: String,
        sceneId: String,
        characterId: String,
        maxEvents: Int = 60,
        character: Character? = null,
        viewer: Viewer = Viewer.Character(characterId),
    ): ContextPacket {
        val validatedCharacter = character ?: CharacterStore.requireCharacterInScene(characterId, sceneId)

        val visibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = viewer,
            sceneId = sceneId,
            sinceEventId = null,
            limit = maxEvents,
        )

        val viewerKey = when (viewer) {
            Viewer.DM -> "dm"
            is Viewer.Character -> "character:${viewer.characterId}"
        }

        val summary = SummariesStore.getLatest(
            sceneId = sceneId,
            viewerKey = viewerKey,
            kind = SummariesStore.DEFAULT_KIND,
        )
        val carryMemory = CarryMemoryStore.getLatest(
            characterId = characterId,
            sessionId = sessionId,
        )
        val facts = FactsStore.list(
            sessionId = sessionId,
            viewerKey = viewerKey,
            kind = FactsStore.DEFAULT_KIND,
            limit = 200,
        ).sortedBy { it.factKey }

        val contextEvents = visibleEvents.map { event ->
            ContextEvent(
                eventId = event.eventId,
                ts = event.ts,
                type = event.type,
                actorId = event.actorId,
                payloadJson = event.payloadJson,
                visibility = event.visibility,
            )
        }
        val contextFacts = facts.map { fact ->
            ContextFact(
                factKey = fact.factKey,
                factText = fact.factText,
                sourceEventId = fact.sourceEventId,
                confidence = fact.confidence,
                updatedAt = fact.updatedAt,
            )
        }

        val lastFramePayload = visibleEvents.lastOrNull { it.type == "DM_FRAME" }?.payloadJson
        val sceneBrief = if (lastFramePayload != null) {
            SummaryGenerationService.extractTextMaybe(lastFramePayload) ?: lastFramePayload
        } else {
            "Current scene: (no explicit frame yet)"
        }

        val outputContract = """
            DM is the only source of world truth.
            Do not invent world facts or declare success/failure.
            Output must be STRICT JSON AgentResponse with required fields:
            observable_text, private_thoughts, ooc_to_dm, plan_intent, bid_to_speak, mode, reason, state_observable(optional).
        """.trimIndent()

        return ContextPacket(
            sessionId = sessionId,
            sceneId = sceneId,
            characterId = characterId,
            sceneBrief = sceneBrief,
            visibleEventsTail = contextEvents,
            characterBibleImmutable = validatedCharacter.bibleImmutable,
            characterBibleMutable = validatedCharacter.bibleMutable,
            midSummary = summary?.content,
            carryMemory = carryMemory?.content,
            facts = contextFacts,
            outputContract = outputContract,
        )
    }
}
