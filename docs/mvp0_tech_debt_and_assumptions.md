# MVP0 Temporary Decisions, Assumptions, and Tech Debt (Living List)

This document captures **intentional MVP0 shortcuts** and **things that must be revisited** later, so we don’t forget why something was “good enough for MVP0” but may break or limit MVP1+.

**Project sources of truth**
- Principles/spec: `docs/dnd_neural_global_spec_v0_3.md`
- Roadmap: `docs/dnd_neural_roadmap_mvps_mvp0_v0_1.md`
- MVP0 staged plan: `docs/mvp0_implementation_spec_staged_v0_1.md`

---

## 1) Storage / DB

### MVP0 choices
- **SQLite file DB** for local dev and MVP0 runs.
- DB file stored under `core/data/mvp0.sqlite` (local runtime artifact; do not commit to git).
- DB is **persistent across server restarts**, so old scenes/events remain unless explicitly reset.
- JSON payloads stored as **TEXT** columns:
  - `events.payload_json` (TEXT)
  - `inbox_items.agent_response_json` (TEXT)
- Schema is managed via **Flyway SQL migrations**.
- Data access uses **Exposed v1** (note: Exposed 1.0 uses `org.jetbrains.exposed.v1.*` packages, and `Database.connect` is under `org.jetbrains.exposed.v1.jdbc.Database`).
- `inbox_items.agent_response_json` stores `AgentResponse` as raw JSON text (serialized via kotlinx.serialization) for MVP0 simplicity.
  - Later we may want stronger schema/versioning or typed storage (e.g., jsonb + schema registry).

### To revisit later (MVP1+)
- Move to **Postgres** (or other server DB) when concurrency/split-party grows.
- Add **connection pool** (e.g., HikariCP) when not using SQLite / when concurrency rises.
- Consider typed JSON columns (Postgres `jsonb`) and/or typed event payloads.
- Re-check FK/index strategy as volume grows (event log can become large).
- Add dev tooling to reset/seed DB deterministically (optional).

---

## 2) Event Log & Visibility

### MVP0 choices
- Event log is the canonical record of “what happened”.
- Visibility is represented as **string tags**:
  - `dm_only`
  - `scene:<sceneId>`
  - `character:<characterId>`
  - `party`
- Visibility routing is implemented **in SQL** using `visibility IN (...)` for characters (no post-filtering).

### To revisit later (MVP1+)
- If visibility/senses become more complex (distance/hearing/occlusion), the visibility model may need:
  - structured visibility rules, not just string tags
  - additional derived events (e.g., “heard but not seen”) or a policy engine
- Keep visibility rules as the **only** gate for what agents can know (Global Spec 6.3).
- - **Visibility tag format assumption:** `events.visibility` is currently treated as a **single tag string** (e.g. exactly `party`), not a list of tags.
- MVP1.1.2 adds event-level filtering for `party` using string equality (`visibility == "party"`).
- If we ever introduce **multi-tag / composite visibility** (e.g. `["party","dm_only"]` or `"party,dm_only"`), we must refactor visibility parsing and routing (both SQL prefilter and post-filter) to avoid leaks.
- Current implementation relies on exact match for `party` and will not catch composite values.
---

## 3) IDs, timestamps, and formatting

### MVP0 choices
- IDs are UUID strings (sessionId/sceneId/characterId).
- Timestamps stored as TEXT in DB (ISO-8601 strings).

### To revisit later
- Optional: add readable prefixes (e.g., `scene-...`) for logs.
- Consider storing timestamps as epoch millis or DB timestamp types while keeping ISO-8601 at the API boundary.

---

## 4) API payloads and serialization

### MVP0 choices
- API returns `Event.payloadJson` as a **raw JSON string**, not a typed object.
  - This keeps event schema flexible and MVP0 iteration fast.
  - It also means clients must treat `payloadJson` as an opaque string.
- The `Event` Kotlin data class is currently used both as:
  - the **DB-mapped domain model** (EventStore/Router results), and
  - the **API DTO** returned by endpoints.
- Therefore `Event` is annotated with `@Serializable` so Ktor JSON can serialize it.

### To revisit later (MVP1+)
- Split models:
  - DB/domain model (internal)
  - API DTO model (external, versioned)
- Replace `payloadJson: String` with a structured payload strategy:
  - `JsonElement`, or
  - typed sealed classes per event type, or
  - `jsonb` + schema registry
- Consider adding OpenAPI / shared schema generation once endpoints stabilize.

---

## 5) API trust and validation

