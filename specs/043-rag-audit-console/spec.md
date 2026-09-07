# Feature Specification: RAG Observability & Audit Console

**Feature ID:** 043
**Status:** Draft
**Created:** 2026-07-18
**Last Updated:** 2026-07-18
**Version:** 1.0.0

---

## Overview

### Problem Statement

The public profile chat runs a rich multi-stage RAG pipeline (multi-query expansion → HyDE → hybrid BM25+vector retrieval fused via RRF → LLM re-ranking → Graph RAG enrichment → contextual compression → answer generation), but **every intermediate artifact is discarded** — only the final answer survives. Spec 042 added a test-mode strategy selector (`?test_mode=true`) that surfaces a single telemetry line (`STRATEGY · Nms · N chars`), which is not enough to understand *why* a given answer came out the way it did, nor to compare strategies quantitatively.

Two gaps result:

1. **No historical record.** We cannot answer "which RAG strategy gives the best answers for the least cost?" because we never persist what each message actually retrieved, sent, spent, or scored. There is no data to build statistics on or to compare approaches over time.
2. **No live inspectability.** During demos and tuning we cannot see the pipeline's internal reasoning — the query variants, the candidate documents and their scores, the final prompt, the token/cost breakdown — so tuning is guesswork.

### Feature Summary

This feature adds **(1) always-on audit persistence** of the full RAG pipeline trace + final LLM call + cost estimate for **every** public profile chat message (default pipeline included, not only test mode), and **(2) a test-mode UI console** that expands the chat panel and renders that trace per message so operators can inspect everything the system considered and sent. The audit is the durable substrate for later statistics and strategy/quality comparison; test mode is the live window into it.

### Target Users

- **Platform operator / RAG tuner (Fernando)** — inspects the pipeline live via `?test_mode=true`, compares strategies, tunes retrieval/prompt/cost.
- **Data/analytics (future, same operator)** — queries the accumulated audit history to compute per-strategy averages (cost, tokens, latency, quality) and decide the production default.
- **End visitor (recruiter/anonymous)** — unaffected: sees the exact same chat as today. The audit is invisible to them; the console never renders without the explicit `?test_mode=true` flag.

---

## Constitution Compliance

**Applicable Principles:**
- **Principle 1: Simplicity First** — Reuses the existing pipeline, `LlmCompletionResult`, `RagasEvaluationService`, and Spec 042 test-mode wiring. Adds one audit table + one trace object, not a new subsystem.
- **Principle 3: Modern Java Standards** — Trace modeled as Java 21 records; JSONB payload persisted via existing Jackson `ObjectMapper`.
- **Principle 4: Data Sovereignty and Persistence** — Audit stored in the platform's own PostgreSQL; no third-party analytics.
- **Principle 6: Observability and Debugging** — This *is* an observability feature; complements existing structured logs and `llm_usage_event`.
- **Principle 7: Security and Credential Management** — Audit is admin/operator-only data; console gated behind `?test_mode=true`; no secrets persisted. See Security & Privacy.
- **Principle 9: Full-Stack Modularity** — RAG trace collection lives in the ai-chat module; persistence + orchestration in backend service layer; rendering in the frontend chat components. Clean layering.
- **Principle 10: Database Schema Evolution** — New table via a timestamped Liquibase migration with `<rollback>` and idempotent `<preConditions onFail="MARK_RAN">` (constitution Principle 15).
- **Principle 13: Event-Driven Architecture** — Audit persistence runs off the request hot path (async / post-response) so it never adds visible latency to the visitor's chat.

**N/A:** Principles 2, 5, 8, 11, 12 (no containerization change, no browser automation, no TravianBot reference, no action queue, no piggybacking).

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: Operator inspects the full pipeline for one question (test mode)

**Actor:** Platform operator
**Goal:** Understand exactly what the RAG pipeline retrieved, considered, and sent for a given question, and what it cost.
**Preconditions:** A published public profile exists; operator opens it with `?test_mode=true`.

