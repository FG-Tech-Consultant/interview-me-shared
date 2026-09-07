# Implementation Plan: Live Streaming RAG Pipeline Diagnostics

**Feature ID:** 044
**Spec:** [spec.md](./spec.md)
**Status:** Draft
**Created:** 2026-07-20

---

## 1. Design Overview

The pipeline already measures every stage (`RagTrace.stageLatencies`) and the 043 console already renders the whole trace after the fact. The **only** new capability is *live delivery*: turn `RagTrace` into an event source, add a streaming transport (SSE over POST) engaged only in test mode, and render rows as they arrive.

Guiding constraints:
- **Zero change to the visitor path.** The blocking `POST /messages` → `ChatResponse` stays byte-for-byte. Streaming is a separate, additive endpoint + service path.
- **Reuse, don't rebuild.** `RagTrace` is the event bus; `?test_mode=true` is the gate; `RagDebugInfo`/`RagTraceDto` shapes are reused on the terminal event.
- **No new DB, no migration.** 043 async audit persistence is reused as-is.

Data flow (test mode only):

```
Frontend (fetch + ReadableStream)
   │  POST /api/public/chat/{slug}/messages/stream   (body = ChatRequest)
   ▼
PublicChatController.streamMessage → returns SseEmitter, runs work on executor
   ▼
ChatService.processMessageStreaming(slug, req, StageSink sink)
   │   wires sink into RagTrace.setStageListener(...)
   ▼
RagService / HybridRetrievalService / ReRankingService ... (unchanged logic)
   │   each stage → trace.addStageLatency(key, ms[, provider]) → fires listener
   ▼   ─ stage events streamed live ─►  SSE: event: stage  data: {...}
final answer built → terminal event ─►  SSE: event: message data: {ChatResponse-fields}
                     on failure     ─►  SSE: event: error   data: {...}
```

---

## 2. Backend Design (`src/ai-chat`, `src/backend`)

### 2.1 `StageEvent` DTO (new)
`src/ai-chat/.../aichat/dto/StageEvent.java` — Java 21 record:
```java
public record StageEvent(
    String key,        // multiQuery|hyde|lexical|vector|dedup|rerank|graph|compression
    String label,      // human label, e.g. "lexical (BM25)"
    long ms,           // elapsed for this stage
    int ordinal,       // 0-based execution order
    String provider    // nullable; set for LLM-backed stages (rerank, and LLM answer)
) {}
```

### 2.2 `RagTrace` as event source (extend)
`src/ai-chat/.../aichat/service/RagTrace.java`:
- Add `private transient Consumer<StageEvent> stageListener;` + `setStageListener(...)` + `private int stageOrdinal;`.
- Keep `addStageLatency(String name, long ms)` (existing callers unchanged) → delegates to new `addStageLatency(name, ms, null)`.
- Add `addStageLatency(String name, long ms, String provider)`: writes `stageLatencies`, then if `stageListener != null` fires `new StageEvent(name, labelFor(name), ms, stageOrdinal++, provider)`.
- Add a small `labelFor(key)` map (also mirrored as i18n keys on the frontend).
- **Aggregation helpers** for the split (see 2.3): `accumulateStage(String key, long ms)` sums into a private `Map<String,Long> stageAccum` **without** firing; `flushStage(String key)` moves the accumulated value into `stageLatencies` and fires the listener **once**. This keeps multi-query fan-out from emitting N rows (OQ-2 default = aggregate).

This is the single elegant insertion point — the numbers are already computed at these call sites.

### 2.3 Split `retrieval` → `lexical` + `vector` (FR-4)
`src/ai-chat/.../aichat/service/HybridRetrievalService.retrieve(...)`:
- Wrap the BM25 block (`findByBm25` + `bm25ContentEmbeddings`) in `nanoTime` → `trace.accumulateStage("lexical", ms)`.
- Wrap the vector block (query-embedding + `findByVectorSimilarity` + `findTopKBySimilarity`) → `trace.accumulateStage("vector", ms)`.
- These accumulate across the N multi-query invocations; `RagService.retrieveAdvanced` calls `trace.flushStage("lexical")` and `trace.flushStage("vector")` right after the retrieval loop (replacing/alongside the existing single `addStageLatency("retrieval", …)`, which we keep for 043 console back-compat).

