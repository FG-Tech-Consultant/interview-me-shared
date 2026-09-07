# Feature Specification: SSE Buffering Fix + HyDE Default-Off + Full LLM-Stage Providers

**Feature ID:** 046
**Status:** Implemented (v1.82.0 → v1.83.0)
**Created:** 2026-07-21

---

## Overview

Follow-ups from live use of Spec 044 (streaming) + 045 (guardrail toggles):

1. **BUG — the live stream wasn't live.** Stage events reached the browser all at once at the
   end of the turn (the timeline showed "…rodando" the whole time, then filled instantly). Root
   cause: the **nginx reverse proxy buffers upstream responses by default** (`proxy_buffering on`),
   holding the SSE bytes until the connection closed. Proven with timestamped `curl`: direct to the
   app origin (`127.0.0.1:8081`) events trickled over ~26s; through the public URL (Cloudflare →
   nginx) every event arrived within ~100ms at the end.
2. **HyDE is expensive and low-value by default.** HyDE runs a full extra LLM generation per
   message (6–18s, same 800-token ceiling as the answer) for a supplementary vector lane. It was
   ALWAYS on. Wanted: OFF by default; re-enable in test mode to compare.
3. **LLM-backed stages didn't all show their provider.** Only `rerank`/`llmAnswer` carried the
   provider; `multiQuery`, `hyde`, `compression` (all LLM calls, all slow) did not — so the operator
   couldn't see which provider each slow stage used.
4. **Guardrail toggles didn't fully "bare" the model.** With ALL guardrails disabled the assistant
   still refused off-topic questions, because the refusal also comes from the **ROLE persona** and
   **INSTRUCTIONS** sections — which weren't part of the 045 toggles.

## Functional Requirements

- **FR-1 (stream unbuffered):** The SSE endpoint MUST set `X-Accel-Buffering: no` (+ `Cache-Control:
  no-cache, no-transform`) so nginx streams each event immediately. Verified: through the public URL,
  the first stage event must arrive seconds before the terminal message (not all at once).
- **FR-2 (HyDE off by default):** HyDE MUST be gated by `ai.rag.hyde-enabled` (default `false`). The
  advanced pipeline MUST run correctly with HyDE skipped (`hydeEmbedding == null` path already exists).
- **FR-3 (HyDE test-mode re-enable):** A test-mode request MAY force HyDE on via `ChatRequest.enableHyde`
  (honored ONLY on a test-mode request); the test-mode UI exposes a "HyDE" checkbox (default off).
- **FR-4 (truthful provider/model on every stage):** LLM stages (`multiQuery`, `hyde`, `rerank`,
  `compression`, `llmAnswer`) MUST carry `provider/model` (e.g. `openai/claude-sonnet-4`), read from
  the actual default LLM (`LlmRouterService.defaultProviderLabel()`) / the answer's `LlmResponse`,
  NOT a bare provider key. The query **embedding** is split into its own `embedding` stage labelled
  with the embedding provider (e.g. `ollama`) — separate from the `vector` (pgvector) search, so the
  timeline doesn't blame pgvector for embedding latency.
- **FR-4b (all strategies stream retrieval):** SIMPLE / HYBRID / HYBRID_RERANK / HYBRID_GRAPH_RERANK
  MUST stream their retrieval stages (lexical/embedding/vector, + rerank/graph where applicable), not
  only ADVANCED_FULL. Previously only `retrieveAdvanced` was instrumented, so the other strategies
  showed ONLY "LLM answer".
- **FR-5 (role/instructions toggles):** The test-mode guardrail toggle set MUST include `role` and
  `instructions` so the operator can strip the persona and demo the bare model. Default: all on.
- **FR-6 (visitor path unchanged):** None of the above may alter the production/visitor path except
  that HyDE is now off by default there too (a deliberate latency win); guardrails/persona always
  fully applied for visitors.

## Surface Area

- **nginx (no change needed):** the `X-Accel-Buffering: no` response header disables buffering
  per-response; no gateway config edit required.
- **backend:** `PublicChatController` (SSE headers); `AiProperties.RagConfig.hydeEnabled`;
  `application.yml` (`ai.rag.hyde-enabled`); `ChatRequest.enableHyde`; `RagService` (gate HyDE,
  thread `hydeOverride`, provider on multiQuery/hyde/compression); `ChatService` (compute
  `hydeOverride`; gate ROLE + INSTRUCTIONS blocks in `buildSystemPrompt`).
- **frontend:** `enableHyde` threaded ChatWidget→ChatPanel(checkbox)→useChat→chatApi (both paths);
  `GUARDRAIL_KEYS` += `role`, `instructions`; i18n.
- **e2e:** `rag-stream.spec.ts` — **liveness** assertion (first-stage → final-console gap > 2s),
  HyDE-off-by-default, HyDE-on-when-enabled.

## Why the stream wasn't verified live before (process fix)

The 044 e2e asserted the rows *existed* and the turn finalized — which passes whether they streamed
live OR arrived buffered at the end. The new e2e measures the **time gap** between the first stage
row and the terminal console, so a buffered (all-at-once) regression fails the test.

## Out of Scope

- Reducing multiQuery/compression latency (they remain LLM calls; only surfaced now). A future spec
  could make them cheaper (smaller max-tokens) or optional like HyDE.
