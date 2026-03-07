package app.tick

import app.agents.AgentClient
import app.director.Candidate
import app.director.Decision
import app.director.Director
import app.model.AgentResponse
import app.model.ContextPacket
import app.model.Viewer
import app.store.CharacterStore
import app.store.ContextBuilder
import app.store.InboxStore
import app.store.RuntimeFactsForRespondService
import org.slf4j.LoggerFactory

data class TickInternalResult(
    val candidates: List<Candidate>,
    val decision: Decision,
    val createdInboxIds: List<Long>,
)

object SceneTickService {
    private val logger = LoggerFactory.getLogger(SceneTickService::class.java)

    suspend fun tick(
        sceneId: String,
        sessionId: String,
        maxEvents: Int = 60,
        buildContext: (sessionId: String, sceneId: String, characterId: String, maxEvents: Int) -> ContextPacket =
            { requestedSessionId, requestedSceneId, requestedCharacterId, requestedMaxEvents ->
                ContextBuilder.build(
                    sessionId = requestedSessionId,
                    sceneId = requestedSceneId,
                    characterId = requestedCharacterId,
                    maxEvents = requestedMaxEvents,
                )
            },
        prepareRuntimeContext: suspend (baseContext: ContextPacket, characterId: String) -> ContextPacket =
            { baseContext, pcId ->
                RuntimeFactsForRespondService.withRetrievedFacts(
                    baseContext = baseContext,
                    viewer = Viewer.Character(pcId),
                    retrieveFacts = AgentClient::retrieveFacts,
                    onWarn = { message, error ->
                        if (error != null) {
                            logger.warn(message, error)
                        } else {
                            logger.warn(message)
                        }
                    },
                )
            },
        respond: suspend (ContextPacket) -> AgentResponse = AgentClient::respond,
    ): TickInternalResult {
        val pcIds = CharacterStore.listPcIds(sceneId)
        val responsesByPc = linkedMapOf<String, AgentResponse>()
        val candidates = mutableListOf<Candidate>()

        for (pcId in pcIds) {
            val baseContext = buildContext(sessionId, sceneId, pcId, maxEvents)
            val runtimeContext = prepareRuntimeContext(baseContext, pcId)
            val response = respond(runtimeContext)
            responsesByPc[pcId] = response
            candidates += Candidate(
                characterId = pcId,
                bidToSpeak = response.bid_to_speak,
                mode = response.mode,
                reason = response.reason,
            )
        }

        val decision = Director.decide(candidates)
        val createdInboxIds = mutableListOf<Long>()

        decision.selected.forEachIndexed { index, candidate ->
            val agentResponse = requireNotNull(responsesByPc[candidate.characterId]) {
                "Missing agent response for characterId=${candidate.characterId}"
            }
            val inboxId = InboxStore.addPending(
                sceneId = sceneId,
                characterId = candidate.characterId,
                agentResponse = agentResponse,
                directorRank = index + 1,
            )
            createdInboxIds += inboxId
        }

        return TickInternalResult(
            candidates = candidates,
            decision = decision,
            createdInboxIds = createdInboxIds,
        )
    }
}