### MVP0 choices
- No authentication/authorization.
- `viewer` query parameter is **trusted input**:
  - `viewer=dm` or `viewer=character:<id>`
- We do **not** validate that `characterId`:
  - exists in DB, or
  - belongs to the requested scene.
- Visibility checks rely purely on the `visibility` string comparisons.
- **Dev shortcut (MVP0.3):** Inbox endpoints are DM-only debug APIs with no authentication:
  - `GET /scenes/{sceneId}/inbox`
  - `POST /inbox/{inboxId}/status`

### To revisit later (MVP1+)
- Add auth and real roles (DM vs Player).
- Validate viewer identity and scene membership:
  - `characterId` must exist
  - must belong to `sceneId`
- Consider replacing free-form visibility strings with structured fields and validations.

---

## 6) Agent Engine integration

### MVP0 choices
- Python Agent Engine is a separate service with `POST /agent/respond` returning a **stub AgentResponse** (4 channels + bid/meta).
- Core is the only writer of canonical events; Agent Engine **does not write** to the event log.
- Agent calls from Core use a configurable base URL:
- environment variable `AGENT_BASE_URL` (default: `http://127.0.0.1:8001`).
- **Dev shortcut (MVP0.2):** Core exposes a temporary debug endpoint that calls Agent Engine and returns `AgentResponse` directly (no inbox/publish gate yet).
  - This is for integration testing only; it must be replaced by DM inbox + publish-gate in MVP0.3/MVP0.4.
- **Dev shortcut (MVP0.2):** Core exposes a temporary debug endpoint that returns the assembled `ContextPacket` for a character (DM-only debugging).
  - This is for verifying Context Assembly Rules (Global Spec 6.3) and must not be treated as a stable public API.
- **Dev shortcut (MVP0.3):** DM-only inbox debug APIs exist with no authentication:
  - `GET /scenes/{sceneId}/inbox?status=pending&limit=50`
  - `POST /inbox/{inboxId}/status` with `{ "status": "pending|rejected|published" }`
- **Dev shortcut (C5 / MVP0.3→0.4 bridge):** Core exposes `POST /inbox/{inboxId}/publish` to publish selected inbox items without the DM Console UI.
- Publish-gate rule: only `agentResponse.observable_text` is written into the canonical event log (`events`) with visibility `scene:<sceneId>`.
  - `private_thoughts`, `ooc_to_dm`, and `plan_intent` remain DM-only in inbox and must never be published to `events`.
- `published` status becomes meaningful: publish updates inbox status and appends a canonical `PC_SAY` event.
- ## MVP1.2 AgentResponse field semantics assumption (2026-02-23)
- **Prompt-level policy (MVP1.2):** we encode AgentResponse field semantics and consistency rules in the agent system prompt (see `docs/agentresponse_fields_spec_mvp1_2.md`) and treat it as the primary mechanism to align `mode/bid/fields` without changing core.
- **`observable_text` empty-string policy:** because `observable_text` is required under the current strict JSON schema, we allow an **empty string only when `mode=stay_silent`**. For all other modes, `observable_text` must contain the corresponding content (speech and/or action).
- **`state_observable` publishing (MVP1, Variant A):** `state_observable` stays part of the agent output and may be embedded (at publish time) into the canonical `PC_SAY` payload together with `observable_text`, as a simple string (no dedicated canonical event yet).
- **To revisit later (Variant B):** we may split `state_observable` into a separate canonical `INTENT_TELEGRAPH` event (especially when there is no speech but there is notable non-verbal signaling), while preserving publish-gate and visibility rules.

### To revisit later
- Formalize ContextPacket schema (Global Spec 6.3) and validate at the boundary.
- Stronger schema validation + logging of invalid AgentResponse.
- Keep context packing in Core (recommended for safety) or clearly define ownership.
  - Real publish-gate + event log writing is MVP0.4.
- **Channel access semantics (clarification):** `private_thoughts` represent the character’s internal subjective state (not world-truth).
  - Default visibility is **DM + self** (the character / its future player UI).
  - Other characters and spectators must never see `private_thoughts` unless they become observable via published events/actions.
  - In MVP0, these channels are surfaced only in the DM Console / inbox; a character-side UI is a later MVP.

---

## 7) Director / Turn-taking

### Design decision: `interrupt` is treated as an override mode, not a default speaking mode.
  - Primary selection prefers non-interrupt candidates when available.
  - Interrupt candidates are mainly considered for the secondary slot and must satisfy `bid ≥ primary + interruptDelta`.
  - If no non-interrupt candidates exist, an interrupt candidate may become primary (fallback).

