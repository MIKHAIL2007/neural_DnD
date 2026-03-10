import sys
import types
import unittest


httpx_stub = types.ModuleType("httpx")
httpx_stub.Client = object
httpx_stub.Timeout = lambda *args, **kwargs: None
httpx_stub.TimeoutException = Exception
httpx_stub.TransportError = Exception
sys.modules.setdefault("httpx", httpx_stub)

pydantic_stub = types.ModuleType("pydantic")


class _BaseModel:
    pass


def _field(*args, **kwargs):
    return None


pydantic_stub.BaseModel = _BaseModel
pydantic_stub.Field = _field
sys.modules.setdefault("pydantic", pydantic_stub)

from agent.app.llm_client import (
    LlmRequestError,
    _build_messages,
    _summary_line_bounds,
    _validate_carry_memory_payload,
    _validate_fact_generation_payload,
    _validate_fact_retrieval_payload,
    _validate_summary_content_format,
)


class SummaryFormatValidatorTest(unittest.TestCase):
    def test_accepts_short_character_summary_when_allowed(self) -> None:
        content = "\n".join(f"- memory line {i}" for i in range(1, 4))
        _validate_summary_content_format(
            content,
            mode="character",
            allow_short=True,
            min_lines=2,
            max_lines=5,
        )

    def test_short_mode_is_character_only(self) -> None:
        allow_short_character, min_character, max_character = _summary_line_bounds(
            {"viewer": "character:pc1", "previous_summary": "", "visible_events_tail": ["one visible event"]},
            "character",
        )
        allow_short_dm, min_dm, max_dm = _summary_line_bounds(
            {"viewer": "dm", "previous_summary": "", "visible_events_tail": ["one visible event"]},
            "dm",
        )

        self.assertEqual((True, 2, 5), (allow_short_character, min_character, max_character))
        self.assertEqual((False, 8, 12), (allow_short_dm, min_dm, max_dm))

    def test_rejects_short_summary_when_short_mode_not_allowed(self) -> None:
        content = "\n".join(f"- line {i}" for i in range(1, 4))
        with self.assertRaises(LlmRequestError):
            _validate_summary_content_format(
                content,
                mode="dm",
                allow_short=False,
                min_lines=8,
                max_lines=12,
            )

    def test_rejects_non_bullet_line(self) -> None:
        lines = [f"- line {i}" for i in range(1, 8)] + ["not a bullet"]
        with self.assertRaises(LlmRequestError):
            _validate_summary_content_format(
                "\n".join(lines),
                mode="dm",
                allow_short=False,
                min_lines=8,
                max_lines=12,
            )

    def test_rejects_character_meta_patterns(self) -> None:
        lines = [f"- line {i}" for i in range(1, 8)] + ["- previous summary says the tail contains more"]
        with self.assertRaises(LlmRequestError):
            _validate_summary_content_format(
                "\n".join(lines),
                mode="character",
                allow_short=False,
                min_lines=8,
                max_lines=12,
            )

    def test_dm_mode_allows_meta_language(self) -> None:
        lines = [f"- line {i}" for i in range(1, 8)] + ["- previous summary says the tail contains more"]
        _validate_summary_content_format(
            "\n".join(lines),
            mode="dm",
            allow_short=False,
            min_lines=8,
            max_lines=12,
        )


