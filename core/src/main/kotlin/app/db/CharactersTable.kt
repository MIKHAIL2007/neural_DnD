package app.db

import org.jetbrains.exposed.v1.core.Table

object CharactersTable : Table("characters") {
    val characterId = text("character_id")
    val sceneId = text("scene_id")
    val role = text("role")
    val name = text("name")
    val bibleImmutable = text("bible_immutable")
    val bibleMutable = text("bible_mutable")

    override val primaryKey = PrimaryKey(characterId)
}
