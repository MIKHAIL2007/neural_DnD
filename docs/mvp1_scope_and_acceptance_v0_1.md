# Днд Нейросети — MVP1 Scope & Acceptance v0.1

Дата: 2026-02-23
Статус: SSOT для MVP1 (рамки, инварианты, критерии готовности, миграционный чеклист)

Основано на:
- `docs/dnd_neural_global_spec_v0_3.md` (память 5.x, видимость/контекст 6.x, каналы 7.x, Director 8.x)
- `docs/mvp1_implementation_spec_staged_v0_2.md` (детальная разбивка этапов MVP1)
- `docs/mvp0_as_built_spec.md` (как устроено после MVP0)
- `docs/mvp0_tech_debt_and_assumptions.md` (MVP0 shortcuts, которые должны быть пересмотрены)

---

## 1) Цель MVP1

**MVP1 = “Split party + стабильная память”**

Добавляем:
1) Поддержку **нескольких сцен параллельно** в одной сессии (split party).
2) Гарантированную **маршрутизацию событий/контекста по сценам и видимости** (без утечек).
3) Слои памяти: **short / mid / long**.
4) **Summaries + facts store + retrieval** как часть `ContextPacket`.
5) **Интеграцию реального LLM-провайдера** (минимально), чтобы можно было проверять память/ретривал на практике.

---

## 2) MVP1 НЕ делает (non-goals)

MVP1 НЕ включает:
- боёвку/тактическую карту (это MVP3)
- полноценную механику проверок/бросков и “правила” как система (это MVP2)
- продвинутую геометрию слышимости/видимости (окклюзии/дистанции/шум как строгая модель)
- “психологию/арки” как отдельную подсистему (кроме минимальных патчей, если они уже вытекают из канона)
- embeddings/vector DB как обязательную часть (в MVP1 допустим простой retrieval)

---

## 3) Инварианты (нельзя сломать из MVP0)

1) **Publish-gate**: канон пишет только DM.
   - Агент НИКОГДА не пишет напрямую в canonical `events`.
   - Всё от агента проходит через inbox + publish.
2) **Visibility routing = SSOT**:
   - Все character-facing чтения (events / summaries / facts / retrieval) фильтруются единой политикой видимости.
   - Никакого “post-filtering текста” после утечек: данные должны быть изначально корректно маршрутизированы.
3) **Session linkage = SSOT**:
   - Не доверять `sessionId` от клиента; выводить связь через `scene → session`.
4) **Строгий контракт AgentResponse**:
   - Каналы: Observable / Thoughts / OOC / Intent(+bid/meta) остаются строгими.
5) **DM как рассказчик**:
   - `DM_FRAME / DM_NARRATION` остаются основным драйвером и контекстным якорем.

---


## MVP1 Key Decisions & Invariants (Checklist)

Этот список — “быстрый гейт” для каждого PR в MVP1.
Опирается на Global Spec v0.3: §5 (Memory), §6 (Visibility), §7 (Channels), §8 (Director).

### A) Multi-scene / Split-party (MVP1-specific)
- Все операции персонажа и контекста валидируют membership: `character.scene_id` должен совпадать с `sceneId` запроса.
- Никакие события и scene-scoped summaries из сцены B не попадают в short-term контекст персонажа из сцены A (и наоборот).
- Facts — viewer-scoped и session-scoped: они могут переноситься между сценами в рамках одной сессии, но не между viewer'ами.
- DM имеет доступ ко всем сценам (DM viewer).

### B) Visibility routing is SSOT (Global Spec §6.1 + MVP0 invariant)
- Мы “маршрутизируем события”, а не “фильтруем текст”.
- Любые derived-данные (summaries, facts, retrieval) строятся ТОЛЬКО из событий, видимых конкретному viewer’у.
- Запрещено включать `dm_only` и другие сцены в character context (Global Spec §6.3.2).

### C) Channels / Meta-knowledge (Global Spec §7)
- В сцену публикуется только **Observable/In-character** и наблюдаемые последствия.
- `Thoughts`, `OOC`, `Intent/Plan` по умолчанию не видны другим персонажам.
- “Результат действия видим, заявка — нет” (Global Spec §7.3).

### D) Director & Publish-gate (Global Spec §8.4 + MVP0 invariant)
- Director выбирает 0–2 кандидата, но **канон пишет только DM** через publish.
- Агент/Director не могут писать напрямую в canonical event log.

### E) Memory layering (Global Spec §5 + MVP1-specific)
- ContextPacket всегда собирается слоями:
  - short-term: последние N visible events
  - mid-term: viewer-specific summary
  - long-term: viewer-specific facts + retrieval top-N
- Retrieval не может приносить знания, которых viewer не мог узнать (Global Spec §6.3.4).

### F) Policy decisions locked for MVP1
- `party` = “все PC текущей сцены” (scene-party only).
- Embeddings/vector DB не обязательны (лексический retrieval допустим).
- MVP1 требует минимум 1 реального LLM provider/model + таймауты/ретраи + строгая валидация AgentResponse.
- Safe degradation: при проблемах с LLM/summarizer/facts — работаем на short-term без утечек.

### G) Минимальные PR checks (каждый PR MVP1)
- Негативный тест/проверка: “персонаж A не видит события B”.
- Негативный тест/проверка: “facts/summary для character не содержат dm_only”.
- Ручной сценарий: split-party + несколько тиков + inbox/publish сохраняет инварианты.