### MVP0 choices
- Director selects 0–2 candidates per tick based on bids (Global Spec 8.4).
- “Pause is allowed” is a first-class outcome.
- **Dev shortcut (MVP0.3):** Core exposes a temporary `/scenes/{sceneId}/tick` endpoint to run a scene tick (call agents → Director → write pending inbox items) for debugging before the DM Console UI exists.
- Tick currently calls agents **sequentially** (no parallelism/backpressure yet) for simplicity; may be parallelized with rate limits later.

### To revisit later
- Tune thresholds (silence/interrupt delta) based on play logs.
- Add fairness/tie-breaks (“time since last spoke”) if needed.
- Expand bid modes and action pipeline (MVP2+).

---

## 8) API & UI (product assumptions)

### MVP0 choices
- Minimal Core endpoints for seeding and reading/writing events (A5).
- No DM Console UI yet (coming MVP0.4).
- Realtime not implemented yet (SSE planned for MVP0.4).
- Inbox item `status` is currently stored as a free-form string (`pending|published|rejected`) rather than an enum/constant set.
- Later we should centralize status constants (or use an enum) to prevent typos and make transitions explicit.
- **Dev shortcut (MVP0.4 UI):** DM Console is a minimal static HTML/JS page served by Core (no auth), calling dev endpoints (seed/tick/inbox/publish/events) for manual DM control.

### MVP1.4 (Summaries) — dev UI & contract assumptions (2026-03-01)

- Summaries are currently **dev-authored** via DM Console (manual Load/Save) using dev endpoints:
  - `GET /scenes/{sceneId}/summaries?viewer=...&kind=...`
  - `POST /scenes/{sceneId}/summaries`
- Summary storage is **one blob per (scene_id, viewer_key, kind)** (upsert), not a versioned history.
  - No diff/history/audit yet; overwrites are expected in MVP1.
- Viewer identity for summaries is still **trusted input** (no auth, no membership validation at the HTTP boundary beyond `sceneExists`).
  - Hard “no leakage” is enforced by how summaries are *produced* (MVP1.4.4+) and by future tests, not by the write API yet.
- In MVP1, `midSummary` is a **best-effort mid-term hint**:
  - It may be stale relative to latest events.
  - If missing or LLM/summarizer is unavailable, the system must degrade safely to short-term events only.
- UI modes (#console/#logs/#overview) are dev QoL; some mode switches may trigger extra refresh calls (acceptable for MVP, optimize later).
## MVP1.4.3 decision/assumption update (2026-03-01)
- Added dev-only DM Console UI panel **Summaries (dev)** to manually Load/Save viewer-scoped summaries via core endpoints.
- when LLM-driven summary generation is implemented, this panel may remain as a hidden dev tool or be removed; production UI will be redesigned and protected by auth/roles.
- UX shortcut (MVP): on `Load` with `404 summary not found`, the UI **clears** the summary form (may discard unsaved draft text).
- Preview Context in UI is implemented **for character viewers only** (viewer key `character:<id>`), because context build is character-oriented in MVP1.

### To revisit later
- Stronger API contracts (OpenAPI/shared schemas) once endpoints stabilize.
- Realtime transport: SSE is MVP0-friendly; WebSocket may be needed later.
- **Design choice (MVP0 UI):** `state_observable` stays DM-only in inbox during MVP0 (not automatically published into canonical `events`).
  - Later we may publish it as a separate canonical action event (e.g., `PC_ACTION`) or as a structured field alongside `PC_SAY`, so visible actions are not mixed with dialogue text.
---

## 9) Testing strategy

### MVP0 choices
- Unit tests focus on **hard invariants**:
  - visibility routing prevents leaks
  - event store ordering and since filtering

### To revisit later
- Avoid tests mutating the same local DB file:
  - use temp DB per test or in-memory mode where possible
- Add integration tests for end-to-end pipeline “seed → DM events → tick → inbox → publish” (MVP0.4–0.5).
- (MVP1.4.x / Agent tests) `agent/tests/test_llm_client.py` uses lightweight stubs for `httpx` and `pydantic` via `sys.modules` to run a pure unit-test for the summary bullet-format validator without installing the full agent dependency set. This is a test-harness compromise (not runtime). If/when agent test suite grows, consider switching to a proper isolated test environment (venv + requirements) or refactor validator into a module that can be imported without heavy deps.

---

## 10) Known MVP0 shortcuts (quick list)
- SQLite (local file) instead of Postgres
- DB persists across restarts (no automatic reset)
- JSON stored as TEXT in DB
- API returns payloadJson as raw string
- Visibility tags as strings
- No auth; viewer identity is trusted input; no membership validation
- Agent Engine stub responses (no real LLM yet)
- Minimal endpoints, no UI yet
- Basic tests only (no full e2e pipeline yet)
- Event model currently doubles as API DTO (will split later)
- Membership validation implemented in ContextBuilder, but not in HTTP event-feed endpoints yet”.
- Temporary debug endpoint returns AgentResponse directly (MVP0.2; to be replaced by inbox/publish gate)
- Temporary debug endpoint returns ContextPacket directly (MVP0.2; for debugging only)
- Temporary tick endpoint `/scenes/{sceneId}/tick` (MVP0.3; debugging-only before DM Console UI)
- Agent calls during tick are sequential (MVP0.3; may be parallelized later with rate limits)

---


## MVP1 decisions locked (2026-02-23)

We created `docs/mvp1_scope_and_acceptance_v0_1.md` and locked the following MVP1 policies:

1) **`party` semantics (MVP1):** `party` means “all PCs in the *current scene only*”.
  - Rationale: safe split-party by default (no cross-scene leaks).
  - If we ever need “whole-session party”, introduce a new explicit tag (e.g., `session_party`) later (NOT in MVP1).