class AgentRespondPromptMemoryIntegrationTest(unittest.TestCase):
    def _message_text(self, message: dict) -> str:
        content = message.get("content")
        if not isinstance(content, list) or not content:
            return ""
        chunk = content[0]
        if not isinstance(chunk, dict):
            return ""
        text = chunk.get("text")
        return text if isinstance(text, str) else ""

    def test_prompt_includes_memory_blocks_and_truth_hierarchy(self) -> None:
        payload = {
            "sessionId": "s1",
            "sceneId": "scene-a",
            "characterId": "pc-1",
            "sceneBrief": "A tense negotiation in the tavern.",
            "visibleEventsTail": [
                {"eventId": 101, "type": "DM_FRAME", "visibility": "scene:scene-a", "payloadJson": "{\"text\":\"Frame\"}"},
                {"eventId": 102, "type": "NPC_SAY", "visibility": "scene:scene-a", "payloadJson": "{\"text\":\"Branna speaks\"}"},
            ],
            "facts": [
                {
                    "factKey": "npc:innkeeper",
                    "factText": "Branna is the innkeeper.",
                    "sourceEventId": 102,
                }
            ],
            "carryMemory": "- I remember Branna mentioned a debt.",
            "midSummary": "- Branna raised concerns about a captain's debt.",
        }

        messages = _build_messages(payload)
        self.assertEqual(2, len(messages))

        system_text = self._message_text(messages[0])
        user_text = self._message_text(messages[1])

        self.assertIn("Runtime truth hierarchy:", system_text)
        self.assertIn("source of truth", system_text)
        self.assertIn("supportive recall layers only", system_text)
        self.assertIn("must never override current DM-provided scene reality", system_text)
        self.assertIn("prefer current visible context", system_text)

        self.assertIn("Current scene truth (source of truth):", user_text)
        self.assertIn("Memory aids (secondary; supportive only):", user_text)
        self.assertIn("facts:\n- Branna is the innkeeper.", user_text)
        self.assertNotIn("factKey=", user_text)
        self.assertNotIn("sourceEventId=", user_text)
        self.assertIn("carryMemory:\n- I remember Branna mentioned a debt.", user_text)
        self.assertIn("midSummary:\n- Branna raised concerns about a captain's debt.", user_text)

        scene_idx = user_text.index("Current scene truth (source of truth):")
        memory_idx = user_text.index("Memory aids (secondary; supportive only):")
        self.assertLess(scene_idx, memory_idx)

    def test_prompt_is_empty_safe_when_memory_layers_are_missing(self) -> None:
        payload = {
            "sessionId": "s1",
            "sceneId": "scene-a",
            "characterId": "pc-1",
            "sceneBrief": "Only a generic frame.",
            "visibleEventsTail": [],
        }

        messages = _build_messages(payload)
        user_text = self._message_text(messages[1])

        self.assertIn("facts:\n- (none)", user_text)
        self.assertIn("carryMemory:\n(none)", user_text)
        self.assertIn("midSummary:\n(none)", user_text)

    def test_prompt_normalizes_carry_and_mid_summary_blocks(self) -> None:
        payload = {
            "sessionId": "s1",
            "sceneId": "scene-a",
            "characterId": "pc-1",
            "sceneBrief": "Only a generic frame.",
            "visibleEventsTail": [],
            "carryMemory": "```text\n- first line\n\n\n- second line\n```",
            "midSummary": "\n\n- summary one\n\n\n- summary two\n\n",
        }

        messages = _build_messages(payload)
        user_text = self._message_text(messages[1])

        self.assertIn("carryMemory:\n- first line\n\n- second line", user_text)
        self.assertIn("midSummary:\n- summary one\n\n- summary two", user_text)
        self.assertNotIn("```", user_text)

    def test_prompt_requires_russian_observable_text_for_russian_context(self) -> None:
        payload = {
            "sessionId": "s1",
            "sceneId": "scene-a",
            "characterId": "pc-1",
            "sceneBrief": "Вы находитесь в таверне, за окном начинается дождь.",
            "visibleEventsTail": [
                {"eventId": 201, "type": "DM_FRAME", "visibility": "scene:scene-a", "payloadJson": "{\"text\":\"В таверне стало тихо.\"}"},
            ],
        }

        messages = _build_messages(payload)
        system_text = self._message_text(messages[0])
        self.assertIn("observable_text MUST be in Russian", system_text)


class FactsRetrievalValidatorTest(unittest.TestCase):
    def _request(self) -> dict:
        return {
            "viewer": "dm",
            "query": "innkeeper",
            "limit": 2,
            "candidates": [
                {
                    "factKey": "npc:innkeeper",
                    "factText": "Brann runs the tavern",
                    "sourceEventId": 10,
                    "confidence": 0.9,
                    "tags": ["npc"],
                },
                {
                    "factKey": "location:tavern",
                    "factText": "The Broken Mug is crowded",
                    "sourceEventId": 11,
                    "confidence": 0.6,
                    "tags": ["location"],
                },
            ],
            "visible_events_tail": ["[eventId=10] ...", "[eventId=11] ..."],
        }

    def test_accepts_valid_selected_list(self) -> None:
        payload = {
            "selected": [
                {"factKey": "npc:innkeeper", "citedEventId": 10, "score": 0.9, "why": "Most relevant fact."}
            ]
        }
        self.assertEqual(payload, _validate_fact_retrieval_payload(payload, self._request()))

    def test_rejects_selected_over_limit(self) -> None:
        payload = {
            "selected": [
                {"factKey": "npc:innkeeper", "citedEventId": 10, "score": 0.9, "why": "One."},
                {"factKey": "location:tavern", "citedEventId": 11, "score": 0.8, "why": "Two."},
                {"factKey": "extra", "citedEventId": 12, "score": 0.7, "why": "Three."},
            ]
        }
        with self.assertRaises(LlmRequestError):
            _validate_fact_retrieval_payload(payload, self._request())


