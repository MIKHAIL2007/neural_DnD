package app.model

import kotlinx.serialization.Serializable

@Serializable
data class AgentResponse(
    // Channels (Global Spec 7.2)
    val observable_text: String,
    val private_thoughts: String,
    val ooc_to_dm: String,
    val plan_intent: String,

    // Bid/meta (Global Spec 8.x)
    val bid_to_speak: Double,
    val mode: String,
    val reason: String,
    val state_observable: String? = null
)