# dnd-neural — MVP1 Current State Specification (as-built)

**Date:** 2026-03-13  
**Scope:** This document describes the **as-built** state of **MVP1** in the `dnd-neural` monorepo.  
**Goal:** Capture what MVP1 actually shipped so future work can move into **MVP2** without losing architectural invariants.

## 0. Executive summary

MVP1 extends MVP0 from a single-scene DM-gated loop into a **multi-scene, memory-aware, real-LLM-backed** system.

What is now true in the codebase:

1. A single session can contain **multiple active scenes**.
2. Characters belong to exactly one current scene and may be **moved between scenes** within the same session.
3. **Visibility routing** remains the core safety mechanism for character-facing runtime context.
4. Agent runtime is no longer stub-only: the agent service supports a **real OpenAI-backed LLM path**.
5. Memory is no longer just “recent events”:
    - short-term = visible canonical event tail
    - mid-term = viewer-scoped scene summary
    - long-term = viewer-scoped session facts + retrieval
    - extra portable layer = character-scoped carry memory
6. These memory layers are integrated into runtime prompting while preserving the invariant that **canonical truth remains only in the DM-controlled event log**.
7. Derived memory layers now have **best-effort auto-refresh** after canonical progression, without becoming a blocking dependency.

Bottom line:
- MVP1 is **functionally complete** as “split party + stable memory on top of DM-gated canon”.
- Remaining gaps are mostly **documentation/process gaps** and some **dev-boundary technical debt**, not missing core capabilities.

## 1. MVP1 readiness vs acceptance

### 1.1 Feature-scope verdict

Feature-wise, MVP1 can be treated as **done**.

The shipped system covers:
- multi-scene / split-party infrastructure
- membership validation on runtime-sensitive paths
- real LLM integration
- summaries
- facts store
- lexical + LLM-assisted retrieval
- context integration
- carry memory as an additional portable memory layer
- fail-open behavior for derived memory layers in runtime-adjacent flows

### 1.2 Acceptance status against `MVP1 Scope & Acceptance`

Status by criterion:

- **Split party корректен**  
  Substantially satisfied. Runtime paths validate scene membership; visibility routing and scene-participant moves are implemented and covered by tests.

- **Memory layering exists and is integrated into runtime**  
  Satisfied. `ContextPacket` now carries `midSummary`, `carryMemory`, and `facts`; runtime respond path narrows facts through retrieval.

- **Retrieval / summaries / facts do not violate visibility in runtime design**  
  Satisfied in core runtime logic and generation/validation pipeline. Covered by negative tests.

- **Safe degradation for derived memory layers**  
  Satisfied for summaries, facts generation/retrieval, and carry-memory generation: failures degrade to short-term or skip refresh instead of breaking canonical progression.

- **Real provider integrated**  
  Satisfied. Agent supports a real OpenAI-backed path in addition to stub/noop mode.

- **30–60 minute real-provider recall proof**  
  Not strictly proven by repo artifacts alone. The implementation supports it, but the repository does not contain a committed long-form playtest report/log that objectively closes this criterion.

### 1.3 Deliverables status

Code deliverables are present.  
Planned documentation deliverables are only partially present.

Present:
- MVP1 scope/acceptance doc
- MVP1 staged implementation roadmap
- memory-model doc
- agent response field semantics doc
- DB migrations
- tests

Missing as standalone planned files:
- `mvp1_llm_provider_integration_spec_v0_1.md`
- `mvp1_summaries_spec_v0_1.md`
- `mvp1_facts_and_retrieval_spec_v0_1.md`
- explicit standalone multi-scene model spec / DM Console MVP1 spec

Conclusion:
- **Code milestone:** done
- **Strict doc package:** not fully complete
- **Operational proof of long real-provider playtest:** not committed as an artifact

## 2. Monorepo layout (current)

