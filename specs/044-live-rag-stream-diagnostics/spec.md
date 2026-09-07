# Feature Specification: Live Streaming RAG Pipeline Diagnostics

**Feature ID:** 044
**Status:** Draft
**Created:** 2026-07-20
**Last Updated:** 2026-07-20
**Version:** 1.0.0

---

## Overview

### Problem Statement

Spec 043 made the multi-stage RAG pipeline fully inspectable — but only **after the fact**. Every per-stage latency (`multiQuery`, `hyde`, `retrieval`, `rerank`, `graph`, `compression`) is already measured in `RagTrace.stageLatencies` and rendered by `ChatTraceConsole`, yet all of it arrives in **one blocking JSON response** at the end of the turn. During tuning and demos, the operator stares at a spinner for the whole pipeline (often multiple LLM round-trips) and only then sees where the time went — as a static table.

There is no **live, incremental** feedback. The operator cannot watch `lexical query 12ms` land, then `vector query 40ms`, then `re-rank [openai] 210ms` tick in as each stage completes. Partial feedback — the ability to react to each stage as it happens — is exactly what makes tuning fast and demos legible.

Two concrete gaps remain from 043:

1. **No live delivery.** The chat transport is 100% request/response blocking (`POST /api/public/chat/{slug}/messages` → `ChatResponse`). Timings exist but are withheld until the end.
2. **Two operator-relevant stages are not individually timed.** BM25/lexical and vector search are collapsed under one `retrieval` timer inside `HybridRetrievalService.retrieve`, and the re-rank timing does not carry the **provider name** the operator asked to see (`re-rank [provider] xxms`).

### Feature Summary

This feature adds a **test-mode-only streaming variant** of the chat turn that emits each RAG pipeline stage's timing as a discrete Server-Sent Event **the moment the stage completes**, followed by the final answer. The frontend, when `?test_mode=true`, consumes this stream and renders a **live stage timeline** that fills in row-by-row. It reuses the existing `?test_mode=true` gate (Spec 042) and the existing `RagTrace` instrumentation (Spec 043) as the event source — nothing about the pipeline's logic changes; only *when* its already-measured numbers reach the UI changes. It additionally **splits the `retrieval` timer into `lexical` + `vector`** and attaches the **provider name** to the `rerank` event, matching the operator's exact ask.

### Target Users

- **Platform operator / RAG tuner (Fernando)** — opens a profile with `?test_mode=true`, sends a question, and watches each stage's latency stream in live so he can give partial feedback and spot slow stages instantly.
- **End visitor (recruiter/anonymous)** — **completely unaffected.** Without `?test_mode=true` the existing blocking endpoint is used verbatim. The streaming path is never engaged, no new latency, no behavioral change.

---

## Constitution Compliance

**Applicable Principles:**
- **Principle 1: Simplicity First** — No new pipeline logic. Reuses `RagTrace` (already emits per-stage ms), the `?test_mode=true` gate (Spec 042), and the existing `RagDebugInfo`/`RagTraceDto` shapes. Adds one streaming endpoint + one event sink; the non-test path is untouched.
- **Principle 6: Observability and Debugging** — This *is* an observability feature; it makes the 043 audit trace legible in real time.
- **Principle 9: Full-Stack Modularity** — Stage-event emission lives in the ai-chat module (on `RagTrace`); SSE orchestration in the backend service/controller; live rendering in the frontend chat components. Clean layering, mirrors 043.
- **Principle 7: Security and Credential Management** — Streaming path is gated behind `?test_mode=true` exactly like 042/043; no secrets in events; content-free timing payloads by default.
- **Principle 13: Event-Driven Architecture** — Stage events are pushed as they occur; the visitor's normal (non-test) hot path is never touched, so no added latency for real users.

**N/A:** Principles 2, 5, 8, 10, 11, 12, 14 — no schema change (no new table; the 043 audit persistence is reused as-is), no containerization change, no browser automation, no action queue.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: Operator watches the pipeline stream live (test mode)

