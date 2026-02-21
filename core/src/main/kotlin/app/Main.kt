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
        }
    }.start(wait = true)
}