```text
dnd-neural/
  core/                                   # Kotlin/Ktor canonical engine + DB + dev DM Console
    build.gradle.kts
    src/main/kotlin/app/
      Main.kt                             # All HTTP routes, publish-gate, generation endpoints, dev API
      Db.kt
      agents/
        AgentClient.kt                    # Core -> agent HTTP client
      db/
        SessionsTable.kt
        ScenesTable.kt
        CharactersTable.kt
        EventsTable.kt
        InboxItemsTable.kt
        SummariesTable.kt                 # NEW in MVP1
        FactsTable.kt                     # NEW in MVP1
        CarryMemoriesTable.kt             # NEW in MVP1
      model/
        Event.kt
        Viewer.kt
        AgentResponse.kt
        ContextPacket.kt                  # Expanded in MVP1 memory-wise
        CreateSceneRequest.kt             # NEW in MVP1
        CreateSceneResponse.kt            # NEW in MVP1
        MoveCharacterRequest.kt           # NEW in MVP1
        MoveCharacterResponse.kt          # NEW in MVP1
        SceneParticipantsResponse.kt      # NEW in MVP1
        SessionScenesResponse.kt          # NEW in MVP1
        SummaryDtos.kt                    # NEW in MVP1
        FactDtos.kt                       # NEW in MVP1
        CarryMemoryDtos.kt                # NEW in MVP1
        AgentSummaryDtos.kt               # NEW in MVP1
        AgentFactGenerateDtos.kt          # NEW in MVP1
        AgentFactRetrieveDtos.kt          # NEW in MVP1
        AgentCarryMemoryDtos.kt           # NEW in MVP1
      store/
        EventStore.kt
        InboxStore.kt
        SceneStore.kt                     # NEW in MVP1 multi-scene support
        CharacterStore.kt                 # Expanded in MVP1
        VisibilityRouter.kt               # MVP1 split-party semantics
        ContextBuilder.kt                 # Expanded with memory layers
        SummariesStore.kt                 # NEW in MVP1
        SummaryGenerationService.kt       # NEW in MVP1
        MidSummaryAutoRefreshService.kt   # QoL extension within MVP1 tail
        FactsStore.kt                     # NEW in MVP1
        FactsGenerationService.kt         # NEW in MVP1
        FactsRetrievalService.kt          # NEW in MVP1
        FactsLlmRetrievalService.kt       # NEW in MVP1
        RuntimeFactsForRespondService.kt  # NEW in MVP1
        AutoFactsRefreshService.kt        # QoL extension within MVP1 tail
        CarryMemoryStore.kt               # NEW in MVP1 extension
        CarryMemoryGenerationService.kt   # NEW in MVP1 extension
        CarryMemorySnapshotOnMoveService.kt
        CarryMemoryValidationService.kt
        SeedService.kt
      director/
        Director.kt
        DirectorModels.kt
      tick/
        SceneTickService.kt
        TickDtos.kt
    src/main/resources/
      db/migration/
        V1__init.sql
        V2__mvp1_indexes.sql
        V3__mvp1_summaries.sql
        V4__mvp1_facts.sql
        V5__mvp1_fact_tags.sql
        V6__mvp1_facts_session_scope.sql
        V7__mvp1_carry_memories.sql
      static/index.html                   # Expanded DM Console for multi-scene + memory tools

  agent/                                  # Python/FastAPI LLM runtime
    app/
      main.py                             # Agent endpoints
      llm_client.py                       # OpenAI-backed generation/retrieval/summarization logic
      config.py
      models.py
    tests/
      test_llm_client.py
    requirements.txt
    README.md

  docs/
    dnd_neural_global_spec_v0_3.md
    mvp0_as_built_spec.md
    mvp1_scope_and_acceptance_v0_1.md
    mvp1_implementation_spec_staged_v0_2.md
    memory_model_mvp1x.md
    agentresponse_fields_spec_mvp1_2.md
    mvp0_tech_debt_and_assumptions.md
```

### Changes vs MVP0

Compared to MVP0, MVP1 adds:

- multi-scene route surface and scene/participant DTOs
- new storage tables for summaries, facts, and carry memory
- new services for summary generation, facts generation/retrieval, and carry handoff
- runtime retrieval enrichment before actual `respond`
- real-provider capable agent runtime
- DM Console sections for scenes, participants, move, summaries, facts, retrieval, carry memory
- more extensive migrations and regression tests

