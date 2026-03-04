CREATE TABLE IF NOT EXISTS facts (
    fact_id INTEGER PRIMARY KEY AUTOINCREMENT,
    scene_id TEXT NOT NULL,
    viewer_key TEXT NOT NULL,
    kind TEXT NOT NULL,
    fact_key TEXT NOT NULL,
    fact_text TEXT NOT NULL,
    source_event_id INTEGER NULL,
    confidence REAL NULL,
    updated_at TEXT NOT NULL,
    UNIQUE (scene_id, viewer_key, kind, fact_key)
);

CREATE INDEX IF NOT EXISTS idx_facts_scene_viewer
    ON facts (scene_id, viewer_key);

CREATE INDEX IF NOT EXISTS idx_facts_source_event
    ON facts (source_event_id);