2) **Viewer-specific memory is mandatory (MVP1):**
  - `summaries`, `facts`, and `retrieval` are stored/built per viewer (`dm` vs `character:<id>`).
  - Rationale: prevents visibility leaks by construction.

3) **Retrieval MVP1 shortcut:** embeddings/vector DB are optional.
  - MVP1 can ship with lexical/keyword/entity matching + recency boosting.
  - Revisit embeddings in MVP2+ if quality demands it.

4) **LLM integration (MVP1):** MVP1 must integrate at least one real LLM provider/model.
  - MVP0 agent stub is no longer acceptable for validating 30–60 min recall.
  - Must include timeouts/retries and strict AgentResponse validation + safe fallback.

---

## MVP1.1.2 decision/assumption update (2026-02-23)

- **`party` is scene-scoped (`scene-party`)** and enforced in `VisibilityRouter` (SSOT for visibility routing).
- **MVP1.1.2-fix:** `party` is checked as an event-level rule:
  - show `party` event only when `viewerSceneId == event.sceneId`.
  - `viewerSceneId` may be resolved via `CharacterStore.getCharacter(viewer.characterId)` as MVP1.1.2 shortcut.
  - if viewer character is missing, only `party` events are denied by default.

### Replaced/closed in MVP1.1.2
- In `## 5) API trust and validation` (MVP0 choices), the shortcut “Visibility checks rely purely on the `visibility` string comparisons.” is now **partially closed** for character viewers in `VisibilityRouter`.
  - `party` now uses explicit scene-membership semantics (`viewerSceneId == event.sceneId`) at event filtering time.
- The temporary policy “character cannot read other-scene events at all” (implemented as early `return emptyList()`) is **replaced/closed in MVP1.1.2-fix**.
  - Rationale: this policy was too strict for future character history/memory reads; split-party anti-leak for `party` is preserved by event-level filtering.

---

## MVP1.1.3 decision/assumption update (2026-02-23)

- Added dev read-only multi-scene endpoints (no auth, dev-only):
  - `GET /sessions/{sessionId}/scenes`
  - `GET /scenes/{sceneId}/participants`
- Endpoints return summary DTOs only (no `bible_immutable` / `bible_mutable` leakage).
- `characterCount` for scene list is optional and not included in MVP1.1.3 (can be added later without migration).
- Non-existing `sessionId` / `sceneId` behavior in MVP1.1.3:
  - return `404` (`session not found` / `scene not found`) instead of empty list.

---

## MVP1.1.4 decision/assumption update (2026-02-23)

- Added dev split-party operation endpoints (dev-only, no auth):
  - `POST /sessions/{sessionId}/scenes`
  - `POST /characters/{characterId}/move`
- `move` is restricted to same-session moves only:
  - source scene session and target scene session must match.
  - cross-session move returns `409` with `cannot move across sessions`.
- `move` idempotency policy in MVP1.1.4:
  - if `toSceneId == current sceneId`, return `200` with identical `fromSceneId/toSceneId` and no DB change.

---

---

## MVP1.3 decision/assumption update (2026-03-01) — DM Console multi-scene (dev-only)

