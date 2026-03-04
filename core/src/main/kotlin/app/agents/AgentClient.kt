package app.agents

import app.model.AgentCarryMemoryRequest
import app.model.AgentCarryMemoryResponse
import app.model.AgentFactGenerateRequest
import app.model.AgentFactGenerateResponse
import app.model.AgentFactRetrieveRequest
import app.model.AgentFactRetrieveResponse
import app.model.AgentSummaryRequest
import app.model.AgentSummaryResponse
import app.model.AgentResponse
import app.model.ContextPacket
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

object AgentClient {
    private val baseUrl = (System.getenv("AGENT_BASE_URL") ?: "http://127.0.0.1:8001")
        .ifBlank { "http://127.0.0.1:8001" }
        .removeSuffix("/")

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            socketTimeoutMillis = 30_000
            requestTimeoutMillis = 30_000
        }
    }

    suspend fun respond(context: ContextPacket): AgentResponse {
        return httpClient.post("$baseUrl/agent/respond") {
            contentType(ContentType.Application.Json)
            setBody(context)
        }.body()
    }

    suspend fun summarize(request: AgentSummaryRequest): AgentSummaryResponse {
        return httpClient.post("$baseUrl/agent/summarize") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    suspend fun retrieveFacts(request: AgentFactRetrieveRequest): AgentFactRetrieveResponse {
        return httpClient.post("$baseUrl/agent/facts/retrieve") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    suspend fun generateFacts(request: AgentFactGenerateRequest): AgentFactGenerateResponse {
        return httpClient.post("$baseUrl/agent/facts/generate") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    suspend fun generateCarryMemory(request: AgentCarryMemoryRequest): AgentCarryMemoryResponse {
        return httpClient.post("$baseUrl/agent/carry_memory/generate") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }
}
