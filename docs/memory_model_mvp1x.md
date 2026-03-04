# Memory Model (MVP1.x): Three-Layer Memory

## 1. Purpose
Character memory should not be implemented as an ever-growing raw event log.  
Raw events are still needed as canon and short-term context, but stable LLM behavior requires dedicated memory layers.

In MVP1.x, memory is split into **3 layers** because each solves a different problem:

1. **Long-Term Facts**
- stable knowledge of the character or DM
- portable across scenes
- long-lived

2. **Scene Mid Summary**
- compressed working summary of one specific scene
- helps preserve context within a long scene
- not portable by default

3. **Carry-Over Recent Memory**
- short portable “recent memory”
- bridge between scenes
- preserves continuity without carrying the full raw event log

---

## 2. Global Principles (SSOT / Safety)

### 2.1 Viewer Isolation
All memory layers must be **viewer-scoped**:
- `dm`
- `character:<id>`

No memory layer may leak:
- DM-only knowledge into character memory
- private knowledge of one character into another character's memory

### 2.2 Raw Events Remain Canon
Memory layers:
- do not write `events`
- are not canonical world truth
- do not replace the publish-gate

Canon remains in the `events` log only, under DM control.

### 2.3 Memory Is a Derived Layer
Any memory is a derived layer built from already permitted data:
- visible events
- explicit DM delivery
- allowed mechanics/results
- manual DM edits

### 2.4 Do Not Carry the Raw Event Log Across Scenes
Cross-scene memory should not be implemented by simply mixing old scene events into the new scene context.

That creates:
- noise
- token bloat
- blurred scene boundaries
- harder visibility control

What moves across scenes should be **distilled knowledge**, not raw history.

---

## 3. Layer 1: Long-Term Facts

### 3.1 Purpose
`Facts` are the **long-term memory** of the character (or DM) about important, stable information.

This includes knowledge such as:
- who an NPC is
- what a place is
- what world rule/restriction applies
- what rumor or quest hook is already known
- what stable relationships or obligations exist

### 3.2 What Belongs in Facts
Store only **long-lived, useful, reusable** facts.

Good examples:
- `npc:innkeeper` -> "Branna is the innkeeper."
- `rumor:captain_debt` -> "Branna said the captain owes her money."
- `location:temple` -> "The temple is dedicated to the Sun God."
- `other:curfew` -> "There is a curfew at sundown in this town."

Bad examples:
- "The tavern is quiet."
- "The room smells smoky."
- "There are many people here."
- "The light is dim."

Those are scene flavor, not long-term memory.

### 3.3 Scope
Implemented semantics:
- **viewer-scoped**
- **portable across scenes**
- **session-scoped** (to avoid cross-campaign leakage)

Current key:
- `(session_id, viewer_key, kind, fact_key)`

`scene_id` may still be stored as origin / last-update scene for transparency and debugging, but it is not part of the fact identity key.

### 3.4 Structure
A fact should be:
- atomic
- short
- stable
- preferably grounded in a source

Typical fields:
- `fact_key`
- `fact_text`
- `source_event_id` (if any)
- `confidence` (if any)
- `tags` (`npc`, `location`, `quest`, `rumor`, `pc`, `faction`, `religion`, `other`)
- `updated_at`

### 3.5 Update Behavior
Facts may be updated by:
- manual DM writes
- LLM generation
- LLM retrieval/ranking
- upsert by `fact_key`

If a new fact is really a refinement of an existing one, the system should:
- **reuse the same `fact_key`**
- update `fact_text`
- avoid creating near-duplicate entries

### 3.6 Role in Agent Context
Facts should be delivered into context as **portable memory**:
- independent of the current scene
- representing "what this viewer already knows overall"

This is the main mechanism that prevents the character from "forgetting everything" when changing scenes.

---

## 4. Layer 2: Scene Mid Summary

### 4.1 Purpose
`Scene Mid Summary` is a **compressed working summary of one specific scene**.

It exists to:
- keep long scenes from exploding in token size
- let the LLM quickly understand "what has been happening here recently"
- avoid relying only on a long `visible_events_tail`

### 4.2 What It Is Not
Scene Mid Summary is:
- not canon
- not long-term memory
- not portable cross-scene memory
- not a replacement for raw events

It is **scene-local working summary**.

### 4.3 Scope
`Scene Mid Summary` should remain:
- **scene-scoped**
- **viewer-scoped**

Key:
- `(scene_id, viewer_key, kind)`

This matters because summary should answer:
- "what has been happening in this scene?"

Not:
- "what does this character know across the whole campaign?"

### 4.4 What It Should Contain
A scene summary should include:
- recent trajectory of the scene
- key visible/public developments
- current narrative state
- compressed sequence of meaningful actions and speech

It should not primarily try to be:
- the long-term fact store
- a cross-scene memory layer
- an encyclopedia

### 4.5 Role in Agent Context
Scene Mid Summary should be used as:
- **compression of the current scene**
- a bridge between the long scene history and the short-term event tail

