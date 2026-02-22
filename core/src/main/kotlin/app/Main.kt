package app

import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.http.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import app.store.SeedService
import app.model.PostEventRequest
import app.store.EventStore
import app.model.EventsResponse
import app.model.Viewer
import app.store.VisibilityRouter
import io.ktor.server.request.*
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
        }
    }.start(wait = true)
}