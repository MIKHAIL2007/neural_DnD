package app.store

import app.model.AgentCarryMemoryRequest
import app.model.AgentCarryMemoryResponse
import app.model.Viewer

object CarryMemorySnapshotOnMoveService {
    suspend fun snapshotOnExitIfNeeded(
        characterId: String,
        sessionId: String,
        fromSceneId: String,
        toSceneId: String,
        generate: suspend (AgentCarryMemoryRequest) -> AgentCarryMemoryResponse,
        onWarn: (message: String, error: Throwable) -> Unit,
    ) {
        if (fromSceneId == toSceneId) {
            return
        }

        try {
            val prepared = CarryMemoryGenerationService.buildRequest(
                sceneId = fromSceneId,
                sessionId = sessionId,
                viewer = Viewer.Character(characterId),
                maxEvents = CarryMemoryGenerationService.DEFAULT_MAX_EVENTS,
                maxBullets = CarryMemoryGenerationService.DEFAULT_MAX_BULLETS,
            )
            if (prepared.agentRequest.visibleEventsTail.isEmpty()) {
                return
            }

            val response = generate(prepared.agentRequest)
            val content = CarryMemoryGenerationService.validate(prepared, response)
            CarryMemoryStore.upsert(
                sessionId = sessionId,
                characterId = characterId,
                originSceneId = fromSceneId,
                content = content,
                fromEventId = prepared.fromEventId,
                toEventId = prepared.toEventId,
            )
        } catch (e: Exception) {
            onWarn("carry memory snapshot on move skipped: ${e.message}", e)
        }
    }
}