**Actor:** Platform operator
**Goal:** See each RAG stage's latency the moment it finishes, not at the end.
**Preconditions:** A published public profile exists; operator opens it with `?test_mode=true`.

**Steps:**
1. Operator types a question and sends it.
2. A **Live Pipeline** panel appears immediately under the pending assistant message, showing stage rows in a "running" state.
3. As each stage completes, a row fills in with its label and latency, in order, e.g.:
   - `multi-query · 180 ms`
   - `HyDE · 240 ms`
   - `lexical (BM25) · 12 ms`
   - `vector (pgvector) · 41 ms`
   - `re-rank · openai · 210 ms`
   - `graph · 8 ms`
   - `compression · 260 ms`
   - `LLM answer · openai · 1.9 s`
4. When the final `message` event arrives, the assistant bubble renders the answer and the panel shows a total.
5. The already-existing `ChatTraceConsole` (full 043 trace) still renders below, unchanged, for deep inspection.

**Expected Outcome:** The operator perceives the pipeline progressing stage-by-stage in real time, and can correlate a slow answer to the exact offending stage without waiting for the whole turn.

#### Scenario 2: Normal visitor is unaffected (no test mode)

**Actor:** Anonymous recruiter
**Preconditions:** Opens the profile normally (no `test_mode`).
**Expected Outcome:** Identical to today — the blocking `POST /messages` endpoint returns one `ChatResponse`. No stream is opened, no live panel, zero behavioral or latency change.

#### Scenario 3: Stream fails mid-turn → graceful fallback

**Actor:** Platform operator
**Preconditions:** Test mode; the SSE connection drops or the backend errors mid-pipeline.
**Expected Outcome:** The UI surfaces an `error` event (or a broken-stream detection), marks the message `failed`, and the operator can retry. No partial answer is presented as complete. The visitor-facing blocking path is unaffected by any streaming failure because it is a separate code path.

---

## Functional Requirements

- **FR-1 (Streaming turn endpoint):** A test-mode streaming variant of the chat turn MUST emit, over a single connection, an ordered sequence of `stage` events (one per completed pipeline stage) followed by exactly one terminal `message` event (the answer + session/quota metadata) or one `error` event.
- **FR-2 (Reuse existing gate):** The streaming path MUST only be engaged when the request is in test mode (the same condition that today enables `ragStrategy`/`debug`, driven by `?test_mode=true`). Non-test requests MUST use the existing blocking endpoint verbatim.
- **FR-3 (Stage event contents):** Each `stage` event MUST carry: stage key (`multiQuery|hyde|lexical|vector|dedup|rerank|graph|compression`), a human label, elapsed ms for that stage, an ordinal index, and — where the stage invoked an LLM — the provider name (e.g. `openai`, `ollama`, `claude`, `gemini`). Events MUST be content-free by default (timings/metadata only), matching 042/043 privacy posture.
- **FR-4 (Split lexical vs vector):** The current single `retrieval` stage timer MUST be split so that lexical/BM25 search and vector/pgvector search emit **separate** `lexical` and `vector` events with independent latencies.
- **FR-5 (Re-rank provider):** The `rerank` event MUST include the provider name used for the LLM-as-reranker call.
- **FR-6 (Terminal answer parity):** The terminal `message` event MUST carry the same core fields the blocking `ChatResponse` provides today (answer text, `sessionToken`, `messageId`, `quotaInfo`, `source`) so the frontend can finalize the message identically. The full 043 `ragTrace` MAY be included on the terminal event when `debug=true`.
- **FR-7 (Live rendering):** In test mode the frontend MUST render a live stage timeline that appends a row per `stage` event as it arrives, and finalize the assistant message on the `message` event. The existing `ChatTraceConsole` MUST continue to render (unchanged) for full trace inspection.
- **FR-8 (Ordering & completeness):** Stage events MUST arrive in pipeline execution order. A stage that is skipped for a given strategy simply emits no event (the timeline shows only stages that ran).
- **FR-9 (Failure handling):** On any pipeline/LLM failure mid-stream, the endpoint MUST emit a terminal `error` event and close; the frontend MUST mark the message `failed` and allow retry. Billing/quota semantics MUST match the existing degraded-path behavior of the blocking endpoint.

