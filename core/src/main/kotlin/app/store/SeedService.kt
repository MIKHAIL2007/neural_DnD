package app.store

import app.db.CharactersTable
import app.db.ScenesTable
import app.db.SessionsTable
import app.model.SeedResponse
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Instant
import java.util.UUID

object SeedService {
    fun seedMvp0(): SeedResponse = transaction {
        val now = Instant.now().toString()
        val sessionId = UUID.randomUUID().toString()
        val sceneId = UUID.randomUUID().toString()
        val pc1Id = UUID.randomUUID().toString()
        val pc2Id = UUID.randomUUID().toString()

        SessionsTable.insert {
            it[SessionsTable.sessionId] = sessionId
            it[SessionsTable.title] = "MVP0 Session"
            it[SessionsTable.createdAt] = now
        }

        ScenesTable.insert {
            it[ScenesTable.sceneId] = sceneId
            it[ScenesTable.sessionId] = sessionId
            it[ScenesTable.name] = "Starter Scene"
            it[ScenesTable.createdAt] = now
        }

        CharactersTable.insert {
            it[CharactersTable.characterId] = pc1Id
            it[CharactersTable.sceneId] = sceneId
            it[CharactersTable.role] = "PC"
            it[CharactersTable.name] = "PC1"
            it[CharactersTable.bibleImmutable] = "{\"archetype\":\"adventurer\"}"
            it[CharactersTable.bibleMutable] = "{\"notes\":\"\"}"
        }

        CharactersTable.insert {
            it[CharactersTable.characterId] = pc2Id
            it[CharactersTable.sceneId] = sceneId
            it[CharactersTable.role] = "PC"
            it[CharactersTable.name] = "PC2"
            it[CharactersTable.bibleImmutable] = "{\"archetype\":\"adventurer\"}"
            it[CharactersTable.bibleMutable] = "{\"notes\":\"\"}"
        }

        EventStore.appendEvent(
            ts = now,
            sessionId = sessionId,
            sceneId = sceneId,
            type = "DM_FRAME",
            actorId = null,
            payloadJson = "{\"text\":\"You are in a quiet tavern. What do you do?\"}",
            visibility = "scene:$sceneId",
        )

        SeedResponse(
            sessionId = sessionId,
            sceneId = sceneId,
            pcIds = listOf(pc1Id, pc2Id),
        )
    }
}
