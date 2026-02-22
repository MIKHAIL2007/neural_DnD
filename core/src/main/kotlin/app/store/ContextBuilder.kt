package app.store

import app.model.ContextEvent
import app.model.ContextPacket
import app.model.Viewer

object ContextBuilder {
    fun build(
        sessionId: String,
        sceneId: String,
        characterId: String,
        maxEvents: Int = 60,
    ): ContextPacket {
        val character = CharacterStore.getCharacter(characterId)
            ?: throw IllegalArgumentException("Character not found: $characterId")

        if (character.sceneId != sceneId) {
            throw IllegalArgumentException("Character $characterId does not belong to scene $sceneId")
        }

        val visibleEvents = VisibilityRouter.listVisibleEvents(
            viewer = Viewer.Character(characterId),
            sceneId = sceneId,
            sinceEventId = null,
            limit = maxEvents,
        )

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

        val lastFrame = contextEvents.lastOrNull { it.type == "DM_FRAME" }
        val sceneBrief = if (lastFrame != null) {
            "Current scene frame: ${lastFrame.payloadJson}"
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
            characterBibleImmutable = character.bibleImmutable,
            characterBibleMutable = character.bibleMutable,
            outputContract = outputContract,
        )
    }
}
