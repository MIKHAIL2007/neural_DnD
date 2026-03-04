# Днд Нейросети — MVP1 Implementation Roadmap (Staged) v0.2

Дата: 2026-02-22  
Изменения v0.2: добавлен обязательный этап интеграции реальных LLM API для проверки памяти/ретривала.

Основано на:
- Global Spec v0.3 (особенно 5.x память, 6.x видимость/контекст, 7.x каналы, 8.x Director)
- Project Roadmap (раздел MVP1: Split party + стабильная память)
- MVP0 tech debt & assumptions

Цель: детальное разбиение MVP1 на микро-этапы (аналогично MVP0.0 → MVP0.5), чтобы реализовывать по очереди, не ломая инварианты MVP0.

---

## 0. Цель MVP1 (что добавляем)

**MVP1 = “Split party + стабильная память”**:

1) Поддержка **нескольких сцен параллельно** (группа разделилась / разные места).
2) Гарантированная **маршрутизация событий по сценам и видимости**.
3) Слои памяти: **short / mid / long**.
4) **Сводки** + **facts store** + **retrieval** в контекст-пакет.
5) (Новое) **Реальные LLM-агенты** (минимальная интеграция провайдера), чтобы поведение и память можно было тестировать на практике.

MVP1 НЕ делает:
- боёвку/тактическую карту (MVP3)
- полноценную механику проверок/бросков (MVP2)
- продвинутую геометрию слышимости/видимости
- автоматическую “психологию/арки” (кроме минимальных патчей)

---

## 1. Сквозные инварианты (не ломать из MVP0)

1) **Publish-gate**: канон пишется только DM’ом. Никаких `thoughts/ooc/intent/plan` в canonical events.
2) **Visibility routing SSOT**: любые character-facing чтения (events, facts, summaries) только через единую политику видимости.
3) **Session linkage SSOT**: не доверять sessionId от клиента; выводить через `scene → session`.
4) **Каналы AgentResponse** остаются строгими (Observable / Thoughts / OOC / Intent+bid).
5) **DM как рассказчик** (`DM_FRAME/DM_NARRATION`) остаётся основным драйвером сцен.

---

## 2. Acceptance criteria MVP1 (готово, если)

Минимум 2 сцены (A и B) в одной сессии и хотя бы 1 реальный LLM-провайдер подключён.

1) **Split party корректен**
- PC_A не получает short-term контекст сцены B и не реагирует на события B.
- PC_B не получает short-term контекст сцены A и не реагирует на события A.
- Long-term facts могут переноситься между сценами в рамках той же session, но только для того же viewer.
- DM видит обе сцены.

2) **Память стабильна (mid/long) на реальных ответах**
- На серии 30–60 минут (или эквивалент в логах) персонажи “вспоминают” ключевые факты (город, важный NPC, культ) через retrieval.
- Незначительные детали могут выпадать.

3) **Retrieval не нарушает видимость**
- В facts/summaries не появляются факты, которые персонаж не мог узнать.

4) **Деградация безопасна**
- Если summarizer/facts-extractor/LLM недоступны, система продолжает работать на short-term (последние N событий), без утечек.

---

## 3. MVP1: разбиение на этапы

### MVP1.0 — Scope, миграционный план и “Definition of Done”
**Цель:** зафиксировать рамки MVP1 и deliverables, чтобы не уйти в MVP2/MVP3.

**Сделать:**
- Документ `MVP1 Scope & Acceptance v0.1`
- Список новых сущностей/таблиц/полей + стратегия миграций
- Чёткий список “не делаем” (см. 0)

**DoD:** scope зафиксирован, backlog отделён.

---

### MVP1.1 — Multi-scene core (split party инфраструктура)
**Цель:** поддержать несколько сцен в одной сессии и корректную принадлежность персонажей к сценам.

**Состав:**
- операции: создать сцену, переместить персонажа, список сцен + участники
- Router/Visibility: `scene:<sceneId>` одинаково работает для всех сцен
- строго определить семантику `party`:
  - либо `party = все PC сцены`
  - либо `party = все PC сессии`
  - выбрать одно и закрепить (иначе split-party ломается)

**Учет assumptions:**
- visibility как string tags — ок на MVP1, но:
  - добавить валидцию membership (персонаж существует и принадлежит сцене) минимум в Core

**Deliverables:**
- `Multi-scene model spec v0.1`
- миграция/изменение `character.scene_id` (если нужно)
- unit tests: A не видит B, B не видит A

**DoD:** можно вести две сцены и получать корректные фиды событий.

---

