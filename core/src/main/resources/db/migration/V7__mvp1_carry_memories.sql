CREATE TABLE IF NOT EXISTS carry_memories (
    carry_memory_id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id TEXT NOT NULL,
    character_id TEXT NOT NULL,
    origin_scene_id TEXT NOT NULL,
    content TEXT NOT NULL,
    from_event_id INTEGER NULL,
    to_event_id INTEGER NULL,
    updated_at TEXT NOT NULL,
    UNIQUE (session_id, character_id)
);

CREATE INDEX IF NOT EXISTS idx_carry_memories_character
    ON carry_memories (character_id);

CREATE INDEX IF NOT EXISTS idx_carry_memories_session_character
    ON carry_memories (session_id, character_id);