- Dev DM Console (`core/src/main/resources/static/index.html`) is used as the primary operator tool for MVP1.3 multi-scene testing (split-party).
- UI remains **dev-only** and **unauthenticated**:
  - viewer selection and scene switching are trusted inputs (still not a stable public surface).
- Multi-scene UX is implemented purely client-side:
  - “active scene” is a UI state; Inbox/Participants/Events/DM Post are scoped to that selected scene.
- Hash-driven “view modes” are a dev UX shortcut:
  - `#logs` (logs-only) and `#overview` (overview-only) hide most panels to avoid layout collisions.
  - This is a UI-only concern and must not affect core invariants.
- Scenes overview statistics are fetched via multiple per-scene GET requests (N+1 / fan-out):
  - participants: `GET /scenes/{sceneId}/participants`
  - pending: `GET /scenes/{sceneId}/inbox?status=pending&limit=...`
  - last event: `GET /scenes/{sceneId}/events?viewer=dm&maxEvents=1`
  - MVP1.3 shortcut: limit overview stats to first 8 scenes to control load.
  - If any request fails, the UI shows “?”/“-” for that field without breaking the rest of the UI.


### MVP1.4 summaries (mid-term memory) — assumptions (2026-03-01)
- `midSummary` is added to `ContextPacket` as an optional field (`String?`):
  - It is populated from `summaries` table by `(scene_id, viewer_key, kind)` and passed to the agent on every context build.
  - If no summary exists, `midSummary=null` and the system falls back to short-term context (`visibleEventsTail`) only.
- Viewer scoping is string-based for now (`dm` / `character:<id>`), and is still **trusted input** at the HTTP boundary (dev-only).
- For MVP1.4.1–1.4.3, summaries may be written manually via dev endpoints; we do not yet enforce that the summary content was derived only from viewer-visible events.
  - Leakage prevention for summary generation is planned when we implement automatic summarization (MVP1.4.4+) and add regression tests.
- For viewer `character:<id>`, the LLM-generated midSummary is enforced as **diegetic memory**:
  - prompt forbids meta-language (viewer/kind/scene_id/event ids/visible_events_tail/previous_summary/merge/process),
  - a **fail-fast validator** rejects common meta-patterns to prevent “metagame” leakage.
- A **short summary (2–5 bullets)** is allowed only when:
  - viewer is `character:<id>`,
  - `previous_summary` is empty,
  - visible context is extremely sparse (currently approximated by `visible_events_tail` non-empty line count ≤ 1).
  - Otherwise summary must be 8–12 bullet lines.
- This is an MVP heuristic and may cause false rejects; later iterations may replace it with a repair loop or a more precise “meaningful event” counter.


### MVP1.5 (Facts store) — dev API & storage assumptions 

- Facts are stored as atomic records in `facts` table and are **viewer-scoped** by `(session_id, viewer_key, kind, fact_key)` (upsert).
- Facts are now **portable across scenes within the same session**. `scene_id` is retained as origin / last-update scene metadata, but it is not part of the fact identity key.
- Facts API is currently **dev-only** and trusts `viewer` as input (no auth; minimal validation beyond `sceneExists`).
  - “No leakage” is enforced by how facts are produced/retrieved: all read paths still scope by `viewer_key`, and extractors must use `VisibilityRouter`.
- Retrieval now exists in MVP1 as dev/runtime primitives (ContextBuilder facts load, lexical retrieval, and LLM retrieval), but ranking/policy is still evolving and remains best-effort.
- Facts LLM retrieval (MVP1.5.4) currently uses medium proofness validation only: a selected fact must come from the viewer-scoped candidate set, its
  `citedEventId` must exactly match that fact's `sourceEventId`, and that cited event must still be visible to the same viewer by `VisibilityRouter`
  rules (checked via `EventStore` + visibility routing), even if it is older than the current tail window. Full semantic proofness (checking whether the
  fact content is actually entailed by the cited event text) is deferred to a later verifier/NLI pass.
- Facts generation is currently **manual / dev-triggered** (button + dev endpoint), not automatic “every K events”.
- Proofness at write-time is **medium level**:
  - each generated fact must include `citedEventId`,
  - and that cited event id must be present in the viewer-visible event window used for generation before it is written as `sourceEventId`.
- Full semantic proofness (checking whether `factText` is truly entailed by the cited event content) is deferred to a later verifier/NLI pass.
- Facts taxonomy is **best-effort** in MVP1 (recommended prefixes like `npc:`, `location:`, `quest:` etc.), but not strictly enforced yet.
- In **character mode**, the agent validator may silently drop low-value “ambient” facts (e.g., quiet/crowded) instead of failing the whole response.

