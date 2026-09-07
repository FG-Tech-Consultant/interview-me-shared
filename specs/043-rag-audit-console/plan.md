# Plan 043 — RAG Observability & Audit Console

Extends Spec 042. Two deliverables: **(A) always-on audit** of the full RAG pipeline trace + final LLM call + cost, persisted for every public profile chat message; **(B) a test-mode UI console** (`?test_mode=true`) that expands the chat panel and renders that trace per message. Default chat unchanged except the invisible audit write.

**Phasing:** Phase 1 = everything visible + final-answer-call cost + RAGAS capture + stats endpoint (this plan). Phase 2 = per-stage LLM/embedding cost attribution + comparison UI (deferred; see spec Out of Scope).

**Version:** MINOR → `1.77.0`.

---

## Architecture decision — surfacing the trace without breaking callers

`RagService.retrieveWithStrategy/retrieveContext` return only `String`. Introduce a **mutable `RagTrace` collector** threaded through the private pipeline methods:

- Keep existing `retrieveContext(tenantId, q)` / `retrieveWithStrategy(tenantId, q, strategy)` as thin delegates that create a throwaway trace (existing callers unaffected).
- Add `retrieveContext(tenantId, q, RagTrace)` / `retrieveWithStrategy(tenantId, q, strategy, RagTrace)`.
- Private methods (`retrieveAdvanced`, `retrieveHybrid`, `retrieveHybridGraphRerank`, `retrieveWithFallback`, `retrieveWithQueryRouting`) accept the `RagTrace` and record stage data as they already compute it (multi-query variants, HyDE text, candidates w/ `bm25Rank`/`vectorRank`/`rrfScore`, reranked list, graph context, compression sizes, resolved path, fallback+reason, per-stage latencies).
- `HybridRetrievalService.retrieve` gets a trace-aware overload that records the **separate** raw vector-lane and lexical-lane (BM25) result lists before RRF fusion (needed for "vectorial results" vs "lexical results" as distinct sections).

`ChatService.processMessage` owns the trace lifecycle: create trace → retrieve with it → after assembling systemPrompt/history and calling the LLM, fill the final-call section (prompt text+chars+tokens+breakdown, history, answer, provider/model/latency, input/output/total tokens) → compute cost → **always** persist audit (async, errors swallowed) → return the trace in the response body **only when `request.debug()==true`** (test mode).

**Test-mode signal:** add explicit `ChatRequest.debug` (default false). Frontend sends `debug: testMode`. This cleanly separates "which pipeline" (`ragStrategy`, may be null=DEFAULT) from "show me the trace" (`debug`), so test mode can also inspect the DEFAULT production pipeline. Audit is written regardless of `debug`.

---

## Backend

### `ai-chat` module

1. **`RagTrace`** (`aichat.service`) — mutable collector: `strategy`, `resolvedPath`, `fallbackUsed`+`reason`, `multiQueryVariants`, `hydeUsed`+`hydeText`, `vectorResults[]`, `lexicalResults[]`, `preRerank[]`, `postRerank[]`, `graph{mentionedSkills,relatedSkills,domains}`, `compression{beforeChars,afterChars}`, funnel counts, `stageLatencies{}`, plus final-call fields set by ChatService. Setters/adders are null-safe no-ops when unused.
2. **`RagTraceDto`** (`aichat.dto`) + nested records (`DocRef{type,id,snippet,bm25Rank,vectorRank,rrfScore,rerankScore}`, `FinalPrompt{text,chars,tokens,breakdown}`, `CostEstimate{inputUsd,outputUsd,totalUsd,pricingModel,unpriced}`, `TokenBreakdown{system,context,history,user}`) — API/persistence shape. Built from `RagTrace` with **per-field truncation** (snippet cap, prompt/HyDE cap) + a `truncated` flag; `warnings[]`.
3. **`RagService`** — trace-aware overloads + private methods populate the trace (per decision above). No behavior change to the returned context string.
4. **`HybridRetrievalService`** — trace-aware `retrieve(...)` overload recording raw vector/lexical lanes.
5. **`LlmPricingService`** (`aichat.service`) — `CostEstimate estimate(model, inputTokens, outputTokens)` from config; unknown model → unpriced + warning.
6. **`AiProperties`** — add `pricing` map: `model → {inputPerMillion, outputPerMillion, contextWindow?}`. Seed `application.yml` with `claude-sonnet-4` (and current providers). Add a small `TokenEstimator` (chars≈/4) for the prompt breakdown; authoritative total tokens come from `LlmResponse.inputTokens`.
7. **`RagAuditRecord`** (`aichat.model`, JPA `@Entity` → table `rag_audit`) + **`RagAuditRepository`** — fields per spec REQ-DATA-001; `trace` as JSONB (Hibernate `@JdbcTypeCode(SqlTypes.JSON)` storing the serialized `RagTraceDto`); quality score columns nullable. Repository has the aggregate-by-strategy query (JPQL/native) over a period, tenant-scoped.
8. **`ChatResponse`** (`aichat.dto`) — add trailing nullable `ragTrace` (`RagTraceDto`); keep `ragDebug` (summary). New compat ctors; `degraded(...)` passes nulls.
9. **`ChatRequest`** (`aichat.dto`) — add `boolean debug` (default false) with compat ctors (3-arg and 4-arg from Spec 042 stay valid).