## 3. Data model (DB) — conceptual

MVP1 keeps MVP0 canonical primitives and adds viewer-scoped memory tables.

### 3.1 Canonical entities retained from MVP0

- **sessions**
- **scenes**
- **characters**
- **events** (append-only canon)
- **inbox_items** (DM-only publish gate queue)

These remain the base world-state primitives.

### 3.2 Events remain canonical truth

`events` still store:
- `session_id`
- `scene_id`
- `type`
- `actor_id`
- `payload_json`
- `visibility`

Important invariant:
- memory tables are **derived**
- only `events` are canonical world truth

### 3.3 Summaries (mid-term memory)

Table: `summaries`

Current semantics:
- **scene-scoped**
- **viewer-scoped**
- keyed by `(scene_id, viewer_key, kind)`

Fields:
- `scene_id`
- `viewer_key`
- `kind`
- `content`
- `from_event_id`
- `to_event_id`
- `updated_at`

This is a **working scene memory layer**, not long-term memory.

### 3.4 Facts (long-term memory)

Table: `facts`

Current semantics:
- **viewer-scoped**
- **session-scoped**
- identity key = `(session_id, viewer_key, kind, fact_key)`

Fields:
- `session_id`
- `scene_id` as origin / last-update metadata
- `viewer_key`
- `kind`
- `fact_key`
- `fact_text`
- `source_event_id`
- `confidence`
- `tags`
- `updated_at`

This matches the intended role of portable durable memory.

### 3.5 Carry memories (portable recent memory)

Table: `carry_memories`

Current semantics:
- **character-scoped**
- **session-scoped**
- unique key = `(session_id, character_id)`

Fields:
- `session_id`
- `character_id`
- `origin_scene_id`
- `content`
- `from_event_id`
- `to_event_id`
- `updated_at`

This is the rolling “what I bring with me” layer.

### 3.6 New indexes added in MVP1

MVP1 also adds supporting indexes for:
- scene event reads
- session → scenes reads
- scene participant reads
- visibility/event reads
- summaries lookup
- facts by scene/viewer/source-event/session
- carry memory lookup

### 3.7 Key schema delta from MVP0

MVP0 had only:
- sessions
- scenes
- characters
- events
- inbox_items

MVP1 adds:
- `summaries`
- `facts`
- `carry_memories`
- facts migration from scene-scoped identity to **session-scoped identity**

## 4. Major systems implemented in MVP1

### 4.1 Multi-scene core (MVP1.1)

**Why:** support split party and scene-local runtime context.  
**Maps to:** Global Spec §6 (visibility/context), MVP1.1 staged roadmap.

Implemented:
- session scene list and scene creation
- scene participants listing
- character move between scenes
- “cannot move across sessions” validation
- membership validation on runtime-sensitive character paths
- `party = current-scene party`

What this unlocks:
- two or more active scenes in one session
- scene-local ticks, inboxes, events, and context building

### 4.2 Real LLM integration (MVP1.2)

**Why:** memory features cannot be meaningfully evaluated on a pure stub agent.  
**Maps to:** Global Spec §7 agent contract, MVP1.2 staged roadmap.

Implemented:
- FastAPI agent service with OpenAI-backed live mode
- stub/noop mode when provider is disabled
- strict JSON schema expectations for:
    - agent respond
    - summary generation
    - fact generation
    - fact retrieval
    - carry memory generation
- timeout/retry/error handling in the LLM client
- unit tests for prompt and validator logic

Important as-built nuance:
- live mode is real-provider capable
- if live provider fails during respond, core does not automatically degrade to a stub response; this remains operational debt rather than a missing integration

### 4.3 Multi-scene DM Console (MVP1.3)

**Why:** operator usability for split-party debugging and manual control.  
**Maps to:** MVP1.3 staged roadmap.

Implemented in dev UI:
- active scene switcher
- scene overview stats
- scene participant panel
- character move control
- per-scene inbox and events
- summaries panel
- facts panel
- lexical retrieval panel
- LLM retrieval panel
- carry-memory panel

