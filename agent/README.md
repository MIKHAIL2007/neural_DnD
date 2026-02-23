# dnd-neural Agent (MVP1.2.2)

FastAPI agent with stub/noop mode and OpenAI live mode via Responses API.
This keeps `/agent/respond` contract compatible with core.

## Local run

```bash
cd agent
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8001 --reload
```

## Supported env vars

- `LLM_PROVIDER` (default: `none`, supported: `none`, `openai`)
- `OPENAI_API_KEY` (default: empty)
- `OPENAI_MODEL` (default: `gpt-5-mini-2025-08-07`; snapshot is recommended)
- `OPENAI_BASE_URL` (default: `https://api.openai.com/v1`)
- `OPENAI_MAX_OUTPUT_TOKENS` (default: `600`)
- `OPENAI_TEMPERATURE` (default: `0.7`)
- `LLM_TIMEOUT_S` (default: `20`)
- `LLM_DEBUG_LOG` (default: `0`)

## Modes

- Stub mode: `LLM_PROVIDER=none` or empty `OPENAI_API_KEY`.
- Live mode: `LLM_PROVIDER=openai` and `OPENAI_API_KEY` is set.

## Notes

- For production stability, set `OPENAI_MODEL` explicitly to a snapshot ID (example: `gpt-5-mini-2025-08-07`).
- If that snapshot is unavailable in your account, set `OPENAI_MODEL=gpt-5-mini`.
- MVP1.2.3 will add a repair-loop for invalid model JSON.