### MVP1.5 Carry memory (portable recent memory) — assumptions / tech debt (2026-03-06)

- Carry memory is stored as a single latest snapshot per `(session_id, character_id)` (upsert), not versioned history.
- `origin_scene_id` is kept as metadata (where the latest snapshot was produced), but it is not part of the identity key.
- Carry memory is viewer-safe by construction (character-scoped), and is intended to be portable across scenes within the same session.
- `ContextBuilder` injects carry memory by `(session_id, character_id)` regardless of active scene, so continuity is portable.

- Auto-snapshot on move is currently **best-effort fail-open**:
  - on move `scene A -> scene B`, the system attempts to generate carry snapshot from scene A;
  - if LLM/validation/store fails, move still succeeds and carry is not updated.
- If snapshot request has no visible events for carry generation, snapshot is skipped (no write).
- Current carry generation request excludes `DM_FRAME` lines from `visible_events_tail` (only non-frame events are used there; `scene_brief` still comes from last visible `DM_FRAME`).
  - implication: scenes with only frame-like setup may produce no carry snapshot update.

- Carry generation is still dev/runtime heuristic:
  - strict format + anti-meta validation is enforced;
  - full semantic proofness (“every carry line must be entailed by visible events”) is not yet implemented.
  - as a result, occasional mild inference/drift may still appear and requires tighter validator/prompt tuning.

### MVP1.5 Retrieval policy split — assumptions / tech debt (2026-03-06)

- Lexical and LLM retrieval currently have asymmetric scene-membership behavior for `viewer=character:<id>`:
  - lexical retrieval works from session-scoped viewer facts;
  - LLM retrieval endpoint currently requires `character` to belong to requested `sceneId` (otherwise 409).
- This is a temporary policy split and should be unified later (either both strict scene-membership or both portable-by-session with explicit visibility guarantees).

- `sourceEventId` remains nullable in manual/dev facts upsert:
  - lexical retrieval can return such facts;
  - LLM retrieval ignores them (candidates require `sourceEventId != null` for medium proofness).
- This mismatch is accepted for MVP dev workflows, but long-term should be normalized by ingestion policy (e.g., require source linkage or introduce separate “unproven/manual” lane).

### Context memory assembly (MVP1) — assumptions / tech debt (2026-03-06)

- Although retrieval services exist, current `ContextBuilder` still injects raw viewer-scoped facts list (bounded) rather than retrieval top-N policy output.
- Retrieval remains a separate dev/runtime tool until context policy is upgraded to retrieval-driven selection.
  Auto midSummary refresh is checked after each canonical scene progression step (for example: event append, inbox publish, and tick-related flow). This is only a refresh check, not unconditional LLM generation. Actual generation runs only when a viewer in a scene has accumulated at least 8 new visible events since the latest saved `midSummary`. The mechanism is best-effort/fail-open: if generation fails, runtime continues and the summary remains unchanged.

### To revisit later (MVP1.4+ / MVP2)
- Replace overview fan-out requests with a single aggregated endpoint (server-side), or add caching/throttling to avoid excessive polling.
- Consider realtime transport (SSE/WebSocket) once multi-scene DM workflow stabilizes.
- Introduce auth/roles before treating DM Console as anything beyond local dev.
- Summaries are stored as a single plain-text blob per `(scene_id, viewer_key, kind)` (no version history).
- LLM-based summarization is **dev-triggered** (manual button / dev endpoint) in MVP1, not automatic “every K events”.
- Summary generation is **viewer-scoped** and must be built only from events visible to that viewer (VisibilityRouter remains SSOT).
- On summarizer failure/unavailability, the system must degrade safely and continue using short-term context (recent visible events) without leaks.
- Incremental summarization strategy (using `from_event_id` / `to_event_id` to summarize only new events) is deferred; MVP1 may summarize a bounded tail (N events) each time.
- MVP1.5 facts kind (namespace/versioning) is stored but not surfaced as a first-class selection in ContextPacket/agent behavior yet.
  For now, ContextBuilder always loads FactsStore.DEFAULT_KIND (fact_v1). Supporting multiple fact kinds (e.g., facts_world_v1, facts_social_v1) and/or switching kinds via retrieval policy is deferred until we have a clear need.

## Updating this document
Whenever we say “ok for MVP0, but later we must change X”, add a bullet here under the relevant section.