This is now the practical operator surface for MVP1.

### 4.4 Mid-term memory: summaries (MVP1.4)

**Why:** compress long scene history without replacing canon.  
**Maps to:** Global Spec §5 mid-term memory, MVP1.4 staged roadmap.

Implemented:
- `summaries` table and store
- manual read/write API
- LLM generation API
- summary request builder grounded only in viewer-visible events
- `midSummary` injection into `ContextPacket`
- viewer-scoped scene-local summary storage
- best-effort post-canonical auto-refresh

As-built choice:
- shipped **scene summaries only**
- no session-summary layer was added

### 4.5 Long-term memory: facts + retrieval (MVP1.5)

**Why:** provide durable, portable memory across scenes.  
**Maps to:** Global Spec §5 long-term memory, §6.3.4 retrieval safety, MVP1.5 staged roadmap.

Implemented:
- `facts` table and session-scoped identity
- manual fact upsert/read API
- lexical retrieval endpoint
- LLM-assisted fact retrieval endpoint
- LLM fact generation endpoint
- grounding/validation against visible `source_event_id`
- runtime retrieval path that selects a subset of facts before actual respond/tick
- best-effort post-canonical auto-refresh

Important as-built nuance:
- facts are portable across scenes because their scope key is session + viewer
- `scene_id` is preserved as metadata, not identity

### 4.6 Carry memory (MVP1 extension beyond original staged plan)

**Why:** bridge the gap between portable long-term facts and scene-local summary.  
**Maps to:** intent of Global Spec §5 memory layering; explicitly formalized later in `memory_model_mvp1x.md`.

Implemented:
- `carry_memories` table and store
- manual carry read/write
- LLM carry generation for a character in a scene
- automatic snapshot-on-move hook before leaving a scene
- `carryMemory` field in runtime context

This is the biggest practical extension beyond the original MVP1 staged plan.

### 4.7 ContextBuilder vNext + runtime retrieval (MVP1.6)

**Why:** move from “recent events only” to layered runtime prompting.  
**Maps to:** Global Spec §6.3 context assembly, MVP1.6 staged roadmap.

Implemented:
- `sceneBrief` from latest visible `DM_FRAME`
- visible canonical events tail
- viewer-scoped `midSummary`
- character/session-scoped `carryMemory`
- viewer/session-scoped `facts`
- strict output contract reminding that DM/canon is the source of truth
- runtime narrowing of facts through `RuntimeFactsForRespondService`

As-built nuance:
- `POST /context/build` exposes the assembled base context
- actual respond/tick runtime further enriches / narrows facts before the LLM sees them

### 4.8 QoL auto-refresh added inside MVP1 tail

**Why:** reduce manual maintenance of derived memory layers without making them runtime blockers.  
**Maps to:** not part of the original staged MVP1 plan; a pragmatic tail extension.

Implemented:
- `MidSummaryAutoRefreshService`
- `AutoFactsRefreshService`

Behavior:
- refreshes happen only after **canonical progression**
- summaries refresh after append, publish, and a no-op-safe tick guard
- facts refresh after append and publish only
- failures log warnings and do not break gameplay/canonical flow

## 5. What was implemented in MVP1 that is easy to forget

These are real MVP1 outcomes that are easy to omit in a high-level recap:

- **Carry memory** exists as a fourth practical runtime layer, not just as a thought experiment.
- **Carry snapshot on move** is automatic and best-effort.
- Facts retrieval shipped in **two forms**:
    - lexical retrieval
    - LLM-assisted selection/reranking
- Runtime uses **retrieved facts**, not just “all facts”.
- Summaries and facts now have **best-effort auto-refresh** after canonical progression.
- Agent prompting explicitly encodes a **truth hierarchy**:
  canon first, memory layers secondary/supportive only.
- Facts were corrected from scene-scoped identity to **session-scoped identity** through migration.
- DM Console became a serious MVP1 operator tool, not just an MVP0 debug form.
- `state_observable` semantics were elaborated in MVP1 docs/prompting, but the current publish path still canonicalizes only `observable_text`.

