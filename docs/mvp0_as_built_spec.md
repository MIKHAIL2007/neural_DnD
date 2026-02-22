# dnd-neural — MVP0 Current State Specification (as-built)

**Date:** 2026-02-22  
**Scope:** This document describes the **as-built** state of **MVP0** (core loop + dev DM Console) in the `dnd-neural` monorepo.  
**Goal:** Enable you (and future chats/tools like Codex) to pick up and continue into **MVP1** without breaking agreed architectural decisions.

---

## 0. Executive summary

MVP0 delivers an end-to-end **DM-gated** loop for a D&D-like narrative scene:

1. **DM authors canonical world events** (DM_FRAME / DM_NARRATION / NPC_SAY / SYSTEM) with explicit **visibility**.
2. **Agents propose next utterances** (currently a **stub agent**) when a **scene tick** runs.
3. A **Director** selects up to **0–2** candidates (primary + optional interrupt).
4. Selected proposals are written to a **DM-only inbox** (`inbox_items`) as **pending**.
5. DM reviews pending items in a **dev DM Console** and **Rejects** or **Publishes**.
6. Publish writes only **observable_text** into canonical **events** as `PC_SAY` (publish-gate); private channels remain non-canonical.

MVP0 also includes a DM-only **viewer preview** for Events (DM vs Character view) to validate visibility routing.

---

## 1. Monorepo layout (current)

```
dnd-neural/
  core/                         # Kotlin/Ktor service + DB + dev UI
    build.gradle.kts
    settings.gradle.kts
    gradlew, gradlew.bat
    gradle/wrapper/...
    src/main/kotlin/app/
      Main.kt                   # Ktor server: endpoints + static UI
      Db.kt                     # DB initialization (SQLite) + migration hook
      model/
        Event.kt
        Viewer.kt
        SeedResponse.kt
        PostEventRequest.kt
        EventsResponse.kt
        AgentInvokeRequest.kt
        AgentResponse.kt
        InboxItem.kt
        UpdateInboxStatusRequest.kt
        UpdateInboxStatusResponse.kt
        PublishInboxResponse.kt
      db/
        EventsTable.kt
        SessionsTable.kt
        ScenesTable.kt
        CharactersTable.kt
        InboxItemsTable.kt
      store/
        EventStore.kt
        VisibilityRouter.kt
        SeedService.kt
        CharacterStore.kt
        SceneStore.kt
        ContextBuilder.kt
        InboxStore.kt
      director/
        DirectorModels.kt
        Director.kt
      tick/
        SceneTickService.kt
        TickDtos.kt
      agents/
        AgentClient.kt
    src/main/resources/
      db/migration/V1__init.sql  # Initial schema (kept stable during MVP0)
      static/index.html          # Dev DM Console (served by core)
    src/test/kotlin/
      app/store/...
      app/director/...
  agent/                        # Python FastAPI agent service (stubbed)
    app/main.py
    app/__init__.py
  docs/
    dnd_neural_global_spec_v0_3.md
    dnd_neural_roadmap_mvps_mvp0_v0_1.md
    mvp0_implementation_spec_staged_v0_1.md
    mvp0_tech_debt_and_assumptions.md
```

Notes:
- `core/data/mvp0.sqlite` exists at runtime, but must not be committed (gitignore).
- `docs/mvp0_tech_debt_and_assumptions.md` is the “living” shortcut/tech-debt list referenced by future work.

---

## 2. Tech stack and why

### 2.1 Core service (Kotlin)
- **Ktor (server):** lightweight Kotlin web server; good fit for rapid MVP iteration and later API expansion.
- **kotlinx.serialization:** strict JSON DTOs; avoids heterogeneous-map serialization pitfalls; enables stable API contracts.
- **SQLite:** simplest persistent store for MVP0; single-file, easy local dev.
- **Exposed (v1):** Kotlin SQL DSL; readable queries, close-to-SQL control.
- **Migrations:** Flyway-style folder `db/migration/` with `V1__init.sql` kept stable.

### 2.2 Agent service (Python)
- **FastAPI:** minimal HTTP service to host agent endpoint(s).
- **Current state:** agent is a **stub** returning a constant-ish `AgentResponse` (not model-backed yet).
- Separation keeps “AI runtime” decoupled from the canonical state engine in Kotlin.

---

## 3. Data model (DB) — conceptual

MVP0 stores canonical facts as events plus minimal entities for session/scene/character, and a DM-only inbox.

### 3.1 Entities
- **sessions:** `session_id (PK), title, created_at`
- **scenes:** `scene_id (PK), session_id, name, created_at`
- **characters:** `character_id (PK), scene_id, role, name, bible_immutable, bible_mutable`
- **events:** append-only canonical log
- **inbox_items:** DM-only queue of candidate agent responses

