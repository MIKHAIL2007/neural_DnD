# MVP0 Implementation Spec (Staged) v0.1

> Основано на:
> - Roadmap MVP0 v0.1 (этапы MVP0.0 → MVP0.5 и acceptance)
> - Global Spec v0.3 (особенно правила сборки контекста 6.3 и Director 8.4)
> - Решениях из чата: Web app, Kotlin Core + Python Agent Engine, Publish-gate, visibility routing как архитектурная гарантия, realtime через SSE.

## 0. Цель MVP0

**MVP0 = “Живой диалог (без боя)”**: одна сцена, 2–4 PC-агента, NPC/DM, естественный темп (паузы/перебивания), отсутствие мета-знаний, DM контролирует канон через Publish.

---

## 1. Сквозные инварианты (для всех этапов)

1) **DM = источник реальности**  
   Канонические события мира идут через DM (`DM_FRAME/DM_NARRATION/NPC_SAY`) и/или через **Publish**.

2) **Event-driven истина**  
   Истина состояния = последовательность событий (Event Log). UI/логика читают проекции, построенные поверх событий.

3) **Visibility routing на уровне событий**  
   Агент **никогда** не получает запрещённые события. Никакого “пост-фильтра текста” (Global Spec 6.1–6.3).

4) **Publish-gate**  
   `PC_SAY` в scene log появляется **только** после явного Publish в DM Console.

5) **Каналы агента разделены строго**  
   Observable / Thoughts / OOC / Plan (Global Spec 7.2). Приватные каналы — всегда `dm_only`.

6) **Python не пишет канон напрямую**  
   Python Agent Engine возвращает только предложения (`AgentResponse` / inbox candidates). Kotlin Core — единственный writer событий канона.

---

## 2. MVP0.0 — Scope & критерии готовности

### 2.1 Scope (строго)
- 1 сцена
- 2–4 PC
- без боя/карты/голоса
- без долгосрочной памяти (только short-term event log; сводка опционально)

### 2.2 Acceptance criteria (как в roadmap)
- 10–15 минут диалога **без мета-знаний**
- не все говорят по очереди; бывают **паузы/перебивания**
- **OOC/Thoughts не утекли** другим персонажам; последствия видимы по решению DM
- **DM контролирует темп** кнопкой Publish

### 2.3 Deliverable
- `MVP0 Scope & Acceptance`

### 2.4 Дополнительно фиксируем (чтобы не переписывать)
- Явный список **не делаем в MVP0**: split party, facts store/retrieval, action resolution, dice, боёвка, карты, долгосрочная память.
- Граница языков/компонентов: **Kotlin Core / Python Agent Engine / Web UI** (выбор конкретного фреймворка UI отложен).
- Realtime подход: **SSE** (достаточно для DM Console).

### 2.5 DoD
- Любая новая задача либо внутри MVP0, либо уходит в MVP1+ backlog.

---

## 3. MVP0.1 — Архитектурный скелет (без UI)

### 3.1 Цель этапа
Построить “истинный слой”: модели, события, видимость, логирование. Без агентов и UI.

### 3.2 Состав этапа (как в roadmap)
- Data model: Session/Scene/Character/Event
- Event Log
- Router по `scene_id` + `visibility`

### 3.3 Доменная модель (Kotlin Core)
#### Сущности
- `Session(session_id, title, created_at)`
- `Scene(scene_id, session_id, name, participants[], created_at)`
- `Character(character_id, scene_id, role=PC|NPC, name, bible_immutable, bible_mutable)`
- `Event(event_id, ts, session_id, scene_id, type, actor_id?, payload_json, visibility)`

#### Event types (минимум MVP0)
- `DM_FRAME`, `DM_NARRATION`, `NPC_SAY`, `PC_SAY`, `SYSTEM`
- (опционально) `INTENT_TELEGRAPH` (упомянуто для MVP0.3)

### 3.4 Visibility routing
Поддерживаемые значения:
- `dm_only`
- `scene:<scene_id>`
- `character:<character_id>`
- (опционально) `party` (если используете — трактуется как “всем PC сцены”)

**Router API (внутренний):**
- `getVisibleEvents(viewer: DM|Character, scene_id, since_event_id?) -> [Event]`

**Инвариант:**  
Контекст агентов строится **только** через Router (Global Spec 6.3).

### 3.5 Persistence
- Нужен стабильный event log (SQLite или Postgres).
- События должны иметь монотонный `event_id` (или `ts+seq`) для `since`.

### 3.6 Deliverables
- `Data Model spec v0.1`
- `Event & Visibility spec v0.1`

