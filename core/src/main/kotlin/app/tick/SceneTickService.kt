package app.tick

import app.agents.AgentClient
import app.director.Candidate
import app.director.Decision
import app.director.Director
import app.model.AgentResponse
import app.store.CharacterStore
import app.store.ContextBuilder
import app.store.InboxStore

data class TickInternalResult(
    val candidates: List<Candidate>,
    val decision: Decision,
    val createdInboxIds: List<Long>,
)

object SceneTickService {
    suspend fun tick(
        sceneId: String,
        sessionId: String,
        maxEvents: Int = 60,
    ): TickInternalResult {
        val pcIds = CharacterStore.listPcIds(sceneId)
        val responsesByPc = linkedMapOf<String, AgentResponse>()
        val candidates = mutableListOf<Candidate>()

        for (pcId in pcIds) {
            val context = ContextBuilder.build(
                sessionId = sessionId,
                sceneId = sceneId,
                characterId = pcId,
                maxEvents = maxEvents,
            )
            val response = AgentClient.respond(context)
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