### MVP1.2 — Интеграция реальных LLM API (обязательный “unlock” памяти)
**Цель:** заменить заглушки на реальный вызов LLM, чтобы тестировать память/summary/facts/retrieval.

**Минимальный объём:**
- один провайдер (например OpenAI/Gemini/и т.д.) и одна модель
- агент wrapper: таймауты/ретраи, логирование ошибок
- строгая валидация AgentResponse (если формат сломан → fallback/повтор)
- ограничение стоимости: max_tokens, rate limits, backoff

**Инварианты:**
- LLM не пишет канон напрямую (только DM publish)
- LLM видит только ContextPacket (через visibility)

**Deliverables:**
- `LLM Provider Integration spec v0.1` (концептуально, без кода)
- smoke test: 1 сцена, 1 агент, 20–30 тиков диалога на реальных ответах

**DoD:** реальный агент стабильно выдаёт ответы в формате AgentResponse.

---

### MVP1.3 — DM Console: работа с несколькими сценами
**Цель:** удобное и безопасное управление двумя сценами.

**Состав UI:**
- переключатель активной сцены
- лента событий выбранной сцены
- inbox pending выбранной сцены
- отправка `DM_FRAME/DM_NARRATION/NPC_SAY` в конкретную сцену
- (опц.) плитки сцен: последний event, число pending

**Deliverables:** `DM Console MVP1 spec v0.1`

**DoD:** DM может вести 2 сцены по очереди без путаницы.

---

### MVP1.4 — Mid-term memory: Summaries (scene/session)
**Цель:** добавить слой mid-term, чтобы контекст не зависел от длинного event log.

**Концепт:**
- `SceneSummary` (каждые K событий или по кнопке DM)
- `SessionSummary` (реже: конец сцены/глава)

**Инварианты видимости (жёстко):**
- summary строится только из событий, видимых viewer’у
- практично: хранить summary **в разрезе viewer** (`dm`, `character:<id>`)

**Deliverables:**
- `Summaries spec v0.1`
- таблица `summaries` + тесты на утечки

**DoD:** при длинных логах контекст агента содержит summary и меньше “сыра”.

---

### MVP1.5 — Long-term memory: Facts store + retrieval
**Цель:** выделить ключевые факты и доставать их по релевантности.

**Концепт:**
- facts атомарны и ссылаются на `source_event_id`
- facts хранятся **в разрезе viewer + session** (иначе утечки и потеря памяти при move)
- `scene_id` может храниться как origin / last-update metadata, но не как scope key

**Retrieval (MVP1):**
- без embeddings: keyword/entity match + tags
- embeddings/векторный поиск — позже

**Deliverables:**
- `Facts & Retrieval spec v0.1`
- таблица `facts` + индексы + тесты

**DoD:** персонажи “помнят” ключевые имена/места через retrieval.

---

### MVP1.6 — ContextBuilder vNext: short + summary + facts
**Цель:** собрать всё в единый контекст-пакет, строго по Global Spec 6.3.

**Рекомендуемый ContextPacket:**
- `sceneBrief` (последний DM_FRAME)
- `recentEvents` (последние N visible events)
- `midSummary` (viewer-specific)
- `factsTop` (viewer-specific)
- `characterBible` (immutable + mutable)
- `outputContract`

**Deliverables:** leakage regression tests на сборку контекста.

**DoD:** контекст стабилен и не раздувается линейно с количеством событий.

---

### MVP1.7 — Regression + playtest сценарий “Split party + recall”
**Цель:** финальная проверка acceptance criteria на реальных LLM.

**Сценарий:**
- сцена A: ключевой NPC, названы город и бог
- сцена B: отдельная линия с другим NPC
- спустя N тиков:
  - A вспоминает город/бога
  - B не знает событий A

**DoD:** все критерии готовности выполнены, список улучшений выписан.

---

## 4. Что из “assumptions/tech debt” закрыть в MVP1 (минимум)

1) Membership validation (belongs-to scene) — обязательно.
2) Валидация/логирование ContextPacket и AgentResponse — желательно.
3) Fairness в Director (`last_spoke`) — опционально.
4) Индексы на event log (`scene_id`, `visibility`, `event_id`) — желательно.

---

## 5. Артефакты (что должно появиться в репо)
- `docs/mvp1_implementation_spec_staged_v0_2.md` (этот документ)
- `docs/mvp1_scope_and_acceptance_v0_1.md`
- `docs/mvp1_llm_provider_integration_spec_v0_1.md`
- `docs/mvp1_summaries_spec_v0_1.md`
- `docs/mvp1_facts_and_retrieval_spec_v0_1.md`
- миграции SQL для `summaries` и `facts`
- unit/integration tests на утечки и recall
