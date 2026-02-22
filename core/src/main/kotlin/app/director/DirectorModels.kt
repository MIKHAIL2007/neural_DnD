package app.director

data class Candidate(
    val characterId: String,
    val bidToSpeak: Double,
    val mode: String,
    val reason: String,
)

data class Decision(
    val selected: List<Candidate>,
)
