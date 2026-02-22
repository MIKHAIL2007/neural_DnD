package app.model

import kotlinx.serialization.Serializable

@Serializable
data class EventsResponse(
    val events: List<Event>
)