**Steps:**
1. Operator opens `/p/{slug}?test_mode=true` and the chat panel.
2. The panel renders in an **expanded layout** (~2× wider, taller) — visibly different from the normal chat.
3. Operator picks a strategy in the Spec 042 selector and asks a question.
4. Under (or beside) the answer, a **trace console** renders collapsible sections: resolved strategy + pipeline path, multi-query variants, HyDE text, vector results, lexical (BM25) results, pre-rerank candidates with per-source scores, post-rerank order, graph insights, compression before/after, conversation history sent, the full final system prompt with char + token sizes, a token breakdown of the prompt, the answer, provider/model/latency, input/output/total tokens, and estimated cost (input / output / total).
5. Operator expands any section to read the detail.

**Success Criteria:**
- Every listed artifact is present and populated for a strategy that produces content.
- The default chat (no `?test_mode`) shows none of this and is pixel-unchanged from today.

#### Scenario 2: Always-on audit accrues silently (production pipeline)

**Actor:** End visitor (no test mode) + system
**Goal:** Build the historical dataset without affecting the visitor.
**Preconditions:** Any visitor chats on any public profile, with or without a strategy selected.

**Steps:**
1. Visitor sends a message; the default production pipeline runs.
2. System returns the answer with the same latency the visitor sees today.
3. Off the hot path, the system persists one audit row: the trace, tokens, cost estimate, quality scores (when computed), tenant/profile/session/message linkage.
4. If audit persistence fails, the chat is unaffected — the failure is logged and swallowed.

**Success Criteria:**
- One audit row exists per successfully answered message (default and strategy-selected alike).
- Visitor-visible latency is not measurably increased by the audit write.
- An audit failure never surfaces to the visitor and never blocks the answer.

#### Scenario 3: Operator compares strategies over time (aggregate stats)

**Actor:** Platform operator
**Goal:** Decide which strategy to make the production default based on accumulated data.
**Preconditions:** Audit history has accrued across strategies.

**Steps:**
1. Operator requests aggregate stats grouped by strategy over a time window.
2. System returns, per strategy: message count, avg/median latency, avg input/output/total tokens, avg estimated cost, and avg quality scores (where available).

**Success Criteria:**
- Stats are computed from persisted audit rows, grouped by strategy, over a requested period.

### Edge Cases

- **Empty retrieval** (`"No specific information available."`): trace records zero candidates and flags `emptyRetrieval`; console shows the empty state clearly; audit row still written.
- **Fallback triggered** (advanced → hybrid → simple): trace records the *resolved* path and a `fallbackUsed` flag with the reason; console shows both requested and resolved.
- **Degraded LLM response** (`LlmUnavailableException` graceful fallback): audit still records the retrieval trace + the degraded outcome (no answer tokens); marked `degraded`.
- **Unknown/blank strategy on the wire**: treated as DEFAULT (unchanged Spec 042 behavior); audit records `strategy=DEFAULT`.
- **Model without a pricing entry**: cost estimate stored as null/zero with an `unpricedModel` warning; tokens still recorded.
- **Very large trace** (long prompts/many candidates): trace payload is size-capped (per-field truncation with an explicit `truncated` marker) so a pathological message can't bloat storage unbounded.
- **Provider that returns only total tokens** (e.g. Ollama): input/output split may be 0/total; cost estimate degrades accordingly and is flagged.

---

## Functional Requirements

### Core Capabilities

**REQ-001: Structured RAG pipeline trace**
- **Description:** The retrieval pipeline must produce, alongside the context string it already returns, a structured trace capturing each stage's inputs/outputs for the strategy that ran. Existing callers that only need the context string must keep working.
- **Acceptance Criteria:**
  - For each stage that executed, the trace contains: multi-query variants; HyDE used flag + hypothetical text; vector (semantic) results; lexical (BM25) results; pre-rerank candidates each with bm25 rank, vector rank, and RRF score; post-rerank ordered list with scores; graph insights (mentioned skills, related skills, domains); compression input/output sizes; and the assembled context.
  - Stages that did not run for the selected strategy are marked absent, not fabricated.
  - The resolved pipeline path and any fallback (with reason) are recorded.