Recommended role split:
- raw `visible_events_tail` = short-term detail
- `mid_summary` = mid-term compressed context

They are complementary, not interchangeable.

### 4.6 Why Summary Is Still Needed If Events Exist
Because:
- `events` are exact but noisy
- `mid_summary` is compact and easier for the LLM to reason over

In practice, the LLM works best when it gets:
1. a compressed picture of the scene
2. plus a small tail of recent raw events

Not only a long raw log.

---

## 5. Layer 3: Carry-Over Recent Memory

### 5.1 Purpose
`Carry-Over Recent Memory` is **portable short-term memory of recent experience**, which the character carries from one scene into the next.

It is not:
- long-term encyclopedic knowledge (`Facts`)
- local scene summary (`Scene Mid Summary`)

It answers:
- "what is still fresh in this character's mind as they move into the next scene?"

### 5.2 Why This Layer Is Needed
Without this layer, when the character changes scenes:
- raw events from the old scene disappear from context
- the old scene's summary does not travel with the character
- long-term facts are too atomic and dry to preserve recent continuity

That produces the feeling:
- "the character suddenly forgot everything"

Carry-over memory exists to fix that specific problem.

### 5.3 What Goes Into It
This layer should contain:
- a short digest of recent important experiences
- what the character is plausibly still carrying in mind right now
- recent narrative context that matters in the near term

Examples:
- "I just left the tavern after a tense exchange with Branna about the captain's debt."
- "I recently learned that Branna claims the captain owes her money."
- "The town curfew is immediately relevant and worth keeping in mind."

### 5.4 What Does Not Belong Here
It should not become:
- a second long-term fact store
- a second scene summary
- a long narrative log

It should be:
- short
- portable
- size-limited
- rolling / replaceable over time

### 5.5 Scope
Target semantics:
- **viewer-scoped**
- **portable across scenes**
- ideally **session-scoped**

Key:
- `(session_id, viewer_key, kind)`

This is memory of the viewer, not of the scene.

### 5.6 Lifetime
Carry-over memory should be:
- shorter-lived than `Facts`
- more portable than `Scene Mid Summary`

In practice:
- it updates over time
- it may be replaced by newer recent memory
- it is not meant to store the entire campaign

### 5.7 How It Can Be Updated
Reasonable strategies:
1. manual dev trigger
2. update on scene exit
3. update after major published events
4. periodic LLM compression of recent context

For MVP, the cleanest option is:
- **scene exit handoff** or explicit manual/dev trigger

### 5.8 Role in Agent Context
Carry-over memory should enter the next scene context as:
- "what I just brought with me from the recent past"

So the new-scene context should contain:
1. current scene context
2. local scene summary
3. long-term facts
4. carry-over recent memory

That creates continuity between scenes without dragging raw old events across boundaries.

---

## 6. How the 3 Layers Work Together

### 6.1 Layer Roles
- **Facts** = what I know in general
- **Scene Mid Summary** = what has been happening here
- **Carry-Over Recent Memory** = what I just brought with me

### 6.2 Do Not Collapse Their Roles
One layer should not be forced to do everything.

Wrong:
- store everything only as facts
- use one giant summary blob for all memory

Right:
- separate durable knowledge, local scene compression, and portable recent continuity

### 6.3 Recommended Reasoning Priority
For LLM reasoning, a practical order is:

1. `Facts`
- stable anchors

2. `Carry-Over Recent Memory`
- portable recent continuity

3. `Scene Mid Summary`
- local compressed scene memory

4. `visible_events_tail`
- freshest short-term details

---

## 7. Minimal MVP Rollout Path

### 7.1 Best First Step
The highest-value, lowest-risk first step is:
- make `Facts` portable

That immediately gives the character stable knowledge across scenes.

### 7.2 What Can Stay As-Is
`Scene Mid Summary` should remain:
- scene-scoped
- viewer-scoped

It already matches its intended role.

### 7.3 What Comes Next
Next step:
- add `Carry-Over Recent Memory` as a separate layer
- do not merge it into either facts or scene summary

### 7.4 What Not To Do
Do not solve cross-scene continuity by:
- copying old scene events directly into new scene context

That creates:
- noise
- blurred scene boundaries
- harder leakage control

---

## 8. Practical Short Definitions

### 8.1 Long-Term Facts
- viewer-scoped
- portable across scenes
- durable
- atomic, stable, reusable
- used for campaign-long character knowledge

### 8.2 Scene Mid Summary
- scene-scoped + viewer-scoped
- compressed memory of the current scene
- used to summarize long in-scene context
- not portable by default

### 8.3 Carry-Over Recent Memory
- viewer-scoped
- portable across scenes
- short-lived / rolling
- used to preserve recent continuity between scenes
- not a full fact store and not a raw event log

---

## 9. Recommended Invariant
**A character should not carry raw old scene events into a new scene, but should carry distilled knowledge and recent continuity through dedicated memory layers.**