### 3.2 Events (canonical log)
Event fields:
- `event_id` (auto increment)
- `ts` (string ISO)
- `session_id`, `scene_id`
- `type` (e.g., `DM_FRAME`, `DM_NARRATION`, `PC_SAY`, `SYSTEM`)
- `actor_id` (nullable)
- `payload_json` (string containing JSON)
- `visibility` (string tag: `scene:<sceneId>`, `character:<id>`, `party`, `dm_only`)

### 3.3 Inbox items (DM review queue)
Inbox fields:
- `inbox_id` (auto increment)
- `scene_id`, `character_id`
- `created_at`
- `status` (`pending|rejected|published` as string in MVP0)
- `agent_response_json` (serialized `AgentResponse`)
- `director_rank` (nullable int; 1 or 2 when selected)

---

## 4. Core architecture (Kotlin)

MVP0 core follows a layering: **API (Ktor)** → **services** → **stores** → **DB**.

### 4.1 API layer (Ktor routes) — `app/Main.kt`

#### Health
- `GET /health` → liveness response

#### Seeding
- `POST /seed/mvp0`
  - creates a session + scene + 2 PCs
  - inserts initial `DM_FRAME` event
  - returns `SeedResponse {sessionId, sceneId, pcIds[]}`

#### Canonical events
- `POST /scenes/{sceneId}/events`
  - appends an event
  - uses `visibility = req.visibility ?: "scene:{sceneId}"`
- `GET /scenes/{sceneId}/events?viewer=...`
  - returns events filtered by viewer:
    - `viewer=dm` (sees all)
    - `viewer=character:<id>` (sees `scene:<sceneId>`, `character:<id>`, `party`)

#### Context
- `POST /scenes/{sceneId}/characters/{characterId}/context/build`
  - builds `ContextPacket` via `ContextBuilder`

#### Agent debug call
- `POST /scenes/{sceneId}/characters/{characterId}/agent/respond`
  - builds context → calls agent → returns `AgentResponse`

#### Scene tick (director loop)
- `POST /scenes/{sceneId}/tick`
  - iterates PCs
  - context → agent → candidates
  - Director decides 0–2
  - writes selected to inbox as pending, with rank 1/2
  - returns tick DTO (candidates + decision + createdInboxIds)

#### Inbox (DM review)
- `GET /scenes/{sceneId}/inbox?status=pending&limit=50`
  - list inbox items for scene, by status (default pending)
- `POST /inbox/{inboxId}/status`
  - updates inbox status (`pending|rejected|published`)

#### Publish-gate
- `POST /inbox/{inboxId}/publish`
  - validates inbox item exists and is pending
  - derives `sessionId` from DB via `scene → session` (SSOT)
  - appends canonical `PC_SAY` event with `payloadJson={"text": observable_text}`
  - updates inbox status to `published`

#### Static UI
- Serves `static/index.html` at `/` via `staticResources`.

---

### 4.2 Storage / domain services

#### DB initialization — `app/Db.kt`
- Initializes SQLite connection and runs migrations.
- `V1__init.sql` remained stable during MVP0.

#### Exposed table mappings — `app/db/*Table.kt`
- `EventsTable`, `SessionsTable`, `ScenesTable`, `CharactersTable`, `InboxItemsTable`

#### Stores
- **EventStore**
  - `appendEvent(...) -> Long`
- **InboxStore**
  - `addPending(...)`, `listByScene(...)`, `setStatus(...)`, `getById(...)`
- **CharacterStore**
  - `getCharacter(characterId)`
  - `listPcIds(sceneId)` (role == "PC")
- **SceneStore**
  - `getSessionId(sceneId)` (SSOT for publish)

#### Visibility routing — `VisibilityRouter`
- `listVisibleEvents(viewer, sceneId, sinceEventId?, limit)`
- Core invariant: character-facing reads must go through visibility routing.

#### Context building — `ContextBuilder`
Builds `ContextPacket` by:
- validating character belongs to scene
- pulling visible events via `VisibilityRouter` only
- deriving `sceneBrief` from last `DM_FRAME`
- including character bibles
- attaching strict `outputContract`

#### Tick orchestration — `SceneTickService`
- sequentially calls agents for each PC
- builds Candidate list from AgentResponse
- runs Director
- writes 0–2 inbox pending items with ranks

---

### 4.3 Director — `app/director/*`

Turn-taking policy:
- filters inactive candidates:
  - excludes `stay_silent`
  - excludes bids <= 0