### Non-Functional Requirements

- **NFR-1 (Zero impact on real users):** The visitor (non-test) path MUST be byte-for-byte the current behavior; the streaming code path is additive and isolated.
- **NFR-2 (No new persistence):** Reuse the 043 async audit persistence as-is. No new table or migration.
- **NFR-3 (No pipeline logic change):** Retrieval/ranking/answer quality MUST be identical between blocking and streaming paths for the same input+strategy — only the delivery differs. Stage-splitting (FR-4) MUST NOT change what is retrieved.
- **NFR-4 (Backpressure/timeout safety):** The SSE emitter MUST have a sane timeout and clean teardown so a dropped client does not leak threads.

---

## Success Metrics

- **SM-1:** In test mode, the first `stage` event reaches the UI before the full turn completes (measurable time-to-first-stage < time-to-final-answer).
- **SM-2:** `lexical` and `vector` appear as two distinct rows with independent latencies.
- **SM-3:** `rerank` and `LLM answer` rows show a provider name.
- **SM-4:** Non-test smoke suite is green and unchanged (proving the visitor path is untouched).

---

## Surface Area

**Backend (`src/ai-chat`, `src/backend`):**
- `RagTrace` — add an optional stage-event listener fired from `addStageLatency(...)`.
- `HybridRetrievalService.retrieve` — split the `retrieval` timing into `lexical` + `vector` sub-timers, each reported to the trace.
- `ReRankingService.reRank` — surface the provider name for the rerank event.
- `RagService.retrieveAdvanced` (+ other strategy paths as feasible) — emit `dedup` where applicable; ensure split timers report through the listener.
- `ChatService` — a streaming variant of `processMessage` that wires the stage-event sink into the trace and produces stage callbacks + terminal result.
- `PublicChatController` — a new streaming endpoint returning `SseEmitter` (test-mode only).
- New DTO(s): a `StageEvent` record; a terminal event carrying `ChatResponse` fields.

**Frontend (`src/frontend`):**
- `chatApi.ts` — a `sendMessageStream` using `fetch` + `ReadableStream` to consume SSE (POST body).
- `useChat.ts` — incremental state: append the user message, open the stream, push stage rows live, finalize on terminal event.
- New component `ChatStageTimeline.tsx` (live rows), mounted in test mode near the pending assistant message.
- `types/chat.ts` — `StageEvent`, live-timeline state on the display message.
- `locales/en/chat.json` + `locales/pt-BR/chat.json` — stage labels + panel strings.

**Tests (`e2e`):**
- A streaming test-mode spec asserting live stage rows appear (lexical + vector distinct, provider on rerank) and the message finalizes.

---

## Out of Scope

- Streaming the **answer tokens** themselves (token-by-token LLM output). This spec streams **stage timings + one final answer chunk**, not incremental answer text. (Could be a follow-up 045.)
- Any change to the visitor-facing blocking endpoint or its response shape.
- New persistence / analytics tables (043 audit is reused).
- Role/auth gating beyond the existing `?test_mode=true` URL flag (kept identical to 042/043).
- WebSocket / bidirectional transport — the data flow is server→client only; SSE is sufficient.
- Splitting embedding-generation into its own timed sub-stage beyond what falls naturally under `vector`.

---

## Open Questions

- **OQ-1:** Should `dedup` (currently inline `putIfAbsent`, ~sub-millisecond) get its own row, or be folded into `vector`? *Default: emit it when cheaply measurable; otherwise omit — the timeline only shows stages that ran.*
- **OQ-2:** Multi-query fan-out calls `HybridRetrievalService.retrieve` N times in a loop; do we emit N lexical/vector pairs or one aggregate? *Default: aggregate per turn (sum) into single `lexical`/`vector` rows to keep the timeline readable, matching how `retrieval` aggregates today.*
