# MVP1 Facts and Retrieval Spec (runtime contract, as-built)

## 1. Purpose

Эта заметка фиксирует runtime-контракт facts/retrieval слоя в текущем MVP1.

Она покрывает:
- facts generation
- facts persistence
- lexical retrieval
- LLM-assisted retrieval
- runtime narrowing facts перед `respond`
- auto-refresh facts после canonical progression

Это не концептуальное описание "что такое facts".  
Это практический контракт текущего кода.

## 2. Facts contract in one sentence

Facts — это viewer-scoped, session-scoped derived memory records, которые генерируются из scene-local visible canon, валидируются в `core`, хранятся как portable memory и могут выборочно подмешиваться в runtime через retrieval.

## 3. Scope and authority

### 3.1 Scope

Факты в текущем коде имеют scope:
- `sessionId`
- `viewerKey`
- `kind`
- `factKey`

Это значит:
- facts portable между сценами одной сессии
- facts не shared между viewer
- `sceneId` не является primary identity scope

### 3.2 Authority hierarchy

Facts не являются каноном.

Они не могут:
- переопределять current visible events
- переопределять текущее scene framing
- легализовать hidden information
- становиться source of truth сами по себе

Runtime hierarchy остаётся такой:
1. current visible canon
2. scene-local frame / current context
3. retrieved facts как advisory memory

## 4. Storage contract

### 4.1 Identity

Текущий storage identity факта:
- `(sessionId, viewerKey, kind, factKey)`

### 4.2 Metadata

При этом факт хранит ещё и:
- `sceneId` как origin/update metadata
- `sourceEventId`
- `confidence`
- `tags`

### 4.3 Update model

Store ведёт себя как latest-state upsert layer:
- новый valid fact с тем же `factKey` обновляет старый
- полноценной history/audit timeline для facts сейчас нет

## 5. Generation contract

### 5.1 Canonical pipeline

Current facts generation pipeline:

1. `FactsGenerationService.buildRequest(...)`
2. `AgentClient.generateFacts(...)`
3. `FactsGenerationService.validateGeneratedFacts(...)`
4. `FactsStore.upsert(...)`

Именно эта цепочка считается runtime-contract path.

### 5.2 Кто определяет scope generation

Generation scope всегда определяет `core`.

Это означает:
- `core` выбирает `sessionId`, `sceneId`, `viewer`
- `core` выбирает visible event window
- `core` задаёт limits
- `agent` не должен сам расширять входной scope

### 5.3 Grounding / proofness contract

Факты не принимаются blindly.

Ключевой runtime barrier:
- generated fact должен быть привязан к событиям из supplied visible event set
- cited source event должен разрешаться внутри request-а, который собрал `core`

Именно это делает facts "derived and grounded memory", а не просто свободным текстом от LLM.

## 6. Retrieval contract

### 6.1 Lexical retrieval

Lexical retrieval работает только по уже существующим facts в видимом runtime scope.

Контракт:
- retrieval не создаёт новые facts
- retrieval не расширяет candidate universe за пределы того, что допустимо для `(sessionId, viewerKey, kind)`

### 6.2 LLM-assisted retrieval

LLM retrieval работает как selector / reranker поверх уже отобранного `core` candidate set.

Контракт:
- `core` формирует candidates
- `agent` выбирает/ранжирует только внутри supplied candidates
- LLM retrieval не должен подмешивать новые facts "из головы"

### 6.3 Retrieval не повышает authority facts

Даже если fact прошёл retrieval и попал в runtime context:
- он остаётся advisory memory
- он не становится каноном
- он не обходит visibility constraints

## 7. Runtime use contract

### 7.1 Base memory vs narrowed runtime facts

В текущем коде важно различать:
- общий memory layer
- фактический набор facts, отправленный в `respond`

Практически это работает так:
- base context может включать facts-layer
- перед реальным `respond` runtime может дополнительно сузить facts через `RuntimeFactsForRespondService`

