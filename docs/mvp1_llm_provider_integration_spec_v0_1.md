# MVP1 LLM Provider Integration Spec (runtime contract, as-built)

## 1. Purpose

Эта заметка фиксирует именно runtime-контракт между `core` и `agent` в текущем MVP1.

Она отвечает на вопросы:
- кто в рантайме чем владеет
- что считается authoritative на границе сервисов
- какие типы вызовов реально существуют
- где проходит validation boundary
- какие сбои допустимы, а какие нет

Это не документ про "что такое LLM" и не общий продуктовый план.

## 2. Ownership boundary

### 2.1 Что принадлежит `core`

`core` владеет:
- canonical state
- sessions / scenes / characters
- inbox / publish gate
- visibility routing
- context assembly
- memory persistence
- validation всех derived-memory артефактов перед сохранением

`core` решает:
- какой `viewer` сейчас обслуживается
- какой `sceneId` / `sessionId` в scope
- какие события и memory-слои можно показать этому viewer
- когда вообще нужно делать `respond`, `summarize`, `generateFacts`, `retrieveFacts`, `generateCarryMemory`

### 2.2 Что принадлежит `agent`

`agent` является stateless inference adapter.

`agent` владеет:
- prompt assembly для LLM-задач
- вызовом provider
- разбором structured JSON-ответов со своей стороны

`agent` не владеет:
- canonical truth
- visibility enforcement
- DB writes
- финальным решением "сохранять это или нет"

## 3. High-level runtime flow

Базовый паттерн такой:

1. `core` получает HTTP request.
2. `core` валидирует scene/session/viewer/character invariants.
3. `core` собирает bounded request DTO.
4. `core` вызывает `agent` через `AgentClient`.
5. `agent` делает либо:
    - stub/noop path
    - live provider path
6. `agent` возвращает structured DTO.
7. `core` либо:
    - использует ответ как runtime output
    - либо валидирует и сохраняет его как derived memory

Следствие:
- provider для `core` выглядит как чистая вычислительная зависимость
- state mutation остаётся на стороне `core`

## 4. Реальные task contracts на границе `core -> agent`

### 4.1 `respond`

Назначение:
- генерация ответа персонажа / runtime actor output

Вход:
- уже собранный runtime context
- viewer-scoped visible canon
- optional memory layers
- actor/request-specific поля

Выход:
- structured `AgentResponse`

Важно:
- этот ответ не является каноном
- в канон что-то попадает только после DM-controlled publish path

### 4.2 `summarize`

Назначение:
- генерация `midSummary`

Вход:
- viewer-scoped scene-local visible material, подготовленный в `core`

Выход:
- summary text
- event coverage markers (`fromEventId`, `toEventId`)

Важно:
- summary не пишет себя в БД сам
- `core` решает, сохранять ли его

### 4.3 `generateFacts`

Назначение:
- генерация candidate facts для текущего viewer

Вход:
- bounded visible event window
- scene-local source material
- generation limits

Выход:
- список candidate facts с citations в supplied visible events

Важно:
- `agent` не выбирает scope сам
- факт не считается валидным, пока `core` не провалидирует grounding

### 4.4 `retrieveFactsLlm`

Назначение:
- LLM-assisted narrowing / reranking уже существующих facts

Вход:
- query
- bounded candidate fact set, собранный в `core`

Выход:
- selected / ranked subset из уже переданных candidates

Важно:
- retrieval не расширяет видимость
- retrieval не создаёт новые facts
- retrieval не даёт facts дополнительной authoritative силы

### 4.5 `generateCarryMemory`

Назначение:
- генерация carry memory для character-scoped continuity

Вход:
- character/viewer-scoped scene-local material, собранный в `core`

Выход:
- carry memory text
- event coverage markers

Важно:
- carry memory тоже derived layer
- не канон
- сохраняется только через `core`

## 5. Input contract: что именно обязан гарантировать `core`

### 5.1 Visibility enforcement происходит до вызова provider