### 2.4 Re-rank provider (FR-5)
`src/ai-chat/.../aichat/service/ReRankingService.reRank(...)` uses `LlmRouterService`; the provider resolves from `aiProperties.getDefaultProvider()` (or the client's `getProvider()`). Surface it: after the rerank stage timing in `RagService.retrieveAdvanced`, emit `trace.addStageLatency("rerank", ms, provider)`. Provider obtained from the router (`llmRouter.defaultProviderName()` helper, thin accessor over `aiProperties.getDefaultProvider()`). Same treatment optionally for `multiQuery`/`hyde`/`compression` (all LLM-backed) — provider is a nice-to-have there, required only for `rerank` and the final answer.

### 2.5 Streaming service path
`src/backend/.../service/ChatService.java` — add:
```java
public void processMessageStreaming(String slug, ChatRequest request, StageSink sink) { ... }
```
where `StageSink` is a functional interface `{ void stage(StageEvent e); void message(ChatResponse r); void error(String code, String msg); }` (or reuse a `Consumer` trio). Implementation:
- Reuse **all** of `processMessage`'s existing steps (resolve profile, session, rate-limit, billing, save user msg, build history, system prompt, LLM call, persist, audit) — factor the shared body so blocking and streaming call the same core, differing only in that streaming sets `trace.setStageListener(e -> sink.stage(e))` before retrieval and calls `sink.message(...)` at the end.
- On the LLM answer, emit a synthetic final stage `trace.addStageLatency("llmAnswer", llmMs, llmResponse.provider())` so the timeline shows the answer latency + provider before the terminal `message`.
- Failure path mirrors the existing degraded branch: emit `error` (or a degraded `message`) with the same billing/quota semantics.

**Refactor note:** extract the current `processMessage` body into a private `runTurn(profile, session, request, RagTrace trace)` returning a result object; the blocking endpoint wraps it and serializes; the streaming endpoint wraps it with a listener attached. This guarantees NFR-3 (identical logic, delivery-only difference).

### 2.6 SSE endpoint (test-mode only)
`src/backend/.../controller/PublicChatController.java` — add:
```java
@PostMapping(value = "/{slug}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public SseEmitter streamMessage(@PathVariable String slug,
                                @Valid @RequestBody ChatRequest request,
                                HttpServletRequest httpRequest) {
    // same consent gate (428) as sendMessage
    SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS); // e.g. 120_000
    streamExecutor.execute(() -> {
        try {
            chatService.processMessageStreaming(slug, request, new StageSink() {
                public void stage(StageEvent e)   { trySend(emitter, "stage",   e); }
                public void message(ChatResponse r){ trySend(emitter, "message", r); emitter.complete(); }
                public void error(String c,String m){ trySend(emitter, "error", Map.of("code",c,"message",m)); emitter.complete(); }
            });
        } catch (Exception ex) { emitter.completeWithError(ex); }
    });
    return emitter;
}
```
- `streamExecutor`: a bounded `ThreadPoolTaskExecutor` bean (or reuse an existing async executor) so a dropped client can't leak threads (NFR-4). `SseEmitter.onTimeout`/`onCompletion` clean up.
- Keep `@LlmResilience` semantics consistent with the blocking endpoint where applicable (streaming may need the resilience aspect adapted or handled inside the service; if the aspect can't wrap a void/emitter method cleanly, replicate the graceful-fallback as an `error`/degraded `message` inside the service).
- **Gate:** the endpoint exists but is only *called* by the frontend in test mode. Optionally hard-gate server-side by requiring `request.debug()` or a `stream` flag so it isn't a public firehose. Decision: require the request to be a test-mode request (carry the existing `debug`/`ragStrategy` signal); otherwise 400. Keeps parity with 042/043 exposure.

### 2.7 SSE payload encoding
Each event serialized as JSON via the existing Jackson `ObjectMapper`. Frame format is standard SSE (`event: <name>\n data: <json>\n\n`), which `SseEmitter.event().name(...).data(obj, APPLICATION_JSON)` produces.

---

## 3. Frontend Design (`src/frontend`)

### 3.1 Types (`src/frontend/src/types/chat.ts`)
- `export interface StageEvent { key: string; label: string; ms: number; ordinal: number; provider?: string | null }`
- Extend `ChatMessageDisplay` with `stages?: StageEvent[]` and reuse `status: 'sending'` (already defined, currently unused) for the in-progress streamed assistant message.

### 3.2 Stream client (`src/frontend/src/api/chatApi.ts`)
Add `sendMessageStream(slug, body, handlers)`:
```ts
const res = await fetch(`${import.meta.env.BASE_URL}api/public/chat/${slug}/messages/stream`, {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
});
const reader = res.body!.getReader();
const decoder = new TextDecoder();
let buf = '';
// parse SSE frames split by \n\n; dispatch by `event:` line → handlers.onStage / onMessage / onError
```
- URL uses `import.meta.env.BASE_URL` (subpath rule). No auth token (matches the anonymous `publicChatClient` posture).
- Robust frame parser: accumulate, split on `\n\n`, read `event:`/`data:` lines.

### 3.3 Hook (`src/frontend/src/hooks/useChat.ts`)
- Add `sendMessageStream` alongside the existing `sendMessage`. `ChatWidget` chooses which based on `testMode`.
- Optimistically append the user message + an assistant placeholder with `status:'sending'`, `stages:[]`.
- `onStage(e)` → append `e` to that message's `stages` (immutable update).
- `onMessage(r)` → set content, `status:'delivered'`, copy `ragDebug`/`ragTrace` (parity with existing finalize).
- `onError` → `status:'failed'`, allow retry (reuse existing failed-message UX).

### 3.4 Live panel (`src/frontend/src/components/chat/ChatStageTimeline.tsx`, new)
- Renders `message.stages` as rows: `label · [provider ·] ms`, with a subtle "running" indicator for the not-yet-arrived tail while `status==='sending'`.
- Mounted from `ChatMessageBubble.tsx` when `testMode && message.role==='assistant' && (message.stages?.length || status==='sending')`, above the existing `ragDebug`/`ChatTraceConsole` blocks (which continue to render unchanged on the terminal event).
- `data-testid="rag-stage-timeline"`, rows `data-testid="rag-stage-row"`.

### 3.5 i18n (`src/frontend/src/locales/{en,pt-BR}/chat.json`)
- Add a `timeline` block: panel title + per-stage labels (`multiQuery`, `hyde`, `lexical`, `vector`, `dedup`, `rerank`, `graph`, `compression`, `llmAnswer`) mirroring backend `labelFor`. Consume via `t('timeline.<key>', { defaultValue })` (existing pattern in `ChatTraceConsole`).

---

## 4. Security & Privacy

- Same exposure as 042/043: engaged only via `?test_mode=true`; stage events are content-free (timings + provider + counts), no retrieved text, no secrets.
- Server-side: streaming endpoint requires the test-mode signal (`debug`/`ragStrategy`) to avoid becoming an unauthenticated firehose; otherwise 400.
- Consent gate (428) replicated from the blocking endpoint.

## 5. Failure & Resilience

- Bounded executor + `SseEmitter` timeout + `onTimeout/onCompletion` teardown (NFR-4).
- Mid-stream failure → terminal `error` event; frontend marks `failed`, retry allowed.
- Billing/quota on failure mirrors the blocking degraded path (no double-charge, same free-tier/coin semantics).
- The visitor blocking path is a fully separate code path — no streaming failure can affect it.

## 6. Testing Strategy

- **Backend:** unit test that `RagTrace` fires the listener in order and that `flushStage` aggregates; a slice/integration test hitting `/messages/stream` asserting event sequence (`stage*` then one `message`).
- **E2E (`e2e`):** test-mode spec — send a question with `?test_mode=true`, assert `rag-stage-timeline` appears, contains distinct `lexical` and `vector` rows, a `rerank` row with a provider, and the message finalizes. Runs **against DEV only**.
- **Regression:** existing `smoke.spec.ts` (non-test path) must stay green — proves the visitor path is untouched (SM-4).

## 7. Rollout

1. Backend + frontend on `main` (small, isolated; no worktree fan-out needed).
2. `./gradlew :sboot:bootJar -x test` compile check; `tsc --noEmit`.
3. Version bump (MINOR — new feature) in `gradle.properties` + `frontend/package.json`.
4. `buildImage.sh` → deploy **DEV only** → verify `/actuator/info` → smoke + new streaming spec against DEV.
5. Commit + push. PROD only after DEV green (per constitution gating).

## 8. Module / File Map

| Layer | File | Change |
|-------|------|--------|
| ai-chat dto | `dto/StageEvent.java` | **new** record |
| ai-chat svc | `service/RagTrace.java` | listener + `addStageLatency(…,provider)` + accumulate/flush |
| ai-chat svc | `service/HybridRetrievalService.java` | split lexical/vector sub-timers |
| ai-chat svc | `service/ReRankingService.java` / `RagService.java` | emit `rerank` with provider; `flushStage` after retrieval loop; `llmAnswer` stage |
| ai-chat svc | `service/LlmRouterService.java` | thin `defaultProviderName()` accessor (if not already exposed) |
| backend svc | `service/ChatService.java` | extract `runTurn(...)`; add `processMessageStreaming(...)` + `StageSink` |
| backend web | `controller/PublicChatController.java` | `POST /{slug}/messages/stream` → `SseEmitter`; executor bean |
| frontend | `types/chat.ts` | `StageEvent`, `stages?` on display message |
| frontend | `api/chatApi.ts` | `sendMessageStream` (fetch + ReadableStream) |
| frontend | `hooks/useChat.ts` | streaming send + incremental state |
| frontend | `components/chat/ChatStageTimeline.tsx` | **new** live panel |
| frontend | `components/chat/ChatMessageBubble.tsx` | mount timeline in test mode |
| frontend | `components/chat/ChatWidget.tsx` | pick stream vs blocking by `testMode` |
| frontend i18n | `locales/{en,pt-BR}/chat.json` | `timeline.*` labels |
| e2e | `tests/rag-stream.spec.ts` (or extend test-mode spec) | live timeline assertions |
