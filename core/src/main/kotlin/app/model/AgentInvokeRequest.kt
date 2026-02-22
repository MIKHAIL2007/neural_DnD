package app.model

import kotlinx.serialization.Serializable

@Serializable
data class AgentInvokeRequest(
    val sessionId: String,
    val maxEvents: Int = 60,
)