- **silenceThreshold:** if best bid below → pause (0 selected)
- **interruptDelta:** optional interrupt only if bid >= primary + delta
- deterministic tie-break: bid DESC then characterId ASC

---

## 5. Agent contract and current state

### 5.1 Core → Agent call
- `POST {AGENT_BASE_URL}/agent/respond`
- Body: `ContextPacket`
- Response: `AgentResponse`

`AGENT_BASE_URL` env var (default `http://127.0.0.1:8001`).

### 5.2 AgentResponse fields
- `observable_text`
- `private_thoughts`
- `ooc_to_dm`
- `plan_intent`
- `bid_to_speak`
- `mode`
- `reason`
- `state_observable` (optional)

### 5.3 Current agent behavior
- Agent is a stub; MVP0 validated pipeline, not intelligence.

---

## 6. Dev DM Console (as-built)

Location: `core/src/main/resources/static/index.html`

Features:
- Seed MVP0
- Tick
- Refresh
- DM Input (type + visibility + character selector + text)
- Inbox pending list with private channels visible to DM
- Publish/Reject buttons
- Events list with:
  - viewer selector (`dm` vs `character:<id>`) for preview
  - extracted `text` if payloadJson contains `{"text":...}`
  - pretty JSON payload for debugging
- Logs panel

UI is dev-only:
- no auth
- no realtime; uses Refresh / auto refresh after actions
- meant to validate core loop quickly

---

## 7. Testing status

### 7.1 Unit tests
Covers:
- EventStore filtering
- VisibilityRouter leakage prevention
- ContextBuilder leakage prevention
- InboxStore add/list/update
- Director decision logic

### 7.2 Manual acceptance (MVP0.5 pipeline run)
Confirmed end-to-end:
- seed → dm post → tick → inbox → publish/reject → viewer preview
- publish-gate: only observable_text becomes canonical
- visibility: dm_only/character/scene behave correctly

---

## 8. Deviations vs original MVP0 staged plan

- Publish endpoint was implemented as a bridge early to validate publish-gate before more UI work.
- DM Console implemented as static HTML/JS served by core (fastest path).
- Several UI QoL improvements added iteratively (pretty payload, text extraction, compact input, viewer preview).

No fundamental architectural reversals occurred.

---

## 9. Critical invariants for MVP1 (do not break)

1. **Publish-gate:** only DM-approved content becomes canonical.
   - MVP0: `POST /inbox/{id}/publish` writes `PC_SAY` with `observable_text` only.
2. **Visibility routing SSOT:** character-facing reads must go through `VisibilityRouter`.
3. **Session linkage SSOT:** never accept sessionId from client for publish; derive via `scene → session`.
4. **Private channels semantics:**
   - `private_thoughts` is character-internal subjective state (not world truth).
   - visibility: DM + self only (self UI in later MVP).
   - never published to canonical events.
5. **Deterministic Director** for debugging and reproducible behavior.

---

## 10. How to run (local dev)

### Agent
```
cd agent
source .venv/bin/activate
uvicorn app.main:app --host 127.0.0.1 --port 8001 --reload
```

### Core
```
cd core
./gradlew run
```

Open: http://localhost:8080/

---

## 11. MVP1 readiness

MVP0 provides stable primitives MVP1 can build on:
- canonical event log + visibility
- DM-gated publication via inbox
- tick orchestration + director
- context packet builder
- minimal operator UI

Safe extensions for MVP1:
- replace stub agent with real model-backed agent
- add structured action publication (e.g., PC_ACTION) while keeping publish-gate
- add scene/character listing endpoints and better selectors
- add realtime streaming (SSE)
- add auth/roles later

---

## Appendix A — Key endpoints (MVP0)

- `POST /seed/mvp0`
- `POST /scenes/{sceneId}/events`
- `GET /scenes/{sceneId}/events?viewer=dm|character:<id>`
- `POST /scenes/{sceneId}/tick`
- `GET /scenes/{sceneId}/inbox?status=pending|rejected|published&limit=N`
- `POST /inbox/{inboxId}/status` body `{"status":"pending|rejected|published"}`
- `POST /inbox/{inboxId}/publish`
- `POST /scenes/{sceneId}/characters/{characterId}/context/build`
- `POST /scenes/{sceneId}/characters/{characterId}/agent/respond`

---

## Appendix B — Glossary

- **Canonical / canon:** world-truth log stored in `events`.
- **Inbox:** DM-only review queue of proposed agent responses (pre-canon).
- **Publish-gate:** DM action that transforms an inbox item into canonical event(s).
- **Viewer:** perspective filter for visibility (DM vs specific character).
- **ContextPacket:** structured prompt payload for an agent (visible event tail + character bible + contract.
