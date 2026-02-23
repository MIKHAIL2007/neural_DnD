-- MVP1.1.5: scene-scoped/split-party read indexes

-- Keep scene timeline reads fast (already present in V1; repeated here as idempotent guard).
CREATE INDEX IF NOT EXISTS idx_events_scene_id_event_id
  ON events(scene_id, event_id);

-- Speed up scene participants reads.
CREATE INDEX IF NOT EXISTS idx_characters_scene_id
  ON characters(scene_id);

-- Speed up session -> scenes listing.
CREATE INDEX IF NOT EXISTS idx_scenes_session_id
  ON scenes(session_id);

-- Optional but recommended: visibility-scoped event reads.
CREATE INDEX IF NOT EXISTS idx_events_visibility_event_id
  ON events(visibility, event_id);
