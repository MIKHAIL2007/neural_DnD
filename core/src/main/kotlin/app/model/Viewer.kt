package app.model

sealed class Viewer {
    data object DM : Viewer()

    data class Character(val characterId: String) : Viewer()
}
