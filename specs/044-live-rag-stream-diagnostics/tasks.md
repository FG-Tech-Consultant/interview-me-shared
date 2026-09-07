# Tasks: Live Streaming RAG Pipeline Diagnostics

**Feature ID:** 044
**Spec:** [spec.md](./spec.md) · **Plan:** [plan.md](./plan.md)

Legend: `[P]` = parallelizable with siblings · dependencies noted inline.

---

## Phase 1 — Backend foundation (event source)

- **T-001** — Add `StageEvent` record DTO (`ai-chat/dto/StageEvent.java`): `key, label, ms, ordinal, provider(nullable)`. `[P]`
- **T-002** — Extend `RagTrace`: `stageListener` + `setStageListener`, `stageOrdinal`, new `addStageLatency(name, ms, provider)` (old 2-arg delegates), `labelFor(key)` map, `accumulateStage(key, ms)` + `flushStage(key)`. Fire listener from the 3-arg add and from `flushStage`. Unit-test ordering + aggregation. Depends: T-001.

## Phase 2 — Split & enrich stage timers

- **T-003** — `HybridRetrievalService.retrieve`: wrap BM25 block → `accumulateStage("lexical", ms)`; wrap vector block → `accumulateStage("vector", ms)`. No logic/result change (NFR-3). Depends: T-002.
- **T-004** — `RagService.retrieveAdvanced`: after retrieval loop call `flushStage("lexical")` + `flushStage("vector")` (keep existing `retrieval` for 043 console). Emit `rerank` via 3-arg with provider name; add `defaultProviderName()` accessor on `LlmRouterService` if missing. Depends: T-002, T-003.
- **T-005** — Emit `dedup` stage where cheaply measurable (else omit per OQ-1). `[P]` after T-004.

## Phase 3 — Streaming service + endpoint

- **T-006** — Refactor `ChatService`: extract shared turn body into `runTurn(...)`; blocking `processMessage` delegates to it (prove non-test path unchanged by re-running smoke locally). Depends: none structurally, but do before T-007.
- **T-007** — `ChatService.processMessageStreaming(slug, request, StageSink sink)`: define `StageSink` (stage/message/error); set `trace.setStageListener(sink::stage)`; run `runTurn`; emit `llmAnswer` stage with provider; call `sink.message(...)`; failure → `sink.error(...)` mirroring degraded billing/quota semantics. Depends: T-006, T-002.
- **T-008** — `PublicChatController`: `POST /{slug}/messages/stream` → `SseEmitter` (produces `text/event-stream`); consent gate (428) replicated; bounded `streamExecutor` bean; `onTimeout/onCompletion` teardown; require test-mode signal else 400. Depends: T-007.
- **T-009** — Backend compile: `cd src && ./gradlew :sboot:bootJar -x test`. Depends: T-001..T-008.

## Phase 4 — Frontend stream consumer + live panel

- **T-010** — `types/chat.ts`: add `StageEvent`; add `stages?: StageEvent[]` to `ChatMessageDisplay`; reuse `status:'sending'`. `[P]`
- **T-011** — `chatApi.ts`: `sendMessageStream(slug, body, {onStage,onMessage,onError})` via `fetch` + `ReadableStream` reader + SSE frame parser; URL via `import.meta.env.BASE_URL`. Depends: T-010.
- **T-012** — `useChat.ts`: `sendMessageStream` path — optimistic user msg + assistant placeholder (`status:'sending'`, `stages:[]`); `onStage` appends row; `onMessage` finalizes (content, `ragDebug`, `ragTrace`, `delivered`); `onError` → `failed` + retry. Depends: T-011.
- **T-013** — `ChatStageTimeline.tsx` (new): render `stages` rows (`label · provider? · ms`) + running indicator while `sending`; `data-testid="rag-stage-timeline"` / `rag-stage-row`. `[P]` with T-012.
- **T-014** — `ChatMessageBubble.tsx`: mount `ChatStageTimeline` when `testMode` + assistant + (stages or sending), above existing `ragDebug`/`ChatTraceConsole`. Depends: T-013.
- **T-015** — `ChatWidget.tsx`: choose `sendMessageStream` when `testMode`, else existing `sendMessage`. Depends: T-012.
- **T-016** — i18n `timeline.*` labels in `locales/en/chat.json` + `locales/pt-BR/chat.json` (all stage keys + panel title). `[P]`
- **T-017** — Frontend typecheck: `cd src/frontend && npx tsc --noEmit` (or e2e `tsc`). Depends: T-010..T-016.

## Phase 5 — Tests, build, deploy DEV

- **T-018** — E2E `rag-stream.spec.ts` (or extend test-mode spec): `?test_mode=true`, send question, assert `rag-stage-timeline` shows distinct `lexical` + `vector` rows, a `rerank` row with provider, and message finalizes. DEV only. Depends: T-017, deploy.
- **T-019** — Version bump MINOR in `gradle.properties` + `frontend/package.json`; `buildImage.sh X.Y.Z`; tag latest; deploy **DEV only** (`others/docker`); verify `/actuator/info` version. Depends: T-009, T-017.
- **T-020** — Smoke (non-test path) + T-018 streaming spec against DEV — both green (SM-4). Depends: T-019.
- **T-021** — Commit + push. PROD promotion deferred until DEV green + user go (constitution gating). Depends: T-020.

---

## Parallelism map

- Wave A: T-001 → T-002 (foundation, serial).
- Wave B (after T-002): T-003 → T-004 → T-005; T-006 in parallel.
- Wave C (after T-006/T-007): T-008 → T-009.
- Wave D (frontend, mostly parallel after T-010): T-011→T-012, T-013→T-014, T-015, T-016 → T-017.
- Wave E: T-019 → T-020 → T-021, with T-018 authored during Wave D and run in Wave E against DEV.