class FactsGenerationValidatorTest(unittest.TestCase):
    def _request(self) -> dict:
        return {
            "viewer": "character:pc1",
            "scene_brief": "You are in a tavern.",
            "visible_events_tail": ["[eventId=10] type=DM_FRAME ..."],
            "existing_facts": [],
            "max_facts": 2,
        }

    def test_accepts_valid_generated_facts(self) -> None:
        payload = {
            "facts": [
                {
                    "factKey": "npc:innkeeper",
                    "factText": "The barkeep might be called Bran.",
                    "citedEventId": 10,
                    "confidence": 0.6,
                    "tags": ["npc"],
                }
            ]
        }
        self.assertEqual(payload, _validate_fact_generation_payload(payload, self._request()))

    def test_rejects_missing_cited_event_id(self) -> None:
        payload = {
            "facts": [
                {
                    "factKey": "npc:innkeeper",
                    "factText": "The barkeep might be called Bran.",
                    "citedEventId": None,
                }
            ]
        }
        with self.assertRaises(LlmRequestError):
            _validate_fact_generation_payload(payload, self._request())

    def test_rejects_duplicate_fact_keys(self) -> None:
        payload = {
            "facts": [
                {"factKey": "npc:innkeeper", "factText": "One.", "citedEventId": 10},
                {"factKey": "npc:innkeeper", "factText": "Two.", "citedEventId": 10},
            ]
        }
        with self.assertRaises(LlmRequestError):
            _validate_fact_generation_payload(payload, self._request())

    def test_rejects_character_meta_text(self) -> None:
        payload = {
            "facts": [
                {
                    "factKey": "npc:innkeeper",
                    "factText": "The viewer can see this from eventId 10.",
                    "citedEventId": 10,
                }
            ]
        }
        with self.assertRaises(LlmRequestError):
            _validate_fact_generation_payload(payload, self._request())

    def test_rejects_low_value_ambient_fact_in_character_mode(self) -> None:
        payload = {
            "facts": [
                {
                    "factKey": "location:tavern",
                    "factText": "The tavern is quiet.",
                    "citedEventId": 10,
                    "tags": ["location"],
                }
            ]
        }
        self.assertEqual({"facts": []}, _validate_fact_generation_payload(payload, self._request()))

    def test_filters_ambient_fact_but_keeps_useful_fact(self) -> None:
        payload = {
            "facts": [
                {
                    "factKey": "location:tavern",
                    "factText": "The tavern is quiet.",
                    "citedEventId": 10,
                    "tags": ["location"],
                },
                {
                    "factKey": "npc:innkeeper",
                    "factText": "Branna is the innkeeper.",
                    "citedEventId": 10,
                    "tags": ["npc"],
                },
            ]
        }
        self.assertEqual(
            {
                "facts": [
                    {
                        "factKey": "npc:innkeeper",
                        "factText": "Branna is the innkeeper.",
                        "citedEventId": 10,
                        "tags": ["npc"],
                    }
                ]
            },
            _validate_fact_generation_payload(payload, self._request()),
        )

    def test_allows_system_like_other_fact_even_with_strong_scene_descriptor(self) -> None:
        payload = {
            "facts": [
                {
                    "factKey": "other:curfew",
                    "factText": "There is a curfew at sundown in this town.",
                    "citedEventId": 10,
                    "tags": ["other"],
                }
            ]
        }
        self.assertEqual(payload, _validate_fact_generation_payload(payload, self._request()))

    def test_rejects_duplicate_fact_keys(self) -> None:
        payload = {
            "selected": [
                {"factKey": "npc:innkeeper", "citedEventId": 10, "score": 0.9, "why": "One."},
                {"factKey": "npc:innkeeper", "citedEventId": 10, "score": 0.8, "why": "Two."},
            ]
        }
        with self.assertRaises(LlmRequestError):
            _validate_fact_retrieval_payload(payload, self._request())

    def test_rejects_score_out_of_range(self) -> None:
        payload = {
            "selected": [
                {"factKey": "npc:innkeeper", "citedEventId": 10, "score": 1.2, "why": "Too high."}
            ]
        }
        with self.assertRaises(LlmRequestError):
            _validate_fact_retrieval_payload(payload, self._request())


