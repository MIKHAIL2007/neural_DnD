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

from agent.app.llm_client import LlmRequestError, _validate_summary_content_format


class SummaryFormatValidatorTest(unittest.TestCase):
    def test_accepts_bulleted_summary_with_edge_blank_lines(self) -> None:
        content = "\n" + "\n".join(f"- line {i}" for i in range(1, 9)) + "\n"
        _validate_summary_content_format(content)

    def test_rejects_wrong_line_count(self) -> None:
        content = "\n".join(f"- line {i}" for i in range(1, 7))
        with self.assertRaises(LlmRequestError):
            _validate_summary_content_format(content)

    def test_rejects_non_bullet_line(self) -> None:
        lines = [f"- line {i}" for i in range(1, 8)] + ["not a bullet"]
        with self.assertRaises(LlmRequestError):
            _validate_summary_content_format("\n".join(lines))


if __name__ == "__main__":
    unittest.main()