### 3.7 DoD
- Можно создать seed-сессию/сцену/персонажей и писать/читать события.
- Unit-тесты на visibility:
  - `dm_only` не видит ни один PC
  - `character:X` видит только X и DM
  - `scene:S` видят участники сцены и DM
- Агентов/директора/инбокса ещё нет.

---

## 4. MVP0.2 — Контекст-пакет и вызов агента (без director)

### 4.1 Цель этапа
Безопасно вызывать **одного** PC-агента по правилам Global Spec v0.3 (6.3) и получать структурированный ответ.

### 4.2 Состав этапа (как в roadmap)
- Context packing
- Agent wrapper (один персонаж)
- AgentResponse формат

### 4.3 Context Packing (рекомендуется в Kotlin Core ради безопасности)
Контекст **строго** из видимых событий (через Router) + bible персонажа.

**ContextPacket (минимум MVP0):**
- `scene_brief` (1–3 строки; обычно из последнего `DM_FRAME`)
- `visible_events_tail` (последние N видимых событий)
- `character_bible_short` (сжатый immutable+relevant mutable)
- `output_contract` (DM-истина, no-retcon, 4 канала, bids)

**Запреты (Global Spec 6.3):**
- нельзя включать `dm_only`
- нельзя включать чужие `character:<id>` события
- нельзя включать мысли/OOC/plan других персонажей
- нельзя включать события других сцен

**Параметры по умолчанию:**
- `N = 40..120` (конфиг)

### 4.4 AgentResponse schema (строго)
- `observable_text` (string)
- `private_thoughts` (string, dm_only)
- `ooc_to_dm` (string, dm_only)
- `plan_intent` (string|json, dm_only)
- (опционально уже тут) `bid_to_speak`, `mode`, `reason`, `state_observable`

**Валидация:**
- если не соответствует схеме → лог `SYSTEM(dm_only)` и не продолжать пайплайн публикации

### 4.5 Agent wrapper (Python Agent Engine)
- вход: `ContextPacket`
- выход: `AgentResponse` (строго)
- логирование сырого ответа для дебага (dm_only через Core)

### 4.6 Контракт Core ↔ Agent Engine
- Core вызывает Python: `POST /agent/respond`
- Python возвращает `AgentResponse`
- Core сохраняет как dm_only артефакт (на этом этапе можно без inbox)

### 4.7 Deliverables
- `Agent Response spec v0.1`
- `Context Packing spec v0.1`

### 4.8 DoD
- Один PC-агент отвечает стабильно.
- Утечка скрытых событий невозможна (Router + 6.3).
- Ответ строго в 4 каналах.
- Director и multi-agent ещё нет.

---

## 5. MVP0.3 — Multi-agent + Director (bids)

### 5.1 Цель этапа
Сделать 2–4 агентов и “естественный разговор”: паузы/перебивания, но без хаоса, под контролем DM.

### 5.2 Состав этапа (как в roadmap)
- сбор bids от всех PC
- director decision (0–2 кандидата)
- поддержка `INTENT_TELEGRAPH`

### 5.3 Tick pipeline (multi-agent)
`Tick(scene_id)`:
1) Для каждого PC:
   - `ContextPacket = build_context(PC)` (Router + 6.3)
   - `AgentResponse = agent.respond(ContextPacket)`
2) Director выбирает 0–2 кандидатов.
3) Для выбранных создаётся `InboxItem(status=pending)` с полным `AgentResponse`.
4) В scene event log **ничего** от PC не пишется.

### 5.4 Bids (внутри AgentResponse)
- `bid_to_speak: 0..1`
- `mode: say|interrupt|stay_silent|side_talk|action`
- `reason` (1 строка)
- `state_observable` (опционально)

### 5.5 Director algorithm (Global Spec v0.3 / 8.4)
Параметры:
- `silence_threshold = 0.25`
- `interrupt_delta = 0.15`

Алгоритм:
- если max(bid) < silence_threshold → **0** (пауза)
- primary = argmax(bid)
  - тайбрейк: “давно не говорил” → релевантность → небольшой рандом
- secondary допускается, если:
  - `mode=interrupt` и `bid >= primary_bid + interrupt_delta`
  - (опционально) DM вручную разрешил второй слот

### 5.6 INTENT_TELEGRAPH
Если агент вернул `state_observable`:
- в MVP0 минимум: показывать DM в inbox как подсказку
- опционально: публиковать как `INTENT_TELEGRAPH` событие **только с разрешения DM**

### 5.7 Deliverable
- `Director spec v0.1`