**REQ-002: Always-on audit persistence**
- **Description:** For every successfully processed public profile chat message — default pipeline or explicit strategy — the system persists exactly one audit record containing the trace, the final LLM call metrics, and the cost estimate. This is not gated by test mode.
- **Acceptance Criteria:**
  - An audit row is written for both default and strategy-selected messages.
  - The row links tenant, profile, session, the assistant chat message, and visitor (when present).
  - Persistence runs off the response hot path and never increases visitor-visible latency measurably.
  - A persistence error is logged and swallowed; it never fails or delays the chat response.

**REQ-003: Final LLM call metrics**
- **Description:** The audit and (in test mode) the console capture the final answer-generation call's metrics.
- **Acceptance Criteria:**
  - Records provider, model, latency, input tokens, output tokens, total tokens, and the answer text.
  - Records the full final system prompt with its size in characters and in tokens.
  - Records the conversation history actually sent (last N messages).
  - Provides a token breakdown of the final prompt across: system/instructions, retrieved context, conversation history, and user message.

**REQ-004: Cost estimation via per-model pricing config**
- **Description:** A configurable per-model price table (input $/1M tokens, output $/1M tokens) drives a cost estimate for the final LLM call. The estimate is planning-oriented (list prices), explicitly independent of the Max-subscription proxy's real marginal cost.
- **Acceptance Criteria:**
  - Pricing is configuration-driven and covers at least the currently configured chat model(s) (e.g. `claude-sonnet-4`).
  - Estimated input cost, output cost, and total are computed and persisted with the audit row.
  - A model with no pricing entry yields a null/zero estimate plus an `unpricedModel` warning; tokens are still recorded.

**REQ-005: RAG quality scores captured (reuse RAGAS)**
- **Description:** Reuse the existing RAGAS-style evaluator to score answer quality and persist the scores with the audit so approaches can be compared on quality, not just cost.
- **Acceptance Criteria:**
  - Faithfulness, relevance, and groundedness scores are computed (asynchronously, off the hot path) and stored on the audit row when available.
  - Absence of scores (evaluator failure/skip) does not block the audit row; the fields are simply null.

**REQ-006: Aggregate audit statistics**
- **Description:** Provide a way to retrieve aggregate statistics from the audit history, grouped by strategy over a time window, to power approach comparison.
- **Acceptance Criteria:**
  - Returns, per strategy over a requested period: message count, avg latency, avg input/output/total tokens, avg estimated total cost, and avg quality scores where present.
  - Access is restricted to authorized operators (see Security).

### User Interface Requirements

**REQ-UI-001: Expanded test-mode panel**
- **Description:** When `?test_mode=true`, the chat panel renders roughly double width and somewhat taller than the standard panel to accommodate the trace console; the standard (non-test) panel dimensions are unchanged.
- **Acceptance Criteria:**
  - With `?test_mode=true`, the panel is visibly ~2× wider and taller than the default panel.
  - Without `?test_mode`, panel dimensions and layout are identical to current production.
  - The expanded panel remains usable/scrollable on a normal desktop viewport; degrades gracefully (e.g. full-screen) on small screens.