## 6. Differences vs original MVP1 plan

MVP1 as built differs from the original staged plan in a few important ways.

### 6.1 Additions beyond plan

- **Carry memory** was added even though the original MVP1 staged roadmap did not describe it as a first-class stored layer.
- **Auto-refresh for summaries and facts** was added later as QoL behavior.
- Agent prompting grew a stronger **truth-hierarchy contract** than the early roadmap spelled out.

### 6.2 Simplifications vs plan

- Original MVP1.4 concept mentioned **scene/session summaries**; the shipped system implements **scene summaries only**.
- Retrieval shipped without embeddings, which is allowed by policy, but means MVP1 remains on the simpler retrieval path.
- Some planned standalone spec docs were never created as separate files.

### 6.3 As-built practical choices

- Facts retrieval is split into a simple lexical API and an LLM-assisted API.
- Carry memory is updated mainly through **scene-exit handoff** and manual/generation paths rather than a more complex generalized policy engine.
- Publish still writes canonical `PC_SAY` from `observable_text` only.

## 7. Critical invariants for MVP2 (do not break)

1. **Canon remains DM-gated.**  
   Agents and memory systems never write canonical world truth directly.

2. **Visibility routing remains SSOT.**  
   Character-facing runtime context must continue to be built only from data the viewer is allowed to know.

3. **Session linkage remains SSOT.**  
   Cross-scene and publish-sensitive operations must derive `session_id` from scene linkage, not trust client input.

4. **Memory remains derived, never canonical.**  
   `midSummary`, `facts`, and `carryMemory` support reasoning but must never override current visible canon.

5. **Memory stays viewer-scoped.**  
   No DM-only or other-character knowledge may leak through summary, facts, retrieval, or carry memory.

6. **Portable memory must remain distilled, not raw.**  
   Cross-scene continuity must continue to use facts/carry memory, not old raw event logs copied into new scenes.

7. **Scene-local context remains scene-local.**  
   `sceneBrief` and visible event tail must remain anchored to the current scene only.

8. **Derived-memory failure must stay fail-open.**  
   Summary/facts/carry refresh or retrieval failures must not become blocking dependencies for canonical progression.

9. **`party` semantics stay explicit.**  
   Current invariant is `party = current-scene party`. Do not silently expand it to session-wide party.

10. **Prompt contract must preserve DM truth hierarchy.**  
    Memory may assist, but current visible DM-provided context remains the highest-priority truth.

## 8. What should be expanded next in MVP2

MVP2 should build on MVP1 rather than re-open it.

Recommended next-step expansion areas:

1. **Action resolution / mechanics layer**
- structured action attempts
- DM arbitration/results
- clearer difference between attempted action, visible telegraph, and resolved outcome

2. **Canonical publish model evolution**
- possibly richer canonical event types than `PC_SAY`
- explicit handling for visible non-verbal/action results
- only if it preserves DM publish-gate

3. **Tighter boundary validation**
- remove trust in viewer strings on dev/read endpoints
- unify membership validation for all character-facing HTTP routes

4. **Memory governance**
- add audit/history/versioning for summaries/facts/carry if needed
- possibly session-level or chapter-level summaries later
- better refresh policies once mechanics create more structured state transitions

5. **Retrieval quality**
- improve ranking
- evaluate whether embeddings/vector retrieval are actually needed after MVP2 gameplay shape becomes clearer

6. **Operational evidence**
- capture a repeatable real-LLM playtest / soak scenario to formally close the long-horizon recall acceptance proof

## 9. MVP1 assumptions and technical debt

These are the main as-built shortcuts / debts still visible after MVP1.

### 9.1 Dev-boundary trust

Several read/write endpoints still trust `viewer` strings at the HTTP boundary because the system is still dev-oriented and unauthenticated.
This is acceptable for current local/dev usage, but not a production-safe boundary.

### 9.2 Visibility model is still simple

Visibility remains string-tag based:
- `scene:<sceneId>`
- `character:<id>`
- `party`
- `dm_only`

There is still no richer ACL/composite visibility model.

