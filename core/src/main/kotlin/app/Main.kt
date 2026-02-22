package app

import app.agents.AgentClient
import app.model.AgentInvokeRequest
import app.model.EventsResponse
import app.model.PublishInboxResponse
import app.model.PostEventRequest
import app.model.UpdateInboxStatusRequest
import app.model.UpdateInboxStatusResponse
import app.model.Viewer
import app.store.ContextBuilder
import app.store.EventStore
import app.store.InboxStore
import app.store.SceneStore
import app.store.SeedService
import app.store.VisibilityRouter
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

                call.respond(mapOf("eventId" to eventId))
            }
            post("/scenes/{sceneId}/characters/{characterId}/agent/respond") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)
                val characterId = call.parameters["characterId"]
                    ?: return@post call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                val req = call.receive<AgentInvokeRequest>()

                val context = try {
                    ContextBuilder.build(
                        sessionId = req.sessionId,
                        sceneId = sceneId,
                        characterId = characterId,
                        maxEvents = req.maxEvents,
                    )
                } catch (e: IllegalArgumentException) {
                    return@post call.respondText(e.message ?: "invalid request", status = HttpStatusCode.BadRequest)
                }

                val response = AgentClient.respond(context)
                call.respond(response)
            }
            post("/scenes/{sceneId}/characters/{characterId}/context/build") {
                val sceneId = call.parameters["sceneId"]
                    ?: return@post call.respondText("sceneId missing", status = HttpStatusCode.BadRequest)
                val characterId = call.parameters["characterId"]
                    ?: return@post call.respondText("characterId missing", status = HttpStatusCode.BadRequest)

                val req = call.receive<AgentInvokeRequest>()

                val context = try {
                    ContextBuilder.build(
                        sessionId = req.sessionId,
                        sceneId = sceneId,
                        characterId = characterId,
                        maxEvents = req.maxEvents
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