### `backend` module

10. **`RagAuditService`** (`backend.service`) — `@Async recordAndEvaluate(...)`: builds `RagAuditRecord` from the trace + final-call data + `LlmPricingService` cost, saves it, then runs `RagasEvaluationService.evaluate(tenantId, question, context, answer)` and updates the row with faithfulness/relevance/groundedness. All failures logged + swallowed. Also `getStats(tenantId, from, to)` → per-strategy aggregates DTO.
11. **`ChatService.processMessage`** — thread the `RagTrace`; fill final-call section; call `ragAuditService.recordAndEvaluate(...)` (fire-and-forget) for **both** default and strategy paths, and in the degraded-fallback branch too; attach `ragTrace` (built as `RagTraceDto`) to the response only when `request.debug()`.
12. **`RagAuditController`** (`backend.controller`) — `GET /api/chat/rag-audit/stats?from=&to=` (authenticated, tenant-scoped; `@Transactional(readOnly=true)`) → per-strategy aggregate stats. (Raw per-row browsing UI deferred.)

### `sboot` module

13. **Liquibase migration** `db/changelog/<ts>-create-rag-audit.xml` — `rag_audit` table (bigint id, tenant_id, profile_id, session_id, chat_message_id, visitor_id nullable, created_at, question text, requested_strategy varchar null, resolved_path varchar, fallback_used bool, fallback_reason varchar null, retrieval_ms int, total_ms int, provider varchar, model varchar, input_tokens/output_tokens/total_tokens int, prompt_chars int, prompt_tokens int, prompt_breakdown jsonb, est_input_cost/est_output_cost/est_total_cost numeric(12,6) null, pricing_model varchar null, unpriced bool, faithfulness/relevance/groundedness numeric(4,3) null, trace jsonb, warnings jsonb). Indexes: `(tenant_id, created_at)`, `(tenant_id, requested_strategy, created_at)`, `(profile_id, created_at)`. `<preConditions onFail="MARK_RAN"><not><tableExists.../></not></preConditions>` + `<rollback><dropTable/></rollback>`. Register in `db.changelog-master.yaml`.

---

## Frontend (`src/frontend`)

- **`types/chat.ts`** — `RagTrace` type (nested: docs w/ scores, finalPrompt, cost, tokenBreakdown, warnings); `ragTrace?` on `ChatResponse`/`ChatMessageDisplay`; `debug?` on request type.
- **`chatApi.sendMessage(slug, message, sessionToken, visitorToken?, ragStrategy?, debug?)`** — send `debug` only when true.
- **`useChat(slug, profileName, visitorToken, ragStrategy?, debug?)`** — forward `debug`; copy `response.ragTrace` (and `ragDebug`) onto the assistant message.
- **`ChatWidget`** — pass `debug={testMode}`; keep the selector; add a **`DEFAULT (production)`** option that sends null strategy (so the console can inspect the prod pipeline).
- **`ChatPanel`** — when `testMode`: expanded dims (`width: min(96vw, 820)`, `height: min(92vh, 720)`; mobile stays full-screen); render `<ChatTraceConsole>` per assistant message that has a trace.
- **`ChatTraceConsole.tsx`** (new, MUI `Accordion` sections; keep ≤200 lines, extract `TraceSection`/`TraceDocList`/`TokenBar` helpers) — sections: Strategy & path (+ fallback/warnings), Multi-query, HyDE, Vector results, Lexical results, Pre-rerank (scores), Post-rerank, Graph, Compression (before/after), Conversation history, Final prompt (full text + chars/tokens + breakdown bar), LLM response meta, Tokens, Cost (with "estimate @ list prices" caveat). Empty/absent stages show explicit empty state.
- **`ChatMessageBubble`** — keep the one-line `rag-debug-info` legend as the console summary header; render `ChatTraceConsole` beneath when `message.ragTrace` present.
- **`PublicProfilePage`** — already computes `testMode`; no change beyond passing through (Spec 042 wiring).
- **i18n** `chat.json` en + pt-BR — `trace.*` keys (pt-BR: ASCII, no accents per repo convention). Respect `import.meta.env.BASE_URL` for any paths (API client already does).
- **data-testids** (for E2E): `rag-trace-console`, `rag-trace-section-<key>`, `rag-trace-final-prompt`, `rag-trace-cost`, `rag-trace-tokens`.

