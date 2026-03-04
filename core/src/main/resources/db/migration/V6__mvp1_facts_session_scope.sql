CREATE TABLE facts_v2 (
    fact_id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id TEXT NOT NULL,
    scene_id TEXT NOT NULL,
    viewer_key TEXT NOT NULL,
    kind TEXT NOT NULL,
    fact_key TEXT NOT NULL,
    fact_text TEXT NOT NULL,
    source_event_id INTEGER NULL,
    confidence REAL NULL,
    tags TEXT NULL,
    updated_at TEXT NOT NULL,
    UNIQUE (session_id, viewer_key, kind, fact_key)
);

INSERT OR REPLACE INTO facts_v2 (
    session_id,
    scene_id,
    viewer_key,
    kind,
    fact_key,
    fact_text,
    source_event_id,
    confidence,
    tags,
    updated_at
)
SELECT
    s.session_id,
    f.scene_id,
    f.viewer_key,
    f.kind,
    f.fact_key,
    f.fact_text,
    f.source_event_id,
    f.confidence,
    f.tags,
    f.updated_at
FROM facts AS f
JOIN scenes AS s ON s.scene_id = f.scene_id
ORDER BY f.updated_at ASC, f.fact_id ASC;

DROP TABLE facts;

ALTER TABLE facts_v2 RENAME TO facts;

CREATE INDEX IF NOT EXISTS idx_facts_scene_viewer
    ON facts (scene_id, viewer_key);

CREATE INDEX IF NOT EXISTS idx_facts_source_event
    ON facts (source_event_id);

CREATE INDEX IF NOT EXISTS idx_facts_session_viewer
    ON facts (session_id, viewer_key);