---

## 4) Решения по умолчанию (MVP1 policy decisions)

### 4.1 Семантика `party`
**Решение MVP1:** `party` означает “все PC ТОЛЬКО текущей сцены”.
Причина: безопасное split-party поведение по умолчанию (без межсценовых утечек).
Если позже понадобится “вся группа сессии”, вводим новый отдельный тег (например, `session_party`) — НЕ в MVP1.

### 4.2 Viewer-specific memory (обязательное требование)
Summaries/Facts/ Retrieval хранятся и строятся **в разрезе viewer**:
- `viewer = dm` (видит всё)
- `viewer = character:<id>` (видит только то, что мог узнать)

Это обязательное условие, иначе утечки неизбежны.

### 4.3 Retrieval без embeddings (допустимый MVP1 shortcut)
В MVP1 разрешён простой retrieval:
- keyword/entity match по текстам/именам + буст по свежести
- top-N фактов/фрагментов в контекст (например, 8–12)
Embeddings/vector DB — не обязательны в MVP1.

### 4.4 LLM-провайдер
MVP1 требует минимум **1 реального провайдера + 1 модель** (выбор свободен).
Требования: таймауты/ретраи, лимиты токенов, безопасный fallback.

---

## 5) Acceptance criteria (MVP1 готов, если)

Минимум **2 сцены (A и B)** в одной сессии и подключён хотя бы **1 реальный LLM-провайдер**.

1) **Split party корректен**
- PC_A не получает short-term контекст сцены B и не реагирует на события B.
- PC_B не получает short-term контекст сцены A и не реагирует на события A.
- Long-term facts могут переноситься между сценами в рамках той же session, но только для того же viewer.
- DM видит обе сцены.

2) **Память стабильна (mid/long) на реальных ответах**
- На серии ~30–60 минут (или эквивалент в логах) персонажи “вспоминают” ключевые факты (город, важный NPC, культ) через retrieval.
- Незначительные детали могут выпадать.

3) **Retrieval не нарушает видимость**
- В summaries/facts не появляются факты, которые персонаж не мог узнать.

4) **Деградация безопасна**
- Если summarizer / facts-extractor / LLM недоступны, система продолжает работать на short-term (последние N событий) **без утечек**.

---

## 6) Что должно появиться в репо (deliverables)

- `docs/mvp1_scope_and_acceptance_v0_1.md` (этот документ)
- `docs/mvp1_llm_provider_integration_spec_v0_1.md`
- `docs/mvp1_summaries_spec_v0_1.md`
- `docs/mvp1_facts_and_retrieval_spec_v0_1.md`
- SQL миграции для таблиц `summaries` и `facts`
- Минимум 1 integration test на split-party + минимум 1 test на “no visibility leak”
- Dev UI: поддержка нескольких сцен (переключение/списки/инбокс по сцене)

---

## 7) Миграционный чеклист (план данных/индексов)

### 7.1 Уже есть после MVP0 (канон)
Сущности:
- `sessions(session_id, ...)`
- `scenes(scene_id, session_id, name, ...)`
- `characters(character_id, scene_id, role, name, bible_immutable, bible_mutable, ...)`
- `events(event_id, ts, session_id, scene_id, type, actor_id, payload_json, visibility)`
- `inbox_items(inbox_id, scene_id, character_id, status, agent_response_json, director_rank, ...)`

### 7.2 Добавляем в MVP1

#### A) Summaries (mid-term)
Новая таблица (минимальный контракт):
- `summaries`
  - `summary_id` (PK)
  - `session_id`
  - `scene_id` (nullable: если summary per-scene; либо обязательна — решение в spec summaries)
  - `viewer_type` (`dm|character`)
  - `viewer_id` (nullable для dm)
  - `summary_text` (TEXT)
  - `from_event_id` / `to_event_id` (границы видимого диапазона)
  - `created_at`

Индексы:
- `(session_id, scene_id, viewer_type, viewer_id, to_event_id)` для поиска актуальной сводки.

#### B) Facts store (long-term)
Новая таблица (минимальный контракт):
- `facts`
  - `fact_id` (PK)
  - `session_id` (scope key)
  - `scene_id` (origin / last-update scene; не часть identity)
  - `viewer_key` (`dm` | `character:<id>`)
  - `kind`
  - `fact_key` (например, “npc:Name”, “place:City”)
  - `fact_text` (TEXT)
  - `source_event_id` (event_id)
  - `confidence` (optional)
  - `tags` (optional)
  - `updated_at`

Уникальность:
- `(session_id, viewer_key, kind, fact_key)`

Индексы:
- `(session_id, viewer_key)`
- `(scene_id, viewer_key)`
- `(source_event_id)`

#### C) Индексы event log (желательно в MVP1)
- индекс на `events(scene_id, event_id)`
- индекс на `events(visibility, event_id)`
- (опционально) `events(session_id, event_id)` если часто читаем по сессии

---

## 8) Риски (что отслеживаем)

- Основной риск MVP1: **утечки видимости** через summaries/facts/retrieval.
  - Поэтому viewer-specific хранение — обязательное, плюс негативные тесты.
- Второй риск: “party” как глобальный тег.
  - В MVP1 фиксируем `party = scene-party`.
- Третий риск: нестабильность LLM/формата.
  - Нужна строгая валидация AgentResponse и безопасный fallback на short-term.