---

## Data model (summary)

`rag_audit` (one row per answered message) — see migration in item 13. `trace`/`prompt_breakdown`/`warnings` are JSONB. Serialized `RagTraceDto` lives in `trace`. Multi-tenant: all reads filtered by `tenant_id`.

## API contract

| Method | Path | Auth | Body / Query | Response |
|--------|------|------|--------------|----------|
| POST | `/api/public/chat/{slug}/messages` | public (consent) | `ChatRequest{message,sessionToken,visitorToken,ragStrategy?,debug?}` | `ChatResponse{..., ragDebug?, ragTrace?}` (ragTrace only when `debug`) |
| GET | `/api/chat/rag-audit/stats?from&to` | authenticated (tenant-scoped) | — | `RagAuditStats{ perStrategy: [{strategy,count,avgLatencyMs,avgInputTokens,avgOutputTokens,avgTotalTokens,avgTotalCost,avgFaithfulness,avgRelevance,avgGroundedness}] }` |

---

## Constitution check

- **P1 Simplicity** ✅ reuses pipeline + RAGAS + Spec 042 wiring; one table, one collector. **P3 Java** ✅ records + JSONB via Hibernate. **P4 Data sovereignty** ✅ own Postgres. **P6 Observability** ✅ the feature itself. **P7 Security** ✅ stats tenant-scoped + authenticated; trace returned only when `debug`; no secrets stored. **P9 Modularity** ✅ ai-chat (trace/pricing/entity) / backend (audit service+controller) / frontend (console) split. **P10/P15 Migrations** ✅ timestamped, `<rollback>`, idempotent preConditions. **P13 Event-driven** ✅ audit + RAGAS off the hot path (`@Async`). N/A: P2, P5, P8, P11, P12.

**Gate: PASSED.**

---

## Tests / verification

- **ai-chat unit:** `RagTrace` population per strategy (mock sub-services) incl. fallback path; `LlmPricingService` cost math (priced + unpriced); `TokenEstimator` breakdown; `RagTraceDto` truncation + warnings.
- **backend unit:** `RagAuditService` builds a correct row (linkage, tokens, cost) and swallows persist/RAGAS failures; `ChatServiceTest`/`PublicChatControllerTest` keep compiling via compat ctors; `ChatService` returns `ragTrace` only when `debug`, and writes audit on default + strategy + degraded paths (verify via mock repository interaction); stats aggregation query.
- **migration:** idempotent re-run (MARK_RAN); rollback drops table.
- **Compile:** `cd src && ./gradlew :backend:classes :sboot:compileJava :ai-chat:classes :billing:classes -x test` (clear `sboot/build/libs/` first).
- **Frontend:** `npx tsc --noEmit` + `npm run lint`.
- **E2E (DEV):** extend the Spec 042 validation approach — with `?test_mode=true` the console + its sections render populated for a rich profile and the final-prompt/cost/tokens are present; without `?test_mode` no trace is fetched and the panel is default-sized; audit row creation verified via the stats endpoint delta (count increments) rather than a raw DB read.

## Deploy

Standard workflow (CLAUDE.md): bump `1.77.0` (gradle.properties + package.json) → clear `sboot/build/libs/` → `buildImage.sh 1.77.0` → tag latest → DEV → health → smoke + this feature's E2E → manual `?test_mode=true` check → promote PROD only when green (GET actuator only).

## Risks

- **Trace payload bloat** → per-field truncation + JSONB; bounded per row. **Async ordering** (RAGAS updates row after insert) → single `@Async` method does insert-then-update; no cross-thread race on the same row. **@Async + JPA detachment** → pass DTO/primitives into the async method, build+save entity inside its own transaction. **Prompt token exactness** → provider input tokens are authoritative for totals; per-segment breakdown is a documented estimate.

## Open decisions (resolved)

- [x] Test-mode signal → explicit `ChatRequest.debug`, not "strategy presence" (allows DEFAULT pipeline inspection).
- [x] Stats scope → tenant-scoped authenticated endpoint (operator = Fernando's tenant); platform-global view deferred.
- [x] Separate vector vs lexical lists → instrument `HybridRetrievalService` in Phase 1 (spec requires both).
- [x] Cost basis → list prices via config, with UI caveat (proxy real cost ≈ 0).