Ключевой инвариант:
- `agent` никогда не должен сам решать, что viewer имеет право увидеть

`core` обязан заранее ограничить payload:
- по scene
- по session
- по viewer
- по visible events
- по retrieval candidates
- по memory layers

### 5.2 Memory layers передаются как advisory context

В runtime `respond` payload могут входить:
- `sceneBrief`
- visible canonical events tail
- `midSummary`
- `carryMemory`
- retrieved facts

Но authority ordering остаётся таким:
1. current visible canonical material
2. scene framing (`sceneBrief`)
3. derived memory layers

То есть:
- memory помогает recall/compression
- memory не переопределяет канон

### 5.3 Agent не делает скрытых backchannel reads

Текущий runtime-контракт подразумевает:
- если чего-то нет в request payload, этого для текущего вызова не существует
- `agent` не должен самостоятельно читать DB / core API / внешние state stores

## 6. Output contract: что именно обязан гарантировать `agent`

### 6.1 Ответ должен быть structured

Текущий код рассчитывает на structured JSON DTO, а не на свободный текст.

Это касается:
- `respond`
- `summarize`
- `generateFacts`
- `retrieveFactsLlm`
- `generateCarryMemory`

### 6.2 Provider output не является self-authenticating

Для derived memory pipeline контракт такой:
- `agent` предлагает
- `core` решает, валидно ли это для сохранения

Особенно важно для facts:
- cited event ids должны ссылаться на visible events, реально присутствовавшие в request
- provider не может "доказать" факт сам по себе

### 6.3 Runtime response output не становится каноном автоматически

Даже корректный `AgentResponse` остаётся неконаническим runtime output до тех пор, пока DM не проведёт публикацию в канонический event log.

## 7. Provider-mode contract

### 7.1 Поддерживаемые режимы

Текущая интеграция поддерживает:
- stub/noop mode
- live OpenAI-backed mode

### 7.2 Смена provider mode не должна менять semantics boundary

Независимо от режима должны сохраняться:
- тот же смысл DTO
- тот же ownership boundary
- те же visibility guarantees
- тот же truth hierarchy

Меняется только способ получения inference result.

## 8. Failure contract

### 8.1 Main runtime respond path

As-built поведение:
- если live-provider path падает на основном `respond`, запрос не обязан автоматически деградировать в stub
- это текущий технический долг, а не задуманный architectural invariant

### 8.2 Derived-memory tasks

Для summaries / facts / carry / retrieval helper paths целевое и во многом уже реализованное поведение такое:
- ошибка не должна ломать canonical progression
- derived-memory path должен быть fail-open

То есть:
- warning/log
- skip / degrade
- основной canonical flow продолжается

### 8.3 Provider не имеет прямых side effects на canon

Даже malformed provider response не может "частично записать" канон, потому что:
- provider не пишет в canonical event log
- вся state mutation остаётся в `core`

## 9. Runtime invariants

1. `core` остаётся единственным authority по scene/session/viewer scoping.
2. `agent` остаётся stateless inference layer.
3. Visibility enforcement происходит до provider invocation.
4. Derived memory становится usable только после `core`-validation.
5. Runtime response generation и memory generation — разные task contracts.
6. Provider integration не должна обходить DM-gated canonical publication.
7. `agent` не должен иметь собственного source-of-truth поведения.

## 10. Practical reading guide

Если нужно быстро понять текущий runtime contract, смотреть в таком порядке:

1. `core/src/main/kotlin/app/Main.kt`
2. `core/src/main/kotlin/app/agents/AgentClient.kt`
3. `core/src/main/kotlin/app/store/ContextBuilder.kt`
4. `agent/app/main.py`
5. `agent/app/llm_client.py`

## 11. Not covered here

Этот файл не фиксирует:
- точные prompt templates
- выбор модели
- detailed `AgentResponse` semantics
- будущую production auth/deployment модель
- желаемое, но ещё не реализованное fallback behavior
