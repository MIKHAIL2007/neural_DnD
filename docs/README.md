# dnd-neural

`dnd-neural` is an experiment in running a tabletop RPG campaign with LLM-driven player characters.

The human user is still the Dungeon Master. The models are not here to replace that role. They are here to play characters: to react, speak, stay quiet, remember what they know, and offer intentions the DM can use.

The aim is a campaign where AI party members feel more consistent and present, while the world still belongs to the DM.

`dnd-neural` treats LLMs as players, not as the game master.

They can imagine, react, hesitate, ask, remember, and propose. They cannot decide what is true.

That boundary is the whole point: give the models room to roleplay, while keeping the campaign grounded in human-authored canon.

## The Idea

The DM describes the world, speaks as NPCs, resolves actions, and decides what becomes true.

The agents play characters inside that world. Each one should only know what their character could plausibly know. They can answer in character, keep private thoughts separate, and tell the DM what they are trying to do.

The system holds that arrangement together. It keeps the event log, routes information by scene and visibility, stores memory, retrieves relevant context, and makes sure agent output stays a proposal until the DM accepts it.

The target is not "a chatbot runs D&D." The target is closer to: a DM-led game with responsive AI players who remember the campaign without taking control of it.

## Where The Project Is Now

The current prototype can run the core loop locally:

- the DM describes a scene;
- agents produce candidate responses;
- those responses go into a DM inbox;
- the DM publishes or rejects them;
- only published output becomes part of the canonical event log.

It also supports more than a single shared scene. Characters can be split across scenes, moved between them, and given different visible context. The system can keep memory across that movement, retrieve relevant facts before a response, and refresh memory in the background without blocking play.

There is also a development DM Console for inspecting scenes, events, inbox items, memory, retrieval, and character movement. It is a working tool for testing the architecture, not a polished product UI.

In plain terms: the project can now demonstrate DM-controlled canon, split-party context, basic long-term recall, and memory-aware agent responses.

## The Rules That Matter Most

Agents do not directly decide what is true.

They can propose speech, actions, intentions, and reactions. The DM decides what enters the event log.

The current scene description and recent visible events are the strongest context.

Memory is useful, but it is not allowed to overrule what the DM just established.

Visibility is a core safety boundary.

A character should not receive DM-only notes, another character's private knowledge, or events from a scene they could not observe.

Memory exists to support continuity. It helps a character remember names, places, recent experiences, and important facts.

It does not become canon by itself.

If memory generation, summarization, or retrieval fails, the game should keep going with recent visible context.

Those systems are there to make play better, not to become a fragile requirement for every turn.

## What "Working" Means Right Now

The current system is doing its job when:

- the DM can run a scene from description to agent response to publish;
- agent speech becomes canon only after DM approval;
- characters in different scenes do not see each other's scene context;
- characters can move between scenes without feeling like they forgot everything;
- agents can recall important information they previously learned;
- memory does not leak secret or private knowledge;
- responses treat the current scene as more important than remembered context;
- memory failures do not stop the runtime;
- the DM has enough visibility into the system to debug what happened.

The exact implementation can change. These behaviors are the real target.

## What This Already Makes Possible

The prototype is now useful for exploring:

- AI party members with different knowledge;
- split-party scenes;
- DM-controlled pacing;
- memory-aware roleplay;
- safer prompt construction around visibility;
- longer campaign context without dumping every old event into every prompt.

It is still a development build, but it is past the "single chat window" stage. The main shape of the campaign loop is there.

## What Is Still Missing

The project is not production-ready yet.

Some major gaps remain:

- no real authentication or player accounts;
- no polished player-facing interface;
- no full combat system;
- no complete dice/check/action-resolution layer;
- limited character-sheet and personality support;
- simple visibility rules;
- limited audit/history tools for memory;
- retrieval quality still needs more real playtesting;
- long-form campaign validation needs to be captured more systematically.

These are not failures of the current stage. They are the next set of problems.

## Where It Should Grow

The next big step is making this feel less like a technical prototype and more like a usable campaign tool.

The most valuable directions are:

- better DM authoring tools, so the DM can describe intent without writing every event by hand;
- structured action attempts and DM adjudication;
- richer canonical event types for actions, consequences, and visible state;
- better dialogue direction for group reactions, interruptions, pauses, and multi-character moments;
- deeper character identity through character bibles, personality, and background;
- DM-approved character growth over time;
- stronger visibility and permission modeling;
- better tools for inspecting and correcting memory;
- better retrieval, possibly with embeddings if simpler methods are not enough;
- session or chapter-level campaign memory;
- repeatable playtests for long-horizon recall and split-party safety.

The long-term direction is simple: reduce the DM's bookkeeping, preserve the DM's authority, and make AI characters feel more situated, consistent, and alive at the table.

