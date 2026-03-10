package app

import app.agents.AgentClient
import app.model.AgentInvokeRequest
import app.model.CarryMemoryGenerateRequest
import app.model.CarryMemoryResponse
import app.model.CarryMemoryWriteRequest
import app.model.CreateSceneRequest
import app.model.CreateSceneResponse
import app.model.EventsResponse
import app.model.FactGenerateRequest
import app.model.FactLlmRetrieveRequest
import app.model.FactLlmRetrieveResponse
import app.model.FactRetrieveResponse
import app.model.FactResponse
import app.model.FactWriteRequest
import app.model.MoveCharacterRequest
import app.model.MoveCharacterResponse
import app.model.PublishInboxResponse
import app.model.PostEventRequest
import app.model.SceneParticipantSummary
import app.model.SceneParticipantsResponse
import app.model.SessionSceneSummary
import app.model.SessionScenesResponse
import app.model.SummaryGenerateRequest
import app.model.SummaryResponse
import app.model.SummaryWriteRequest
import app.model.UpdateInboxStatusRequest
import app.model.UpdateInboxStatusResponse
import app.model.Viewer
import app.store.ContextBuilder
import app.store.CannotMoveAcrossSessionsException
import app.store.CarryMemoryStore
import app.store.CarryMemoryGenerationService
import app.store.CarryMemoryGenerationValidationError
import app.store.CarryMemorySnapshotOnMoveService
import app.store.CarryMemoryValidationService
import app.store.AutoFactsRefreshService
import app.store.CharacterNotFoundException
import app.store.CharacterHasNoSceneException
import app.store.CharacterSceneMismatchException
import app.store.CharacterSessionMismatchException
import app.store.CharacterStore
import app.store.EventStore
import app.store.FactsStore
import app.store.FactsRetrievalService
import app.store.FactsLlmRetrievalService
import app.store.FactsLlmRetrievalValidationError
import app.store.FactsGenerationService
import app.store.FactsGenerationValidationError
import app.store.InboxStore
import app.store.MidSummaryAutoRefreshService
import app.store.OriginSceneSessionMismatchException
import app.store.SceneStore
import app.store.SceneNotFoundException
import app.store.SeedService
import app.store.RuntimeFactsForRespondService
import app.store.SummaryGenerationService
import app.store.SummariesStore
import app.store.VisibilityRouter
import app.store.SessionNotFoundException
import app.tick.CandidateDto
import app.tick.DecisionDto
import app.tick.SceneTickService
import app.tick.TickResultDto
import io.ktor.server.application.*
import io.ktor.http.*
import io.ktor.server.engine.*
import io.ktor.server.http.content.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.Instant

@Serializable
data class HealthResponse(val ok: Boolean)