class CarryMemoryValidatorTest(unittest.TestCase):
    def _request(self) -> dict:
        return {
            "viewer": "character:pc1",
            "scene_brief": "You are in a tavern.",
            "visible_events_tail": ["[eventId=10] type=DM_FRAME ..."],
            "previous_carry_memory": None,
            "max_bullets": 8,
        }

    def test_accepts_valid_bullet_memory(self) -> None:
        payload = {
            "content": "- I remember the tavern around me.\n- I should keep listening.",
            "fromEventId": None,
            "toEventId": None,
        }
        self.assertEqual(payload, _validate_carry_memory_payload(payload, self._request()))

    def test_keeps_grounded_ambient_line_when_present_in_current_truth(self) -> None:
        request = self._request()
        request["scene_brief"] = "The tavern is quiet tonight."
        payload = {
            "content": "- The tavern is quiet right now.\n- I should keep listening.",
            "fromEventId": None,
            "toEventId": None,
        }
        self.assertEqual(payload, _validate_carry_memory_payload(payload, request))

    def test_filters_ungrounded_ambient_line_but_keeps_other_lines(self) -> None:
        payload = {
            "content": (
                "- The tavern is quiet right now.\n"
                "- I remember Branna mentioned a captain's debt.\n"
                "- I should keep my answers cautious."
            ),
            "fromEventId": None,
            "toEventId": None,
        }
        expected = {
            "content": "- I remember Branna mentioned a captain's debt.\n- I should keep my answers cautious.",
            "fromEventId": None,
            "toEventId": None,
        }
        self.assertEqual(expected, _validate_carry_memory_payload(payload, self._request()))

    def test_keeps_uncertain_ambient_line(self) -> None:
        payload = {
            "content": (
                "- I suspect the tavern might be quiet, though I cannot be sure.\n"
                "- I should keep listening before deciding anything."
            ),
            "fromEventId": None,
            "toEventId": None,
        }
        self.assertEqual(payload, _validate_carry_memory_payload(payload, self._request()))

    def test_rejects_when_all_lines_are_filtered_out(self) -> None:
        payload = {
            "content": "- The tavern is quiet.\n- The room feels crowded and noisy.",
            "fromEventId": None,
            "toEventId": None,
        }
        with self.assertRaises(LlmRequestError):
            _validate_carry_memory_payload(payload, self._request())

    def test_rejects_meta_lines(self) -> None:
        payload = {
            "content": "- The prompt says the viewer saw this.\n- I should merge previous_carry_memory.",
            "fromEventId": None,
            "toEventId": None,
        }
        with self.assertRaises(LlmRequestError):
            _validate_carry_memory_payload(payload, self._request())

    def test_rejects_dm_framing_language(self) -> None:
        payload = {
            "content": "- The DM framed the scene in a tavern.\n- The DM asked, \"What do you do?\"",
            "fromEventId": None,
            "toEventId": None,
        }
        with self.assertRaises(LlmRequestError):
            _validate_carry_memory_payload(payload, self._request())

    def test_rejects_literal_you_are_scene_copy(self) -> None:
        payload = {
            "content": "- You are in a tavern.\n- I should keep listening.",
            "fromEventId": None,
            "toEventId": None,
        }
        with self.assertRaises(LlmRequestError):
            _validate_carry_memory_payload(payload, self._request())

    def test_rejects_wrong_bullet_prefix(self) -> None:
        payload = {
            "content": "I remember the tavern.\n- I should keep listening.",
            "fromEventId": None,
            "toEventId": None,
        }
        with self.assertRaises(LlmRequestError):
            _validate_carry_memory_payload(payload, self._request())


if __name__ == "__main__":
    unittest.main()