Следствие:
- provider на `respond` не обязан видеть все facts store целиком
- runtime предпочитает relevance-selected subset

### 7.2 Retrieval failure behavior

Retrieval — best-effort helper layer.

Если retrieval падает:
- main runtime path не должен становиться неработоспособным
- система должна деградировать, а не падать из-за недоступности retrieval layer

## 8. Auto-refresh contract

### 8.1 Где вызывается

Current as-built facts auto-refresh вызывается только после canonical progression:
- после append event route
- после publish inbox route

На каждый tick facts auto-refresh не вызывается.

### 8.2 Session safety

Для auto-refresh canonical `sessionId` должен браться из scene linkage в `core`, а не из request payload.

Практическое правило:
- источник истины здесь — `SceneStore.getSessionId(sceneId)`

### 8.3 Viewer set

Для refresh-pass по сцене рассматриваются:
- `Viewer.DM`
- `Viewer.Character(pcId)` для текущих PC этой сцены

### 8.4 Scene-local refresh point

Facts auto-refresh специально использует scene-local refresh point.

Правило:
- взять `max(sourceEventId)` среди existing facts текущего `(sessionId, sceneId, viewerKey, kind)`
- если таких facts нет, refresh point = `null`

Это защищает от проблемы:
- факт из другой сцены с большим `sourceEventId` не должен блокировать refresh в текущей сцене

### 8.5 Threshold logic

Threshold новых visible events считается так:
- если refresh point есть, считаются visible events с `eventId > refreshPoint`
- если refresh point нет, считаются все visible events текущей сцены для данного viewer
- generation запускается только если `newVisible >= threshold`

Current default threshold:
- `15`

### 8.6 Best-effort behavior

Каждый viewer refresh изолирован.

Если facts generation / validation / save падает для одного viewer:
- warning логируется
- другие viewer продолжают refresh
- append/publish path не падает

## 9. Failure contract

### 9.1 Generation failure

Если падает:
- provider generation
- validation
- save

то поведение должно быть:
- warning
- skip refresh
- canonical flow продолжается

### 9.2 Retrieval failure

Если падает lexical retrieval или LLM retrieval helper path:
- facts не должны становиться blocking dependency для main runtime

### 9.3 Canon safety

Ни generation facts, ни retrieval facts не должны напрямую менять canonical events.

## 10. Runtime invariants

1. Facts viewer-scoped.
2. Facts session-scoped.
3. Facts portable across scenes внутри одной session.
4. Facts derived from scene-local visible canon at generation time.
5. Facts never outrank current visible canon.
6. Retrieval cannot widen visibility scope.
7. LLM retrieval may rank/select facts, but not create authoritative state.
8. Auto-refresh должен оставаться post-canonical и fail-open.
9. Scene-local refresh-point нельзя заменять на session-global pointer.

## 11. Practical reading guide

Если нужно быстро понять текущий facts/retrieval contract, смотреть в таком порядке:

1. `core/src/main/kotlin/app/store/FactsGenerationService.kt`
2. `core/src/main/kotlin/app/store/FactsStore.kt`
3. `core/src/main/kotlin/app/store/FactsRetrievalService.kt`
4. `core/src/main/kotlin/app/store/FactsLlmRetrievalService.kt`
5. `core/src/main/kotlin/app/store/RuntimeFactsForRespondService.kt`
6. `core/src/main/kotlin/app/store/AutoFactsRefreshService.kt`
7. `core/src/main/kotlin/app/Main.kt`

## 12. Current limitations

Текущий MVP1 facts/retrieval слой не даёт:
- embedding/vector retrieval
- fact history/versioning
- полного auditable lineage beyond current grounding fields
- production-grade boundary hardening на всех dev endpoints
- canonical authority retrieved memory

Это текущий as-built portable memory layer с retrieval helper semantics.