fun main() {
    embeddedServer(Netty, port = 8080) {
        Db.init()
        install(ContentNegotiation) {
            json(Json { prettyPrint = false })
        }
        routing {
            get("/health") {
                call.respond(HttpStatusCode.OK, HealthResponse(ok = true))
            }
            get("/sessions/{sessionId}/scenes") {
                val sessionId = call.parameters["sessionId"]
                    ?: return@get call.respondText("sessionId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sessionExists(sessionId)) {
                    return@get call.respondText("session not found", status = HttpStatusCode.NotFound)
                }

                val scenes = SceneStore.listScenes(sessionId)
                    .map { scene ->
                        SessionSceneSummary(
                            sceneId = scene.sceneId,
                            name = scene.name,
                            createdAt = scene.createdAt,
                        )
                    }

                call.respond(
                    SessionScenesResponse(
                        sessionId = sessionId,
                        scenes = scenes,
                    ),
                )
            }
            post("/sessions/{sessionId}/scenes") {
                val sessionId = call.parameters["sessionId"]
                    ?: return@post call.respondText("sessionId missing", status = HttpStatusCode.BadRequest)

                val req = call.receive<CreateSceneRequest>()
                val name = req.name.trim()
                if (name.isEmpty()) {
                    return@post call.respondText("name is required", status = HttpStatusCode.BadRequest)
                }

                val created = try {
                    SceneStore.createScene(sessionId = sessionId, name = name)
                } catch (e: SessionNotFoundException) {
                    return@post call.respondText("session not found", status = HttpStatusCode.NotFound)
                }

                call.respond(CreateSceneResponse(sessionId, created.sceneId, created.name, created.createdAt))
            }
            post("/characters/{characterId}/move") {
                val characterId = call.parameters["characterId"]
                    ?: return@post call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                val req = call.receive<MoveCharacterRequest>()
                val toSceneId = req.toSceneId.trim()
                if (toSceneId.isEmpty()) {
                    return@post call.respondText("toSceneId is required", status = HttpStatusCode.BadRequest)
                }

                val character = CharacterStore.getCharacter(characterId)
                    ?: return@post call.respondText("character not found", status = HttpStatusCode.NotFound)
                val fromSceneId = character.sceneId
                val sourceSessionId = SceneStore.getSessionId(fromSceneId)
                    ?: return@post call.respondText("source scene not found", status = HttpStatusCode.Conflict)
                val targetSessionId = SceneStore.getSessionId(toSceneId)
                    ?: return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)
                if (sourceSessionId != targetSessionId) {
                    return@post call.respondText("cannot move across sessions", status = HttpStatusCode.Conflict)
                }

                CarryMemorySnapshotOnMoveService.snapshotOnExitIfNeeded(
                    characterId = characterId,
                    sessionId = sourceSessionId,
                    fromSceneId = fromSceneId,
                    toSceneId = toSceneId,
                    generate = AgentClient::generateCarryMemory,
                    onWarn = { message, error ->
                        call.application.environment.log.warn(message, error)
                    },
                )

                val moved = try {
                    CharacterStore.moveCharacter(characterId = characterId, toSceneId = toSceneId)
                } catch (e: CharacterNotFoundException) {
                    return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                } catch (e: SceneNotFoundException) {
                    return@post call.respondText(e.message ?: "scene not found", status = HttpStatusCode.NotFound)
                } catch (e: CannotMoveAcrossSessionsException) {
                    return@post call.respondText(
                        e.message ?: "cannot move across sessions",
                        status = HttpStatusCode.Conflict,
                    )
                }

                call.respond(
                    MoveCharacterResponse(
                        characterId = moved.characterId,
                        fromSceneId = moved.fromSceneId,
                        toSceneId = moved.toSceneId,
                    ),
                )
            }
            get("/characters/{characterId}/carry_memory") {
                val characterId = call.parameters["characterId"]
                    ?: return@get call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                val sessionId = call.request.queryParameters["sessionId"]?.trim().orEmpty()
                if (sessionId.isEmpty()) {
                    return@get call.respondText("sessionId is required", status = HttpStatusCode.BadRequest)
                }

                try {
                    CarryMemoryValidationService.requireCharacterInSession(
                        characterId = characterId,
                        sessionId = sessionId,
                    )
                } catch (e: CharacterNotFoundException) {
                    return@get call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                } catch (_: CharacterHasNoSceneException) {
                    return@get call.respondText("character has no scene", status = HttpStatusCode.Conflict)
                } catch (_: CharacterSessionMismatchException) {
                    return@get call.respondText("character does not belong to session", status = HttpStatusCode.Conflict)
                }

                val carryMemory = CarryMemoryStore.getLatest(
                    characterId = characterId,
                    sessionId = sessionId,
                ) ?: return@get call.respondText("carry memory not found", status = HttpStatusCode.NotFound)

                call.respond(
                    CarryMemoryResponse(
                        sessionId = carryMemory.sessionId,
                        characterId = carryMemory.characterId,
                        originSceneId = carryMemory.originSceneId,
                        content = carryMemory.content,
                        fromEventId = carryMemory.fromEventId,
                        toEventId = carryMemory.toEventId,
                        updatedAt = carryMemory.updatedAt,
                    ),
                )
            }
            post("/characters/{characterId}/carry_memory") {
                val characterId = call.parameters["characterId"]
                    ?: return@post call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                val req = call.receive<CarryMemoryWriteRequest>()
                val sessionId = req.sessionId.trim()
                if (sessionId.isEmpty()) {
                    return@post call.respondText("sessionId is required", status = HttpStatusCode.BadRequest)
                }

                try {
                    CarryMemoryValidationService.requireCharacterInSession(
                        characterId = characterId,
                        sessionId = sessionId,
                    )
                } catch (e: CharacterNotFoundException) {
                    return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                } catch (_: CharacterHasNoSceneException) {
                    return@post call.respondText("character has no scene", status = HttpStatusCode.Conflict)
                } catch (_: CharacterSessionMismatchException) {
                    return@post call.respondText("character does not belong to session", status = HttpStatusCode.Conflict)
                }

                val originSceneId = req.originSceneId.trim()
                if (originSceneId.isEmpty()) {
                    return@post call.respondText("originSceneId is required", status = HttpStatusCode.BadRequest)
                }

                try {
                    CarryMemoryValidationService.requireOriginSceneInSession(
                        originSceneId = originSceneId,
                        sessionId = sessionId,
                    )
                } catch (e: SceneNotFoundException) {
                    return@post call.respondText("origin scene not found", status = HttpStatusCode.NotFound)
                } catch (_: OriginSceneSessionMismatchException) {
                    return@post call.respondText("originSceneId does not belong to session", status = HttpStatusCode.Conflict)
                }

                val content = req.content.trim()
                if (content.isEmpty()) {
                    return@post call.respondText("content is required", status = HttpStatusCode.BadRequest)
                }

                val carryMemory = CarryMemoryStore.upsert(
                    sessionId = sessionId,
                    characterId = characterId,
                    originSceneId = originSceneId,
                    content = content,
                    fromEventId = req.fromEventId,
                    toEventId = req.toEventId,
                )

                call.respond(
                    CarryMemoryResponse(
                        sessionId = carryMemory.sessionId,
                        characterId = carryMemory.characterId,
                        originSceneId = carryMemory.originSceneId,
                        content = carryMemory.content,
                        fromEventId = carryMemory.fromEventId,
                        toEventId = carryMemory.toEventId,
                        updatedAt = carryMemory.updatedAt,
                    ),
                )
            }
            post("/scenes/{sceneId}/characters/{characterId}/carry_memory/generate") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)
                val characterId = call.parameters["characterId"]
                    ?: return@post call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                try {
                    CharacterStore.requireCharacterInScene(
                        characterId = characterId,
                        sceneId = sceneId,
                    )
                } catch (e: CharacterNotFoundException) {
                    return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                } catch (e: CharacterSceneMismatchException) {
                    return@post call.respondText(
                        e.message ?: "character does not belong to scene",
                        status = HttpStatusCode.Conflict,
                    )
                }

                val sessionId = SceneStore.getSessionId(sceneId)
                    ?: return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)

                val req = call.receive<CarryMemoryGenerateRequest>()
                val maxEvents = req.maxEvents ?: CarryMemoryGenerationService.DEFAULT_MAX_EVENTS
                if (maxEvents <= 0 || maxEvents > 200) {
                    return@post call.respondText("maxEvents must be in 1..200", status = HttpStatusCode.BadRequest)
                }

                val maxBullets = req.maxBullets ?: CarryMemoryGenerationService.DEFAULT_MAX_BULLETS
                if (maxBullets < 4 || maxBullets > 12) {
                    return@post call.respondText("maxBullets must be in 4..12", status = HttpStatusCode.BadRequest)
                }

                val prepared = CarryMemoryGenerationService.buildRequest(
                    sceneId = sceneId,
                    sessionId = sessionId,
                    viewer = Viewer.Character(characterId),
                    maxEvents = maxEvents,
                    maxBullets = maxBullets,
                )
                if (prepared.agentRequest.visibleEventsTail.isEmpty()) {
                    return@post call.respond(HttpStatusCode.NoContent)
                }

                val generated = try {
                    AgentClient.generateCarryMemory(prepared.agentRequest)
                } catch (e: Exception) {
                    call.application.environment.log.warn("carry memory llm generation unavailable: agent call failed", e)
                    return@post call.respondText("carry memory llm generation unavailable", status = HttpStatusCode.BadGateway)
                }

                val content = try {
                    CarryMemoryGenerationService.validate(prepared, generated)
                } catch (e: CarryMemoryGenerationValidationError) {
                    call.application.environment.log.warn("carry memory llm generation unavailable: invalid llm response: ${e.message}")
                    return@post call.respondText("carry memory llm generation unavailable", status = HttpStatusCode.BadGateway)
                }

                val carryMemory = CarryMemoryStore.upsert(
                    sessionId = sessionId,
                    characterId = characterId,
                    originSceneId = sceneId,
                    content = content,
                    fromEventId = prepared.fromEventId,
                    toEventId = prepared.toEventId,
                )

                call.respond(
                    CarryMemoryResponse(
                        sessionId = carryMemory.sessionId,
                        characterId = carryMemory.characterId,
                        originSceneId = carryMemory.originSceneId,
                        content = carryMemory.content,
                        fromEventId = carryMemory.fromEventId,
                        toEventId = carryMemory.toEventId,
                        updatedAt = carryMemory.updatedAt,
                    ),
                )
            }
            get("/scenes/{sceneId}/participants") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@get call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@get call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val participants = CharacterStore.listByScene(sceneId)
                    .map { character ->
                        SceneParticipantSummary(
                            characterId = character.characterId,
                            role = character.role,
                            name = character.name,
                        )
                    }

                call.respond(
                    SceneParticipantsResponse(
                        sceneId = sceneId,
                        participants = participants,
                    ),
                )
            }
            get("/scenes/{sceneId}/events") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@get call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                val viewerParam = call.request.queryParameters["viewer"] ?: "dm"
                val sinceParam = call.request.queryParameters["sinceEventId"]
                val limitParam = call.request.queryParameters["limit"]

                val since = sinceParam?.toLongOrNull()
                val limit = limitParam?.toIntOrNull() ?: 200

                val viewer = when {
                    viewerParam == "dm" -> Viewer.DM
                    viewerParam.startsWith("character:") -> Viewer.Character(viewerParam.removePrefix("character:"))
                    else -> return@get call.respondText("invalid viewer", status = HttpStatusCode.BadRequest)
                }

                val events = VisibilityRouter.listVisibleEvents(
                    viewer = viewer,
                    sceneId = sceneId,
                    sinceEventId = since,
                    limit = limit
                )

                call.respond(EventsResponse(events))
            }
            get("/scenes/{sceneId}/summaries") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@get call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@get call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val viewer = call.request.queryParameters["viewer"]?.trim().orEmpty()
                if (viewer.isEmpty()) {
                    return@get call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val kindParam = call.request.queryParameters["kind"]?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) SummariesStore.DEFAULT_KIND else kindParam

                val summary = SummariesStore.getLatest(
                    sceneId = sceneId,
                    viewerKey = viewer,
                    kind = kind,
                ) ?: return@get call.respondText("summary not found", status = HttpStatusCode.NotFound)

                call.respond(
                    SummaryResponse(
                        sceneId = summary.sceneId,
                        viewer = summary.viewerKey,
                        kind = summary.kind,
                        content = summary.content,
                        fromEventId = summary.fromEventId,
                        toEventId = summary.toEventId,
                        updatedAt = summary.updatedAt,
                    ),
                )
            }
            get("/scenes/{sceneId}/facts") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@get call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@get call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val viewer = call.request.queryParameters["viewer"]?.trim().orEmpty()
                if (viewer.isEmpty()) {
                    return@get call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val kindParam = call.request.queryParameters["kind"]?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) FactsStore.DEFAULT_KIND else kindParam
                val sessionId = SceneStore.getSessionId(sceneId)
                    ?: return@get call.respondText("scene not found", status = HttpStatusCode.NotFound)

                val limitParam = call.request.queryParameters["limit"]
                val limit = if (limitParam == null) {
                    200
                } else {
                    limitParam.toIntOrNull()
                        ?: return@get call.respondText("invalid limit", status = HttpStatusCode.BadRequest)
                }
                if (limit <= 0) {
                    return@get call.respondText("limit must be positive", status = HttpStatusCode.BadRequest)
                }

                val facts = FactsStore.list(
                    sessionId = sessionId,
                    viewerKey = viewer,
                    kind = kind,
                    limit = limit,
                ).map { fact ->
                    FactResponse(
                        sceneId = fact.sceneId,
                        viewer = fact.viewerKey,
                        kind = fact.kind,
                        factKey = fact.factKey,
                        factText = fact.factText,
                        sourceEventId = fact.sourceEventId,
                        confidence = fact.confidence,
                        tags = fact.tags,
                        updatedAt = fact.updatedAt,
                    )
                }

                call.respond(facts)
            }
            get("/scenes/{sceneId}/facts/retrieve") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@get call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@get call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val viewer = call.request.queryParameters["viewer"]?.trim().orEmpty()
                if (viewer.isEmpty()) {
                    return@get call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val query = call.request.queryParameters["q"]?.trim().orEmpty()
                if (query.isEmpty()) {
                    return@get call.respondText("q is required", status = HttpStatusCode.BadRequest)
                }

                val kindParam = call.request.queryParameters["kind"]?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) FactsStore.DEFAULT_KIND else kindParam
                val sessionId = SceneStore.getSessionId(sceneId)
                    ?: return@get call.respondText("scene not found", status = HttpStatusCode.NotFound)

                val limitParam = call.request.queryParameters["limit"]
                val limit = if (limitParam == null) {
                    20
                } else {
                    limitParam.toIntOrNull()
                        ?: return@get call.respondText("invalid limit", status = HttpStatusCode.BadRequest)
                }
                if (limit <= 0) {
                    return@get call.respondText("limit must be positive", status = HttpStatusCode.BadRequest)
                }
                if (limit > 50) {
                    return@get call.respondText("limit must be at most 50", status = HttpStatusCode.BadRequest)
                }

                val tags = call.request.queryParameters["tags"]
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.toSet()
                    .orEmpty()

                val results = FactsRetrievalService.retrieve(
                    sessionId = sessionId,
                    viewerKey = viewer,
                    q = query,
                    kind = kind,
                    limit = limit,
                    tags = tags,
                ).map { result ->
                    FactRetrieveResponse(
                        factKey = result.fact.factKey,
                        factText = result.fact.factText,
                        sourceEventId = result.fact.sourceEventId,
                        confidence = result.fact.confidence,
                        updatedAt = result.fact.updatedAt,
                        score = result.score,
                        match = result.matchedTokens,
                    )
                }

                call.respond(results)
            }
            post("/scenes/{sceneId}/facts/retrieve_llm") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val req = call.receive<FactLlmRetrieveRequest>()
                val viewerParam = req.viewer.trim()
                if (viewerParam.isEmpty()) {
                    return@post call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val viewer = when {
                    viewerParam == "dm" -> Viewer.DM
                    viewerParam.startsWith("character:") -> {
                        val targetCharacterId = viewerParam.removePrefix("character:").trim()
                        if (targetCharacterId.isEmpty()) {
                            return@post call.respondText("invalid viewer", status = HttpStatusCode.BadRequest)
                        }
                        try {
                            CharacterStore.requireCharacterInScene(
                                characterId = targetCharacterId,
                                sceneId = sceneId,
                            )
                        } catch (e: CharacterNotFoundException) {
                            return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                        } catch (e: CharacterSceneMismatchException) {
                            return@post call.respondText(
                                e.message ?: "character does not belong to scene",
                                status = HttpStatusCode.Conflict,
                            )
                        }
                        Viewer.Character(targetCharacterId)
                    }

                    else -> return@post call.respondText("invalid viewer", status = HttpStatusCode.BadRequest)
                }

                val query = req.q.trim()
                if (query.isEmpty()) {
                    return@post call.respondText("q is required", status = HttpStatusCode.BadRequest)
                }

                val kindParam = req.kind?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) FactsStore.DEFAULT_KIND else kindParam
                val sessionId = SceneStore.getSessionId(sceneId)
                    ?: return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)

                val limit = req.limit ?: FactsLlmRetrievalService.DEFAULT_LIMIT
                if (limit <= 0 || limit > 50) {
                    return@post call.respondText("limit must be in 1..50", status = HttpStatusCode.BadRequest)
                }

                val maxCandidates = req.maxCandidates ?: FactsLlmRetrievalService.DEFAULT_MAX_CANDIDATES
                if (maxCandidates <= 0 || maxCandidates > 500) {
                    return@post call.respondText("maxCandidates must be in 1..500", status = HttpStatusCode.BadRequest)
                }

                val maxEvents = req.maxEvents ?: FactsLlmRetrievalService.DEFAULT_MAX_EVENTS
                if (maxEvents <= 0 || maxEvents > 200) {
                    return@post call.respondText("maxEvents must be in 1..200", status = HttpStatusCode.BadRequest)
                }

                val prepared = FactsLlmRetrievalService.buildRequest(
                    sessionId = sessionId,
                    sceneId = sceneId,
                    viewer = viewer,
                    q = query,
                    kind = kind,
                    limit = limit,
                    maxCandidates = maxCandidates,
                    maxEvents = maxEvents,
                )
                if (prepared.agentRequest.candidates.isEmpty()) {
                    return@post call.respond(emptyList<FactLlmRetrieveResponse>())
                }

                val llmResponse = try {
                    AgentClient.retrieveFacts(prepared.agentRequest)
                } catch (e: Exception) {
                    call.application.environment.log.warn("facts llm retrieval unavailable: agent call failed", e)
                    return@post call.respondText("facts llm retrieval unavailable", status = HttpStatusCode.BadGateway)
                }

                val response = try {
                    FactsLlmRetrievalService.validateAndProject(prepared, llmResponse)
                } catch (e: FactsLlmRetrievalValidationError) {
                    call.application.environment.log.warn("facts llm retrieval unavailable: invalid llm response: ${e.message}")
                    return@post call.respondText("facts llm retrieval unavailable", status = HttpStatusCode.BadGateway)
                }

                call.respond(response)
            }
            post("/scenes/{sceneId}/facts/generate") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val req = call.receive<FactGenerateRequest>()
                val viewerParam = req.viewer.trim()
                if (viewerParam.isEmpty()) {
                    return@post call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val viewer = when {
                    viewerParam == "dm" -> Viewer.DM
                    viewerParam.startsWith("character:") -> {
                        val targetCharacterId = viewerParam.removePrefix("character:").trim()
                        if (targetCharacterId.isEmpty()) {
                            return@post call.respondText("invalid viewer", status = HttpStatusCode.BadRequest)
                        }
                        try {
                            CharacterStore.requireCharacterInScene(
                                characterId = targetCharacterId,
                                sceneId = sceneId,
                            )
                        } catch (e: CharacterNotFoundException) {
                            return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                        } catch (e: CharacterSceneMismatchException) {
                            return@post call.respondText(
                                e.message ?: "character does not belong to scene",
                                status = HttpStatusCode.Conflict,
                            )
                        }
                        Viewer.Character(targetCharacterId)
                    }

                    else -> return@post call.respondText("invalid viewer", status = HttpStatusCode.BadRequest)
                }

                val kindParam = req.kind?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) FactsStore.DEFAULT_KIND else kindParam
                val sessionId = SceneStore.getSessionId(sceneId)
                    ?: return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)

                val maxEvents = req.maxEvents ?: FactsGenerationService.DEFAULT_MAX_EVENTS
                if (maxEvents <= 0 || maxEvents > 200) {
                    return@post call.respondText("maxEvents must be in 1..200", status = HttpStatusCode.BadRequest)
                }

                val maxFacts = req.maxFacts ?: FactsGenerationService.DEFAULT_MAX_FACTS
                if (maxFacts <= 0 || maxFacts > 50) {
                    return@post call.respondText("maxFacts must be in 1..50", status = HttpStatusCode.BadRequest)
                }

                val prepared = FactsGenerationService.buildRequest(
                    sessionId = sessionId,
                    sceneId = sceneId,
                    viewer = viewer,
                    kind = kind,
                    maxEvents = maxEvents,
                    maxFacts = maxFacts,
                )
                if (prepared.visibleEventIds.isEmpty()) {
                    return@post call.respond(emptyList<FactResponse>())
                }

                val generated = try {
                    AgentClient.generateFacts(prepared.agentRequest)
                } catch (e: Exception) {
                    call.application.environment.log.warn("facts llm generation unavailable: agent call failed", e)
                    return@post call.respondText("facts llm generation unavailable", status = HttpStatusCode.BadGateway)
                }

                val validated = try {
                    FactsGenerationService.validateGeneratedFacts(prepared, generated)
                } catch (e: FactsGenerationValidationError) {
                    call.application.environment.log.warn("facts llm generation unavailable: invalid llm response: ${e.message}")
                    return@post call.respondText("facts llm generation unavailable", status = HttpStatusCode.BadGateway)
                }

                val saved = validated.map { fact ->
                    FactsStore.upsert(
                        sessionId = sessionId,
                        sceneId = sceneId,
                        viewerKey = prepared.viewerKey,
                        kind = prepared.kind,
                        factKey = fact.factKey,
                        factText = fact.factText,
                        sourceEventId = fact.citedEventId,
                        confidence = fact.confidence,
                        tags = fact.tags,
                    )
                }.map { fact ->
                    FactResponse(
                        sceneId = fact.sceneId,
                        viewer = fact.viewerKey,
                        kind = fact.kind,
                        factKey = fact.factKey,
                        factText = fact.factText,
                        sourceEventId = fact.sourceEventId,
                        confidence = fact.confidence,
                        tags = fact.tags,
                        updatedAt = fact.updatedAt,
                    )
                }

                call.respond(saved)
            }
            post("/scenes/{sceneId}/summaries") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val req = call.receive<SummaryWriteRequest>()
                val viewer = req.viewer.trim()
                if (viewer.isEmpty()) {
                    return@post call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val content = req.content.trim()
                if (content.isEmpty()) {
                    return@post call.respondText("content is required", status = HttpStatusCode.BadRequest)
                }

                val kindParam = req.kind?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) SummariesStore.DEFAULT_KIND else kindParam

                val summary = SummariesStore.upsert(
                    sceneId = sceneId,
                    viewerKey = viewer,
                    kind = kind,
                    content = content,
                    fromEventId = req.fromEventId,
                    toEventId = req.toEventId,
                )

                call.respond(
                    SummaryResponse(
                        sceneId = summary.sceneId,
                        viewer = summary.viewerKey,
                        kind = summary.kind,
                        content = summary.content,
                        fromEventId = summary.fromEventId,
                        toEventId = summary.toEventId,
                        updatedAt = summary.updatedAt,
                    ),
                )
            }
            post("/scenes/{sceneId}/facts") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val req = call.receive<FactWriteRequest>()
                val viewer = req.viewer.trim()
                if (viewer.isEmpty()) {
                    return@post call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val factKey = req.factKey.trim()
                if (factKey.isEmpty()) {
                    return@post call.respondText("factKey is required", status = HttpStatusCode.BadRequest)
                }

                val factText = req.factText.trim()
                if (factText.isEmpty()) {
                    return@post call.respondText("factText is required", status = HttpStatusCode.BadRequest)
                }

                val kindParam = req.kind?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) FactsStore.DEFAULT_KIND else kindParam
                val sessionId = SceneStore.getSessionId(sceneId)
                    ?: return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)

                val fact = FactsStore.upsert(
                    sessionId = sessionId,
                    sceneId = sceneId,
                    viewerKey = viewer,
                    kind = kind,
                    factKey = factKey,
                    factText = factText,
                    sourceEventId = req.sourceEventId,
                    confidence = req.confidence,
                    tags = req.tags.orEmpty(),
                )

                call.respond(
                    FactResponse(
                        sceneId = fact.sceneId,
                        viewer = fact.viewerKey,
                        kind = fact.kind,
                        factKey = fact.factKey,
                        factText = fact.factText,
                        sourceEventId = fact.sourceEventId,
                        confidence = fact.confidence,
                        tags = fact.tags,
                        updatedAt = fact.updatedAt,
                    ),
                )
            }
            post("/scenes/{sceneId}/summaries/generate") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                if (!SceneStore.sceneExists(sceneId)) {
                    return@post call.respondText("scene not found", status = HttpStatusCode.NotFound)
                }

                val req = call.receive<SummaryGenerateRequest>()
                val viewerParam = req.viewer.trim()
                if (viewerParam.isEmpty()) {
                    return@post call.respondText("viewer is required", status = HttpStatusCode.BadRequest)
                }

                val viewer = when {
                    viewerParam == "dm" -> Viewer.DM
                    viewerParam.startsWith("character:") -> {
                        val targetCharacterId = viewerParam.removePrefix("character:").trim()
                        if (targetCharacterId.isEmpty()) {
                            return@post call.respondText("invalid viewer", status = HttpStatusCode.BadRequest)
                        }
                        try {
                            CharacterStore.requireCharacterInScene(
                                characterId = targetCharacterId,
                                sceneId = sceneId,
                            )
                        } catch (e: CharacterNotFoundException) {
                            return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                        } catch (e: CharacterSceneMismatchException) {
                            return@post call.respondText(
                                e.message ?: "character does not belong to scene",
                                status = HttpStatusCode.Conflict,
                            )
                        }
                        Viewer.Character(targetCharacterId)
                    }

                    else -> return@post call.respondText("invalid viewer", status = HttpStatusCode.BadRequest)
                }

                val kindParam = req.kind?.trim().orEmpty()
                val kind = if (kindParam.isEmpty()) SummariesStore.DEFAULT_KIND else kindParam
                val maxEvents = req.maxEvents ?: SummaryGenerationService.DEFAULT_MAX_EVENTS
                if (maxEvents <= 0) {
                    return@post call.respondText("maxEvents must be positive", status = HttpStatusCode.BadRequest)
                }

                val summaryRequest = try {
                    SummaryGenerationService.buildRequest(
                        sceneId = sceneId,
                        viewer = viewer,
                        kind = kind,
                        maxEvents = maxEvents,
                    )
                } catch (e: IllegalArgumentException) {
                    return@post call.respondText(e.message ?: "invalid request", status = HttpStatusCode.BadRequest)
                }

                val generated = try {
                    AgentClient.summarize(summaryRequest)
                } catch (_: Exception) {
                    return@post call.respondText("summary generation unavailable", status = HttpStatusCode.BadGateway)
                }

                val saved = SummariesStore.upsert(
                    sceneId = sceneId,
                    viewerKey = summaryRequest.viewer,
                    kind = kind,
                    content = generated.content,
                    fromEventId = generated.fromEventId,
                    toEventId = generated.toEventId,
                )

                call.respond(
                    SummaryResponse(
                        sceneId = saved.sceneId,
                        viewer = saved.viewerKey,
                        kind = saved.kind,
                        content = saved.content,
                        fromEventId = saved.fromEventId,
                        toEventId = saved.toEventId,
                        updatedAt = saved.updatedAt,
                    ),
                )
            }
            post("/seed/mvp0") {
                val seeded = SeedService.seedMvp0()
                call.respond(seeded)
            }
            post("/scenes/{sceneId}/events") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                val req = call.receive<PostEventRequest>()

                val ts = req.ts ?: Instant.now().toString()
                val visibility = req.visibility ?: "scene:$sceneId"

                val eventId = EventStore.appendEvent(
                    ts = ts,
                    sessionId = req.sessionId,
                    sceneId = sceneId,
                    type = req.type,
                    actorId = req.actorId,
                    payloadJson = req.payloadJson,
                    visibility = visibility
                )

                MidSummaryAutoRefreshService.refreshSceneViewersBestEffort(
                    sceneId = sceneId,
                    sessionId = req.sessionId,
                    onWarn = { message, error ->
                        if (error != null) {
                            call.application.environment.log.warn(message, error)
                        } else {
                            call.application.environment.log.warn(message)
                        }
                    },
                )

                val autoFactsSessionId = SceneStore.getSessionId(sceneId)
                if (autoFactsSessionId == null) {
                    call.application.environment.log.warn(
                        "auto facts refresh skipped: scene not found for sceneId=$sceneId",
                    )
                } else {
                    AutoFactsRefreshService.refreshSceneViewersBestEffort(
                        sceneId = sceneId,
                        sessionId = autoFactsSessionId,
                        onWarn = { message, error ->
                            if (error != null) {
                                call.application.environment.log.warn(message, error)
                            } else {
                                call.application.environment.log.warn(message)
                            }
                        },
                    )
                }

                call.respond(mapOf("eventId" to eventId))
            }
            post("/scenes/{sceneId}/characters/{characterId}/agent/respond") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)
                val characterId = call.parameters["characterId"]
                    ?: return@post call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                val character = try {
                    CharacterStore.requireCharacterInScene(characterId = characterId, sceneId = sceneId)
                } catch (e: CharacterNotFoundException) {
                    return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                } catch (e: CharacterSceneMismatchException) {
                    return@post call.respondText(
                        e.message ?: "character does not belong to scene",
                        status = HttpStatusCode.Conflict,
                    )
                }

                val req = call.receive<AgentInvokeRequest>()

                val context = try {
                    ContextBuilder.build(
                        sessionId = req.sessionId,
                        sceneId = sceneId,
                        characterId = characterId,
                        maxEvents = req.maxEvents,
                        character = character,
                    )
                } catch (e: IllegalArgumentException) {
                    return@post call.respondText(e.message ?: "invalid request", status = HttpStatusCode.BadRequest)
                }

                val runtimeContext = RuntimeFactsForRespondService.withRetrievedFacts(
                    baseContext = context,
                    viewer = Viewer.Character(characterId),
                    retrieveFacts = AgentClient::retrieveFacts,
                    onWarn = { message, error ->
                        if (error != null) {
                            call.application.environment.log.warn(message, error)
                        } else {
                            call.application.environment.log.warn(message)
                        }
                    },
                )

                val response = AgentClient.respond(runtimeContext)
                call.respond(response)
            }
            post("/scenes/{sceneId}/characters/{characterId}/context/build") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)
                val characterId = call.parameters["characterId"]
                    ?: return@post call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                val character = try {
                    CharacterStore.requireCharacterInScene(characterId = characterId, sceneId = sceneId)
                } catch (e: CharacterNotFoundException) {
                    return@post call.respondText(e.message ?: "character not found", status = HttpStatusCode.NotFound)
                } catch (e: CharacterSceneMismatchException) {
                    return@post call.respondText(
                        e.message ?: "character does not belong to scene",
                        status = HttpStatusCode.Conflict,
                    )
                }

                val req = call.receive<AgentInvokeRequest>()

                val context = try {
                    ContextBuilder.build(
                        sessionId = req.sessionId,
                        sceneId = sceneId,
                        characterId = characterId,
                        maxEvents = req.maxEvents,
                        character = character,
                    )
                } catch (e: IllegalArgumentException) {
                    return@post call.respondText(e.message ?: "invalid request", status = HttpStatusCode.BadRequest)
                }

                call.respond(context)
            }
            post("/scenes/{sceneId}/tick") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                val req = call.receive<AgentInvokeRequest>()

                val result = try {
                    SceneTickService.tick(
                        sceneId = sceneId,
                        sessionId = req.sessionId,
                        maxEvents = req.maxEvents,
                    )
                } catch (e: IllegalArgumentException) {
                    return@post call.respondText(e.message ?: "invalid request", status = HttpStatusCode.BadRequest)
                }

                val response = TickResultDto(
                    candidates = result.candidates.map { candidate ->
                        CandidateDto(
                            characterId = candidate.characterId,
                            bidToSpeak = candidate.bidToSpeak,
                            mode = candidate.mode,
                            reason = candidate.reason,
                        )
                    },
                    decision = DecisionDto(
                        selectedCharacterIds = result.decision.selected.map { it.characterId },
                    ),
                    createdInboxIds = result.createdInboxIds,
                )

                MidSummaryAutoRefreshService.refreshSceneViewersBestEffort(
                    sceneId = sceneId,
                    sessionId = req.sessionId,
                    onWarn = { message, error ->
                        if (error != null) {
                            call.application.environment.log.warn(message, error)
                        } else {
                            call.application.environment.log.warn(message)
                        }
                    },
                )

                call.respond(response)
            }
            get("/scenes/{sceneId}/inbox") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@get call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)

                val statusParam = call.request.queryParameters["status"]?.trim()
                val status = if (statusParam.isNullOrEmpty()) "pending" else statusParam

                val limitParam = call.request.queryParameters["limit"]
                val limit = if (limitParam == null) {
                    50
                } else {
                    limitParam.toIntOrNull()
                        ?: return@get call.respondText("invalid limit", status = HttpStatusCode.BadRequest)
                }

                if (limit <= 0) {
                    return@get call.respondText("limit must be positive", status = HttpStatusCode.BadRequest)
                }

                val inboxItems = InboxStore.listByScene(
                    sceneId = sceneId,
                    status = status,
                    limit = limit,
                )
                call.respond(inboxItems)
            }
            post("/inbox/{inboxId}/status") {
                val inboxId = call.parameters["inboxId"]?.toLongOrNull()
                    ?: return@post call.respondText("invalid inboxId", status = HttpStatusCode.BadRequest)

                val req = call.receive<UpdateInboxStatusRequest>()
                val newStatus = req.status.trim()
                val allowedStatuses = setOf("pending", "rejected", "published")
                if (newStatus !in allowedStatuses) {
                    return@post call.respondText("invalid status", status = HttpStatusCode.BadRequest)
                }

                val updated = InboxStore.setStatus(inboxId = inboxId, status = newStatus)
                if (updated == 0) {
                    return@post call.respondText("inbox item not found", status = HttpStatusCode.NotFound)
                }

                call.respond(UpdateInboxStatusResponse(ok = true, updated = updated))
            }
            post("/inbox/{inboxId}/publish") {
                val inboxId = call.parameters["inboxId"]?.toLongOrNull()
                    ?: return@post call.respondText("invalid inboxId", status = HttpStatusCode.BadRequest)

                val item = InboxStore.getById(inboxId)
                    ?: return@post call.respondText("inbox item not found", status = HttpStatusCode.NotFound)

                if (item.status != "pending") {
                    return@post call.respondText(
                        "inbox item is not pending",
                        status = HttpStatusCode.Conflict,
                    )
                }

                val text = item.agentResponse.observable_text.trim()
                if (text.isEmpty()) {
                    return@post call.respondText("nothing to publish", status = HttpStatusCode.BadRequest)
                }

                val sessionId = SceneStore.getSessionId(item.sceneId)
                    ?: return@post call.respondText(
                        "scene not found for inbox item",
                        status = HttpStatusCode.InternalServerError,
                    )

                val escapedText = Json.encodeToString(String.serializer(), text)
                val payloadJson = """{"text":$escapedText}"""

                val eventId = EventStore.appendEvent(
                    ts = Instant.now().toString(),
                    sessionId = sessionId,
                    sceneId = item.sceneId,
                    type = "PC_SAY",
                    actorId = item.characterId,
                    payloadJson = payloadJson,
                    visibility = "scene:${item.sceneId}",
                )

                InboxStore.setStatus(inboxId = inboxId, status = "published")

                MidSummaryAutoRefreshService.refreshSceneViewersBestEffort(
                    sceneId = item.sceneId,
                    sessionId = sessionId,
                    onWarn = { message, error ->
                        if (error != null) {
                            call.application.environment.log.warn(message, error)
                        } else {
                            call.application.environment.log.warn(message)
                        }
                    },
                )

                AutoFactsRefreshService.refreshSceneViewersBestEffort(
                    sceneId = item.sceneId,
                    sessionId = sessionId,
                    onWarn = { message, error ->
                        if (error != null) {
                            call.application.environment.log.warn(message, error)
                        } else {
                            call.application.environment.log.warn(message)
                        }
                    },
                )

                call.respond(
                    PublishInboxResponse(
                        ok = true,
                        inboxId = inboxId,
                        eventId = eventId,
                    ),
                )
            }
            staticResources("/", "static") {
                default("index.html")
            }
        }
    }.start(wait = true)
}
