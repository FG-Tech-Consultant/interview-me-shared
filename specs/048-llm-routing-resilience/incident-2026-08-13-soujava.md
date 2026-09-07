# Incident report — SouJava presentation quota errors (2026-08-13)

## Timeline (UTC)

- **2026-08-12 23:50 → 00:30** — visitor spike on the `fhgomes` public profile chat
  (SouJava presentation). Dozens of messages in ~40 min.
- **00:29:44 + 00:29:48** — first `Free chat quota exhausted. Profile owner needs
  more coins.` rejections (blocking + streaming paths).
- **04:21:36** — Fernando reproduced in test mode: stream returned opaque
  `stream failed` (same root cause).
- **04:2x** — mitigations applied (see below).

## Root cause

**NOT an LLM provider failure.** The claude-proxy answered 26/26 LLM calls in the
window with zero provider errors. What failed was internal billing:

1. Tenant 1 (`fhgomes`) free tier hit its monthly cap: `free_tier_usage`
   50/50 for `2026-08` (`CHAT_MESSAGE`).
2. `coin_wallet` balance for tenant 1 was **0**, so the paid path immediately
   threw `InsufficientBalanceException` → `ChatQuotaExceededException`.
3. On the test-mode streaming surface, ALL exceptions collapsed into an opaque
   `{"code":"stream_failed"}` SSE event — hence "stream failed" instead of a
   quota message.

## Secondary finding

The RAG re-ranker model `qwen2.5:3b` was **never pulled** into the PROD ollama
container (only `nomic-embed-text` present). Every chat logged a noisy 404
`model 'qwen2.5:3b' not found` since v1.85.0 and the re-rank stage silently
degraded. LLM answering was unaffected (falls back), but retrieval quality and
log hygiene were.

## Mitigations applied immediately (PROD, data-level)

- `coin_wallet` tenant 1: balance set to **99,999,999** (+audit row in
  `coin_transaction`, ref `incident-20260813`).
- `free_tier_usage` tenant 1 / `CHAT_MESSAGE` / `2026-08`: reset to 0.
- `docker exec interview-me-ollama ollama pull qwen2.5:3b` — re-ranker restored.

## Infra fixes discovered during failover validation (host-level, outside repo)

The codex-proxy (provider 2) had never worked end-to-end; three fixes:

1. `codex-proxy.service` now runs as **root** — the codex OAuth session lives in
   `/root/.codex/auth.json`, but the unit ran as `unando` and returned
   "Permission denied" stderr as chat content.
2. `codex-proxy.js`: added `codex.stdin.end()` after spawn — codex blocked on
   "Reading additional input from stdin..." until the 120s timeout.
3. `ufw allow from 172.16.0.0/12 to any port 3458` — docker containers could
   reach 3457 (claude-proxy) but 3458 was firewalled → "Connect timed out".

Also fixed in-app: LLM clients had **no HTTP timeouts** — a black-holed provider
endpoint hung the request thread past Cloudflare's 100s (observed live on DEV).
Now connect=5s / read=120s via `AI_CLIENT_CONNECT_TIMEOUT_MS` / `AI_CLIENT_READ_TIMEOUT_MS`.

**Failover validated live on DEV**: with openai pointed at a dead port, a real
visitor chat message failed over in 5s and was answered by codex in 6.3s
(`LLM response received provider=codex`), invisible to the visitor.

## Structural fixes (v1.88.0, Spec 048)

- Unlimited-credits plan flag: `billing.unlimited-tenants` (PROD default `1` = fhgomes).
- Typed SSE error codes (`quota_exhausted`, `rate_limited`, `llm_unavailable`).
- Visitor incident message + leave-contact capture on credit exhaustion.
- Email alerts: admin (LLM provider failures with threshold/cooldown; credits
  exhausted) + profile owner (credits exhausted).
- Provider routing: failover openai(claude-proxy) ⇄ codex proxy, optional
  weighted load balancing, extra API-token providers via config.

## Follow-up incident — slow rerank + proxy telemetry drift (2026-08-13 13:30 UTC)

Later the same day, a real visitor chat on `fhgomes` reached the LLM path but the
client disconnected:

- **12:32:16 UTC** — RAG rerank called `provider=ollama model=qwen2.5:3b`.
- **12:33:58 UTC** — rerank returned after **101.654s** on the 3-vCPU PROD host.
- **12:33:58 UTC** — answer generation called `provider=openai model=claude-sonnet-4`.
- **12:34:17 UTC** — nginx logged `499` because the visitor closed the request.
- **12:34:32 UTC** — backend finished the answer, too late for the client.

This was **not** a provider-failover bug. The active path still worked with one
provider; the local reranker was just too slow on CPU. v1.88.1 changes defaults so
rerank uses the default proxy provider (`AI_RAG_RERANK_PROVIDER=openai`) and routing
candidates default to a single provider (`AI_ROUTING_PROVIDERS=openai`) until LB or
failover is explicitly enabled in env.

Proxy validation found two telemetry issues in `claude-max-api-proxy`:

1. A direct request for `model=claude-sonnet-5` is passed to Claude CLI as
   `--model sonnet`, but the CLI result can contain both an auxiliary Haiku entry
   and the requested Sonnet entry in `modelUsage`. The proxy picks the first
   `modelUsage` key, so it can label the OpenAI-compatible response as
   `claude-haiku-4` even though the requested Sonnet 5 call also ran.
2. The proxy maps `usage.prompt_tokens` from `result.usage.input_tokens` only,
   ignoring cache read/create tokens and sometimes reporting impossible values
   such as `prompt_tokens=2` for large prompts.

InterviewMe mitigates this in v1.88.1 by normalizing OpenAI-compatible usage:
when `prompt_tokens` is implausibly smaller than the outbound message content,
the app stores a chars/4 estimate and recomputes `total_tokens`. This keeps
`llm_usage_event`, `rag_audit.input_tokens`, and cost estimates from being
polluted by proxy telemetry drift. The proxy itself still needs a separate
patch to prefer the requested/result Sonnet model entry and expose sane usage.