**REQ-UI-002: Per-message trace console**
- **Description:** In test mode, each answered message renders a collapsible trace console beneath/beside the answer showing all REQ-001 / REQ-003 / REQ-004 artifacts, plus the resolved strategy and warnings.
- **Acceptance Criteria:**
  - Sections are individually collapsible and clearly labeled (localized en + pt-BR).
  - Documents/candidates display their scores (bm25 rank, vector rank, RRF, rerank score).
  - The final prompt is viewable in full with char + token sizes and the token breakdown.
  - Cost is shown as input / output / total, with the "estimate at list prices" caveat visible.
  - The existing Spec 042 one-line legend remains (as a summary header of the console).
  - Sections with no data (stage didn't run / empty retrieval) show an explicit empty state.

**REQ-UI-003: Default chat unchanged**
- **Description:** No visible change to the standard chat other than the invisible audit write.
- **Acceptance Criteria:**
  - Without `?test_mode`, no trace data is requested, transferred, or rendered.
  - Bundle/behavior for the normal visitor path is functionally identical to Spec 042 baseline.

### Data Requirements

**REQ-DATA-001: RAG audit record**
- **Description:** A durable, multi-tenant audit record per answered message.
- **Acceptance Criteria:**
  - Stores identity/linkage: tenant, profile, session, assistant chat message, visitor (nullable), created timestamp.
  - Stores request: question text, requested strategy (nullable = DEFAULT), resolved path, fallback flag+reason.
  - Stores metrics: retrieval ms, total pipeline ms, provider, model, input/output/total tokens, final prompt chars + tokens, prompt token breakdown.
  - Stores cost: estimated input, output, total (nullable when unpriced).
  - Stores quality: faithfulness, relevance, groundedness (nullable).
  - Stores the structured trace payload (JSON) with per-field truncation + `truncated` markers to bound size.
  - Indexed to support "group by strategy over a period" and "by profile/tenant over a period" queries efficiently (no full-table scans).

---

## Success Criteria

The feature will be considered successful when:

1. **Complete audit coverage:** Every successfully answered public profile chat message produces exactly one audit row, for both default and strategy-selected paths.
   - Measurement: Send N messages across default + each strategy on DEV; count audit rows = N; each links to its assistant message.

2. **Zero visitor impact:** The always-on audit adds no measurable latency to the visitor-visible response and never causes a chat failure.
   - Measurement: p95 response latency with audit enabled is within noise of the Spec 042 baseline; an injected audit-write failure still returns a normal answer.

3. **Full live trace in test mode:** With `?test_mode=true`, an operator can see, for a content-producing question, every pipeline artifact listed in REQ-UI-002, including the full final prompt with char + token sizes and the input/output/total cost estimate.
   - Measurement: Manual + automated check that each console section is present and populated for a rich profile.

4. **Unchanged default UX:** Without `?test_mode`, the chat is functionally identical to the Spec 042 baseline (no trace requested or rendered).
   - Measurement: Regression check that the default panel dimensions/behavior match baseline and no trace payload is fetched.

5. **Comparable approaches:** Aggregate stats can be produced per strategy (count, latency, tokens, cost, quality) from accrued audit history.
   - Measurement: The stats query returns grouped rows computed from persisted audit data over a chosen window.

---

## Key Entities

### RagAuditRecord

**Attributes:**
- `id`, `tenantId`, `profileId`, `sessionId`, `chatMessageId`, `visitorId` (nullable), `createdAt`
- `question` (text), `requestedStrategy` (nullable string; null = DEFAULT), `resolvedPath` (string), `fallbackUsed` (bool), `fallbackReason` (nullable)
- `retrievalMs`, `totalMs`, `provider`, `model`
- `inputTokens`, `outputTokens`, `totalTokens`, `promptChars`, `promptTokens`, `promptTokenBreakdown` (json: system/context/history/user)
- `estInputCost`, `estOutputCost`, `estTotalCost` (nullable decimals), `pricingModel` / `unpriced` flag
- `faithfulness`, `relevance`, `groundedness` (nullable)
- `trace` (JSON — the full structured pipeline trace, size-bounded)
- `warnings` (json array: emptyRetrieval, fallbackUsed, truncated, unpricedModel, degraded, …)

**Relationships:**
- Belongs to a tenant; references a Profile, a ChatSession, and the assistant ChatMessage; optionally a Visitor.

### RagTrace (embedded in the audit `trace` JSON; also the shape returned to the test-mode UI)

**Attributes:**
- `strategy`, `resolvedPath`, per-stage sub-objects: `multiQuery{variants}`, `hyde{used,text}`, `vectorResults[]`, `lexicalResults[]`, `preRerank[]{type,id,snippet,bm25Rank,vectorRank,rrfScore}`, `postRerank[]{...,rerankScore}`, `graph{mentionedSkills,relatedSkills,domains}`, `compression{beforeChars,afterChars}`, `history[]`, `finalPrompt{text,chars,tokens,breakdown}`, funnel counts, per-stage latencies.

**Relationships:**
- Serialized into `RagAuditRecord.trace`; a content-free/size-bounded subset is returned in the chat response only when test mode is active.

### ModelPricing (configuration, not a table)

**Attributes:**
- keyed by model name → `inputPerMillion`, `outputPerMillion`, optional `contextWindow`.

---

## Dependencies

### Internal Dependencies

- **Spec 042 (RAG Strategy Selector)** — test-mode flag, selector, `ragDebug`, and the chat wiring this feature extends.
- **Spec 040 (Legal Consent)** — the consent gate that already governs anonymous chat data capture.
- Existing services: `RagService` + sub-services (`MultiQueryExpander`, `HyDEService`, `HybridRetrievalService`, `ReRankingService`, `GraphRagService`, `ContextualCompressionService`), `RagasEvaluationService`, `LlmRouterService` (`completeWithRequestAudited` → `LlmCompletionResult`), `ChatService`, `VisitorService`, and the `llm_usage_event` model.

### External Dependencies

- None new. Cost figures are static config (list prices), not a live pricing API.

---

## Assumptions

1. **Scope = public profile chat only** for this iteration (the surface Spec 042 targets). JobFit visitor chat and application chat share RAG but are out of scope here (Out of Scope #1).
2. **Test mode is an operator tool**, not a public feature; the `?test_mode=true` flag is sufficient gating for the *rendering*, while the audit *data* and aggregate stats are operator-restricted.
3. **Persisting question + retrieved (owner-public) profile text + answer is acceptable**, consistent with the existing visitor chat audit (`visitorService.logChatMessage` already stores content + serialized LLM request) and Spec 040 consent. Profile content is the owner's own published data.
4. **Token counting** for the "prompt tokens/breakdown" can use the provider-reported input tokens for the total and a reasonable estimator (e.g. chars/4 or a tokenizer) for the per-segment breakdown; exactness of the breakdown is best-effort.
5. **Cost is an estimate at list prices**; the app runs through a Max-subscription proxy whose real marginal cost is ~zero — the estimate exists for planning and cross-strategy comparison, and this caveat is shown in the UI.
6. **Retention:** audit rows are kept indefinitely for now; a retention/pruning policy is a later concern (Out of Scope #4). Size is bounded per-row by trace truncation.
7. **Phasing:** Phase 1 = trace + always-on audit + final-call cost + expanded test-mode console + RAGAS capture + aggregate stats endpoint. Phase 2 = per-stage LLM/embedding token+cost attribution and richer analytics (see Out of Scope, deferred not excluded).

---

## Out of Scope

1. Applying the console/audit to **JobFit visitor chat** and **application chat** (future extension; same mechanism).
2. **Per-stage LLM + embedding token/cost attribution** for the intermediate calls (multi-query, HyDE, re-rank, compression). Phase 1 records the *final* answer call's cost; deeper sub-service instrumentation is Phase 2.
3. **Side-by-side multi-strategy comparison UI** (running one question across all strategies in one view) — the audit makes it possible later; not built now.
4. **Retention/pruning/export** tooling and a full analytics dashboard UI (only the aggregate stats endpoint is in Phase 1).
5. **Retrieved-doc → answer attribution** (which sentences of the answer used which doc) — deferred.
6. **Prompt-cache fine-grained attribution** (cache_read vs cache_creation) beyond what the provider already sums into input tokens.

---

## Security & Privacy Considerations

### Security Requirements
- Aggregate stats and any raw-audit read access are restricted to authorized operators (authenticated, tenant-scoped); the audit is not exposed on public endpoints.
- The test-mode console renders only under the explicit `?test_mode=true` flag and returns trace data only for that request; the default public path never receives trace payloads.
- No secrets, API keys, or BYOK credentials are persisted in the trace/audit.

### Privacy Requirements
- Captured data (visitor question, owner-public profile context, answer) is consistent with the existing visitor chat audit and Spec 040 consent; no new category of personal data is introduced.
- Trace payloads are size-bounded and store snippets/scores rather than unbounded raw dumps where practical.
- Multi-tenant isolation: every audit row carries `tenant_id` and is filtered by tenant on all reads.

---

## Performance Expectations

- **Response Time:** No measurable increase to visitor-visible chat latency; audit persistence and RAGAS scoring run off the hot path (async/post-response).
- **Throughput:** One audit row per answered message; JSONB trace on the order of a few KB (bounded by truncation).
- **Resource Usage:** Storage grows linearly with chat volume; indices keep the aggregate/stat queries off full-table scans.

---

## Error Handling

### Error Scenarios

**ERROR-001: Audit persistence fails**
- **User Experience:** None — the visitor receives the normal answer.
- **Recovery Path:** Failure is logged; the row is dropped for that message; chat continues.

**ERROR-002: Pricing missing for the model**
- **User Experience:** Console shows tokens with an `unpriced` note; cost fields blank.
- **Recovery Path:** Add a pricing entry in config; future messages get estimates.

**ERROR-003: RAGAS evaluation fails/times out**
- **User Experience:** Console quality section shows "not available".
- **Recovery Path:** Quality fields left null; retried on future messages; never blocks audit.

**ERROR-004: Trace exceeds size cap**
- **User Experience:** Console shows a "truncated" marker on affected sections.
- **Recovery Path:** Per-field truncation applied automatically; core metrics unaffected.

---

## Testing Scope

### Test Categories

**Functional Testing:**
- Backend: each strategy produces a trace with the expected populated stages; default pipeline also produces a trace + audit row.
- Backend: audit row written once per message, correctly linked; cost computed from pricing config; RAGAS fields populated when evaluator returns.
- Backend: aggregate stats endpoint groups by strategy over a window with correct averages.
- Frontend: test-mode panel renders expanded; console sections render populated for a rich profile; default panel unchanged.

**User Acceptance Testing:**
- Operator opens `?test_mode=true`, asks a question per strategy, verifies every console section (incl. full prompt, char/token sizes, cost) is present and sensible.
- Operator confirms the default chat is visually and behaviorally unchanged.

**Edge Case Testing:**
- Empty retrieval, fallback path, degraded LLM, unpriced model, oversized trace, total-only token provider.
- Audit-write failure injected → chat still returns an answer.

---

## Notes

- Implementation anchors (from code review, for the plan phase): `RagService.retrieveWithStrategy/retrieveContext` must surface a trace without breaking String-only callers; `ChatService.processMessage` is where the trace is completed (prompt + `LlmCompletionResult`) and the audit persisted; `RetrievedDocument` already exposes `bm25Rank`/`vectorRank`/`rrfScore`; `LlmResponse` already splits input/output/total tokens; `GraphRagService.GraphContext` exposes mentionedSkills/relatedBySkill/domains; `RagasEvaluationService` returns faithfulness/relevance/groundedness; `llm_usage_event` already records token splits (pricing/cost is the new part).
- Phase 1 delivers the entire *visible* feature (console + audit + final-call cost + quality + stats). Phase 2 is depth (per-stage cost attribution, comparison UI, attribution) and is deferred, not excluded.

---

## Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0   | 2026-07-18 | Initial specification | Claude (main) |