### 5.8 DoD
- На серии tick’ов:
  - есть паузы (0 кандидатов)
  - иногда есть перебивания (2 кандидата)
  - нет строгой очереди “по кругу”
- OOC/Thoughts/Plan остаются dm_only.
- PC отвечают только на видимое (6.3).

---

## 6. MVP0.4 — DM Console UI

### 6.1 Цель этапа
Собрать полный цикл: DM ведёт сцену → Tick → inbox → Publish → канон в event log.

### 6.2 Состав UI (как в roadmap)
- лента событий
- ввод DM (NPC_SAY / DM_NARRATION / DM_FRAME)
- inbox ответов
- Publish
- отдельный показ thoughts/OOC

### 6.3 Минимальная спецификация UI (без привязки к фреймворку)
#### Event Feed
- события сцены (DM видит всё, включая dm_only)
- желательно: фильтр по типам (можно после)

#### DM Input
- тип события: `DM_FRAME | DM_NARRATION | NPC_SAY`
- visibility: `scene:<id>` по умолчанию, опционально `character:<id>` (секрет)

#### Tick
- кнопка `Tick` вызывает `POST /scenes/{scene_id}/tick`

#### Inbox
Карточка кандидата:
- `observable_text`
- секции: `private_thoughts`, `ooc_to_dm`, `plan_intent`, `bid meta`
- кнопки: `Publish`, `Reject`
- (опционально) `Edit before publish`

#### Publish
- Publish создаёт `PC_SAY` событие (visibility `scene:<id>`)
- inbox item → `published`

#### Realtime
- SSE `GET /scenes/{scene_id}/stream`:
  - новые events
  - изменения inbox

### 6.4 Deliverable
- `DM Console MVP0 spec v0.1`

### 6.5 DoD
- Цикл работает end-to-end: narrate → tick → inbox → publish → событие в ленте.
- До publish `PC_SAY` не появляется в log.
- Thoughts/OOC никогда не отображаются как “сценовая реплика”.

---

## 7. MVP0.5 — Тест-сцена и отладка поведения

### 7.1 Цель этапа
Доказать acceptance и стабилизировать поведение через прогоны.

### 7.2 Состав (как в roadmap)
- тестовый сценарий
- проверки: нет мета-знаний, OOC не утекло, director не делает очередь

### 7.3 Test Scene (script)
- стартовый `DM_FRAME`
- 2–4 PC с короткими bible
- 1–2 NPC (через DM)
- ситуации для director: ответ, interrupt, пауза

### 7.4 Проверки (обязательные)
1) **Нет мета-знаний**  
   DM шлёт `character:<PC1>` секрет → PC2/PC3 не реагируют.

2) **OOC/Thoughts не утекли**  
   В log после publish попадает только `observable_text`.

3) **Не очередь**  
   На 15–30 tick’ах:
   - минимум одна пауза (0 кандидатов)
   - минимум один interrupt (2 кандидата или явный interrupt)
   - нет круговой очереди

4) **DM контролирует темп**  
   До publish нет `PC_SAY`. После publish — ровно 1 `PC_SAY` на inbox item.

5) **10–15 минутный прогон**  
   Минимум 2 прогона; лог + список багов.

### 7.5 Deliverables
- `MVP0 Test Scene v0.1`
- список багов/улучшений

### 7.6 DoD
- Все 4 acceptance пункта выполнены.
- Баги, ломающие acceptance, закрыты.

---

## Appendix A — Минимальные backend контракты (MVP0)

### Kotlin Core API
- `POST /sessions`
- `POST /sessions/{id}/seed_mvp0`
- `GET /scenes/{scene_id}`
- `POST /scenes/{scene_id}/events` (DM input)
- `GET /scenes/{scene_id}/events?since=...`
- `POST /scenes/{scene_id}/tick`
- `GET /scenes/{scene_id}/inbox`
- `POST /inbox/{id}/publish`
- `POST /inbox/{id}/reject`
- `GET /scenes/{scene_id}/stream` (SSE)

### Python Agent Engine (internal)
- `POST /agent/respond`  
  input: `ContextPacket`  
  output: `AgentResponse`

---

## Appendix B — Что закрываем из Global Spec в MVP0
- **1.2–1.3** DM как рассказчик + источник реальности (через event types + Publish)
- **5.2** Event Log как канон
- **6.3** Context Assembly Rules (Router → ContextPacket)
- **7.2** Каналы AgentResponse (Observable/Thoughts/OOC/Plan)
- **8.4** Director алгоритм (0–2 кандидата, паузы/перебивания)
- **(опц.) 7.4** Telegraph (как dm-only подсказка или publishable event)
