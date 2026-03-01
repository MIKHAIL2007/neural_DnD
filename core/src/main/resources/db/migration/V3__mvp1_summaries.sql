CREATE TABLE IF NOT EXISTS summaries (
    summary_id INTEGER PRIMARY KEY AUTOINCREMENT,
    scene_id TEXT NOT NULL,
    viewer_key TEXT NOT NULL,
    kind TEXT NOT NULL,
    content TEXT NOT NULL,
    from_event_id INTEGER NULL,
    to_event_id INTEGER NULL,
    updated_at TEXT NOT NULL,
    UNIQUE (scene_id, viewer_key, kind)
);

CREATE INDEX IF NOT EXISTS idx_summaries_scene_viewer
    ON summaries (scene_id, viewer_key);