### 9.3 No auth / roles

DM Console and APIs remain dev-only and unauthenticated.
The system depends on trusted operator usage.

### 9.4 Summary model is scene-only

There is no separate session-summary or chapter-summary layer.
That was simplified away in the as-built MVP1 implementation.

### 9.5 Memory stores are latest-state stores

- summaries overwrite by `(scene, viewer, kind)`
- facts upsert by `(session, viewer, kind, fact_key)`
- carry memory upserts by `(session, character)`

There is no history/audit trail yet.

### 9.6 Main live-agent fallback is not automatic

Derived memory layers are fail-open, but if the main live LLM respond path errors in live mode, the request fails rather than transparently switching to a stub response.

### 9.7 `state_observable` is still non-canonical in practice

Prompt/docs discuss it, but current publish path still writes only `observable_text` into canonical `PC_SAY`.

### 9.8 SQLite / single-node assumption remains

This is still a local/dev-friendly architecture, not a horizontally-scaled runtime.

### 9.9 Real-provider acceptance proof is not stored as an artifact

The repository shows capability, tests, and implementation, but not a committed long-form operator/playtest artifact proving recall over an extended real-provider run.

## 10. Testing status

### 10.1 Automated status

Current checks pass:

- `./gradlew test`
- `python3 -m unittest agent.tests.test_llm_client`

### 10.2 What is covered well

Core tests cover:
- visibility routing
- split-party scene membership / move behavior
- summary generation request scoping
- facts generation and retrieval safety
- context building with memory layers
- runtime fail-open facts retrieval
- carry memory generation/store/snapshot behavior
- auto-refresh behavior for summaries and facts

Agent tests cover:
- prompt construction
- memory block inclusion
- truth-hierarchy prompt text
- summary/facts/carry validator behavior

### 10.3 What is not fully proven by committed tests/docs

Not objectively closed by committed repo artifacts:
- a long-form real-provider playtest proving stable recall over 30–60 minutes
- full standalone planned MVP1 spec-doc package

## Appendix A — Key endpoints (MVP1)

Multi-scene / operator:
- `GET /sessions/{sessionId}/scenes`
- `POST /sessions/{sessionId}/scenes`
- `GET /scenes/{sceneId}/participants`
- `POST /characters/{characterId}/move`

Canonical / runtime:
- `POST /scenes/{sceneId}/events`
- `GET /scenes/{sceneId}/events?viewer=...`
- `POST /scenes/{sceneId}/tick`
- `GET /scenes/{sceneId}/inbox`
- `POST /inbox/{inboxId}/status`
- `POST /inbox/{inboxId}/publish`

Context / agent:
- `POST /scenes/{sceneId}/characters/{characterId}/context/build`
- `POST /scenes/{sceneId}/characters/{characterId}/agent/respond`

Summaries:
- `GET /scenes/{sceneId}/summaries`
- `POST /scenes/{sceneId}/summaries`
- `POST /scenes/{sceneId}/summaries/generate`

Facts:
- `GET /scenes/{sceneId}/facts`
- `POST /scenes/{sceneId}/facts`
- `GET /scenes/{sceneId}/facts/retrieve`
- `POST /scenes/{sceneId}/facts/retrieve_llm`
- `POST /scenes/{sceneId}/facts/generate`

Carry memory:
- `GET /characters/{characterId}/carry_memory`
- `POST /characters/{characterId}/carry_memory`
- `POST /scenes/{sceneId}/characters/{characterId}/carry_memory/generate`

## Appendix B — Short glossary

- **Canon / canonical truth:** append-only `events` log under DM control.
- **Publish-gate:** DM action that turns an inbox proposal into canonical event(s).
- **Viewer:** `dm` or `character:<id>`.
- **Mid summary:** scene-local compressed working memory.
- **Facts:** durable viewer/session-scoped knowledge.
- **Carry memory:** portable recent memory a character brings between scenes.
- **Runtime retrieval:** step that selects a relevant subset of stored facts before LLM respond.
- **Derived memory:** any non-canonical memory layer computed from already-allowed data.
