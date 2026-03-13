# MVP1 Summaries Spec (runtime contract, as-built)

## 1. Purpose

Эта заметка описывает runtime-контракт слоя `midSummary` в текущем коде MVP1.

Здесь зафиксировано:
- как summary генерируется
- как summary ключуется и хранится
- как summary используется в runtime context
- как работает auto-refresh
- какие у summary есть ограничения по authority

Это не документ про "зачем summaries вообще нужны".  
Это именно шпаргалка по текущему поведению системы.

## 2. Summary contract in one sentence

`midSummary` — это viewer-scoped, scene-scoped, derived memory layer, который строится только из visible canon и подмешивается в runtime context как advisory compression layer.

## 3. Scope and identity

### 3.1 Scope

Summary привязан к:
- `sceneId`
- `viewerKey`
- `kind`

Текущая практическая область действия:
- scene-local
- viewer-isolated
- latest-state only

### 3.2 Identity

Текущий store ведёт себя как "один актуальный summary snapshot" на ключ:
- `(sceneId, viewerKey, kind)`

То есть summary в MVP1:
- не является историей summary-слоёв
- не является session-wide memory
- не является chapter memory

## 4. Authority model

### 4.1 Что является source of truth

Для summary source of truth всегда остаётся:
- `sceneBrief`
- visible canonical events текущей сцены для конкретного viewer

### 4.2 Чего summary делать не может

Summary не может:
- заменить canonical visible events
- переопределить `sceneBrief`
- занести знания вне viewer visibility
- стать самостоятельным "истинным" описанием мира

Runtime truth hierarchy остаётся такой:
1. visible canon
2. scene brief / current frame
3. `midSummary`

## 5. Generation contract

### 5.1 Кто собирает input

Input для summarization всегда собирает `core`, не `agent`.

Практически это значит:
- provider не выбирает events сам
- provider не решает visibility сам
- provider не читает raw DB сам

### 5.2 Что входит в generation input

В generation input входят только viewer-visible scene-local canonical events и связанный framing material, подготовленные на стороне `core`.

### 5.3 Какой pipeline считается canonical

Текущий pipeline такой:

1. `SummaryGenerationService.buildRequest(...)`
2. `AgentClient.summarize(...)`
3. `SummariesStore.upsert(...)`

Это важно как runtime-контракт:
- summary generation должна использовать существующий summary pipeline
- нельзя считать эквивалентным любой другой ad-hoc вызов LLM

### 5.4 Coverage markers

Summary несёт:
- `fromEventId`
- `toEventId`

В runtime эти поля важны не только как метаданные, но и как:
- маркеры coverage span
- refresh boundary для auto-refresh logic

## 6. Read contract in runtime context

### 6.1 Где summary подмешивается

`ContextBuilder` пытается загрузить latest summary для:
- текущего `sceneId`
- текущего `viewerKey`
- default `kind`

И кладёт его в `midSummary`.

### 6.2 Что если summary нет

Если summary отсутствует:
- context build всё равно считается корректным
- runtime продолжает работать на `sceneBrief + visibleEventsTail`

Следствие:
- summary не является hard dependency для gameplay/runtime correctness

### 6.3 Что если summary устарел

Даже stale summary не должен ломать runtime semantics, потому что:
- более высокий приоритет всё равно у current visible canon
- summary — это compression/help layer

## 7. Auto-refresh contract

### 7.1 Когда вызывается

Current as-built auto-refresh для summary запускается после canonical progression:
- после append event route
- после publish inbox route
- допустим guard/no-op вызов после tick, но смысл summary-refresh всё равно привязан к canonical progression

### 7.2 Для каких viewer

Для сцены рассматриваются:
- `Viewer.DM`
- `Viewer.Character(pcId)` для PC текущей сцены

### 7.3 Threshold logic

Threshold считается по числу новых visible canonical events.

Правило:
- взять latest summary для `(sceneId, viewerKey, kind)`
- если summary есть и у него есть `toEventId`, считать только visible events с `eventId > toEventId`
- если summary нет, считать все visible events этой сцены для данного viewer
- generation запускать только если `newVisible >= threshold`

Текущий default threshold:
- `8`

### 7.4 Fail-open behavior

Каждый viewer refresh изолирован.

Если refresh для одного viewer падает:
- логируется warning
- остальные viewer продолжают refresh
- append/publish path не падает

Это важный runtime invariant:
- summary auto-refresh не должен становиться blocking dependency

## 8. Manual vs automatic generation

### 8.1 Manual generation

Manual generation нужен для:
- дебага
- принудительного обновления summary
- проверки pipeline

### 8.2 Auto generation

Auto-refresh нужен только как best-effort background-like maintenance поверх canonical progression.

Он не должен:
- менять endpoint semantics
- вводить обязательность summary для runtime
- ломать latency-critical flow

## 9. Runtime invariants

1. Summary всегда scene-scoped.
2. Summary всегда viewer-scoped.
3. Summary строится только из viewer-visible canon.
4. `sceneBrief + visibleEventsTail` остаются authoritative short-term truth base.
5. Summary never overrides canon.
6. Summary generation и refresh должны быть fail-open относительно основного gameplay path.
7. Auto-refresh — это optimization, а не correctness requirement.

## 10. Practical reading guide

Если нужно быстро восстановить текущий контракт summary-слоя, смотреть в таком порядке:

1. `core/src/main/kotlin/app/store/SummaryGenerationService.kt`
2. `core/src/main/kotlin/app/store/SummariesStore.kt`
3. `core/src/main/kotlin/app/store/ContextBuilder.kt`
4. `core/src/main/kotlin/app/store/MidSummaryAutoRefreshService.kt`
5. `core/src/main/kotlin/app/Main.kt`

## 11. Non-goals / current limitations

В текущем MVP1 summaries не дают:
- session summaries
- chapter summaries
- summary history/audit
- canonical authority
- cross-viewer memory merge

Это текущий as-built scene working-memory layer, не больше.
