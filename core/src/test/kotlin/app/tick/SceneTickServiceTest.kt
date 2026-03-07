package app.tick

import app.Db
import app.model.AgentResponse
import app.model.ContextEvent
import app.model.ContextFact
import app.model.ContextPacket
import app.store.FactsStore
import app.model.Viewer
import app.store.RuntimeFactsForRespondService
import app.store.SeedService
import app.store.VisibilityRouter
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SceneTickServiceTest {
    @Test
    fun tickUsesPreparedRuntimeContextBeforeRespond() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId

        val expectedFactsByCharacter = mutableMapOf<String, List<String>>()
        val seenFactsByCharacter = mutableMapOf<String, List<String>>()

        val result = SceneTickService.tick(
            sceneId = sceneId,
            sessionId = sessionId,
            maxEvents = 60,
            buildContext = { requestedSessionId, requestedSceneId, characterId, _ ->
                ContextPacket(
                    sessionId = requestedSessionId,
                    sceneId = requestedSceneId,
                    characterId = characterId,
                    sceneBrief = "Current frame for $characterId",
                    visibleEventsTail = listOf(
                        ContextEvent(
                            eventId = 1L,
                            ts = "2026-03-07T00:00:00Z",
                            type = "DM_FRAME",
                            actorId = null,
                            payloadJson = """{"text":"A tense tavern scene."}""",
                            visibility = "scene:$requestedSceneId",
                        ),
                    ),
                    characterBibleImmutable = "{}",
                    characterBibleMutable = "{}",
                    facts = listOf(
                        ContextFact(
                            factKey = "full:$characterId:1",
                            factText = "Full fact one for $characterId",
                            sourceEventId = 1L,
                            confidence = null,
                            updatedAt = "2026-03-07T00:00:00Z",
                        ),
                        ContextFact(
                            factKey = "full:$characterId:2",
                            factText = "Full fact two for $characterId",
                            sourceEventId = 1L,
                            confidence = null,
                            updatedAt = "2026-03-07T00:00:00Z",
                        ),
                    ),
                    outputContract = "contract",
                )
            },
            prepareRuntimeContext = { baseContext, characterId ->
                val preparedFacts = listOf(
                    baseContext.facts.first().copy(factKey = "retrieved:$characterId"),
                )
                expectedFactsByCharacter[characterId] = preparedFacts.map { it.factKey }
                baseContext.copy(facts = preparedFacts)
            },
            respond = { runtimeContext ->
                seenFactsByCharacter[runtimeContext.characterId] = runtimeContext.facts.map { it.factKey }
                AgentResponse(
                    observable_text = "",
                    private_thoughts = "",
                    ooc_to_dm = "",
                    plan_intent = "",
                    bid_to_speak = if (runtimeContext.characterId == seeded.pcIds.first()) 0.8 else 0.4,
                    mode = "stay_silent",
                    reason = "test",
                    state_observable = "",
                )
            },
        )

        assertEquals(seeded.pcIds.size, result.candidates.size)
        assertEquals(expectedFactsByCharacter, seenFactsByCharacter)
        assertTrue(seenFactsByCharacter.values.all { it.size == 1 })
    }

    @Test
    fun tickFailOpenStillRespondsWithEmptyFactsWhenRetrievalFails() = runBlocking {
        Db.init()

        val seeded = SeedService.seedMvp0()
        val sceneId = seeded.sceneId
        val sessionId = seeded.sessionId

        val warnings = mutableListOf<String>()
        val seenFactsByCharacter = mutableMapOf<String, List<String>>()
        seeded.pcIds.forEach { pcId ->
            val citedEventId = VisibilityRouter.listVisibleEvents(
                viewer = Viewer.Character(pcId),
                sceneId = sceneId,
                limit = 10,
            ).first().eventId
            FactsStore.upsert(
                sessionId = sessionId,
                sceneId = sceneId,
                viewerKey = "character:$pcId",
                factKey = "npc:innkeeper:$pcId",
                factText = "Fact for $pcId",
                sourceEventId = citedEventId,
                confidence = 0.5,
            )
        }

        val result = SceneTickService.tick(
            sceneId = sceneId,
            sessionId = sessionId,
            maxEvents = 60,
            buildContext = { requestedSessionId, requestedSceneId, characterId, _ ->
                ContextPacket(
                    sessionId = requestedSessionId,
                    sceneId = requestedSceneId,
                    characterId = characterId,
                    sceneBrief = "Current frame for $characterId",
                    visibleEventsTail = listOf(
                        ContextEvent(
                            eventId = 1L,
                            ts = "2026-03-07T00:00:00Z",
                            type = "DM_FRAME",
                            actorId = null,
                            payloadJson = """{"text":"A tense tavern scene."}""",
                            visibility = "scene:$requestedSceneId",
                        ),
                    ),
                    characterBibleImmutable = "{}",
                    characterBibleMutable = "{}",
                    facts = listOf(
                        ContextFact(
                            factKey = "full:$characterId:1",
                            factText = "Full fact one for $characterId",
                            sourceEventId = 1L,
                            confidence = null,
                            updatedAt = "2026-03-07T00:00:00Z",
                        ),
                    ),
                    outputContract = "contract",
                )
            },
            prepareRuntimeContext = { baseContext, characterId ->
                RuntimeFactsForRespondService.withRetrievedFacts(
                    baseContext = baseContext,
                    viewer = Viewer.Character(characterId),
                    retrieveFacts = { throw RuntimeException("retrieval unavailable") },
                    onWarn = { message, _ -> warnings += message },
                )
            },
            respond = { runtimeContext ->
                seenFactsByCharacter[runtimeContext.characterId] = runtimeContext.facts.map { it.factKey }
                AgentResponse(
                    observable_text = "",
                    private_thoughts = "",
                    ooc_to_dm = "",
                    plan_intent = "",
                    bid_to_speak = if (runtimeContext.characterId == seeded.pcIds.first()) 0.8 else 0.4,
                    mode = "stay_silent",
                    reason = "test",
                    state_observable = "",
                )
            },
        )

        assertEquals(seeded.pcIds.size, result.candidates.size)
        assertTrue(warnings.any { it.contains("agent call failed") })
        assertTrue(seenFactsByCharacter.values.all { it.isEmpty() })
    }
}
