-- Sessions
CREATE TABLE IF NOT EXISTS sessions (
  session_id TEXT PRIMARY KEY,
  title      TEXT NOT NULL,
  created_at TEXT NOT NULL
);

-- Scenes
CREATE TABLE IF NOT EXISTS scenes (
  scene_id    TEXT PRIMARY KEY,
  session_id  TEXT NOT NULL,
  name        TEXT NOT NULL,
  created_at  TEXT NOT NULL,
  FOREIGN KEY (session_id) REFERENCES sessions(session_id)
);

-- Characters
CREATE TABLE IF NOT EXISTS characters (
  character_id   TEXT PRIMARY KEY,
  scene_id       TEXT NOT NULL,
  role           TEXT NOT NULL, -- "PC" | "NPC"
  name           TEXT NOT NULL,
  bible_immutable TEXT NOT NULL,
  bible_mutable   TEXT NOT NULL,
  FOREIGN KEY (scene_id) REFERENCES scenes(scene_id)
);

-- Events (главный log)
CREATE TABLE IF NOT EXISTS events (
  event_id    INTEGER PRIMARY KEY AUTOINCREMENT,
  ts          TEXT NOT NULL,
  session_id  TEXT NOT NULL,
  scene_id    TEXT NOT NULL,
  type        TEXT NOT NULL,
  actor_id    TEXT NULL,
  payload_json TEXT NOT NULL,
  visibility  TEXT NOT NULL,
  FOREIGN KEY (session_id) REFERENCES sessions(session_id),
  FOREIGN KEY (scene_id) REFERENCES scenes(scene_id)
);

CREATE INDEX IF NOT EXISTS idx_events_scene_id_event_id
  ON events(scene_id, event_id);

-- Inbox items (DM inbox)
CREATE TABLE IF NOT EXISTS inbox_items (
  inbox_id     INTEGER PRIMARY KEY AUTOINCREMENT,
  scene_id     TEXT NOT NULL,
  character_id TEXT NOT NULL,
  created_at   TEXT NOT NULL,
  status       TEXT NOT NULL, -- pending | published | rejected
  agent_response_json TEXT NOT NULL,
  director_rank INTEGER NULL,
  FOREIGN KEY (scene_id) REFERENCES scenes(scene_id),
  FOREIGN KEY (character_id) REFERENCES characters(character_id)
);

CREATE INDEX IF NOT EXISTS idx_inbox_scene_status_created
  ON inbox_items(scene_id, status, created_at);