# Tasks 043 — RAG Observability & Audit Console

Story map (from spec scenarios): **US1** = test-mode UI console (Scenario 1) · **US2** = always-on audit persistence (Scenario 2) · **US3** = aggregate stats (Scenario 3). US1 and US2 share the backend trace foundation (Phase 2). Version bump: MINOR → `1.77.0`.

---

## Phase 1 — Foundation (backend scaffolding, blocks everything)

- [ ] T-001 [P] Add pricing config to `AiProperties` (`src/ai-chat/src/main/java/com/interviewme/aichat/config/AiProperties.java`): `pricing` map `model → {inputPerMillion, outputPerMillion, contextWindow?}`; seed `application.yml` (`src/sboot/src/main/resources/application.yml`) with `claude-sonnet-4` + configured providers.
- [ ] T-002 [P] `TokenEstimator` util (`src/ai-chat/src/main/java/com/interviewme/aichat/service/TokenEstimator.java`): chars≈/4 estimate helper for prompt-segment breakdown (authoritative totals still come from provider tokens).
- [ ] T-003 [P] `LlmPricingService` (`src/ai-chat/src/main/java/com/interviewme/aichat/service/LlmPricingService.java`): `CostEstimate estimate(model, inputTokens, outputTokens)`; unknown model → unpriced + warning.
- [ ] T-004 Liquibase migration `src/sboot/src/main/resources/db/changelog/<yyyyMMddHHmmss>-create-rag-audit.xml`: `rag_audit` table + JSONB `trace`/`prompt_breakdown`/`warnings` + indexes `(tenant_id,created_at)`, `(tenant_id,requested_strategy,created_at)`, `(profile_id,created_at)`; `<preConditions onFail="MARK_RAN">` + `<rollback>`. Register in `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml`.
- [ ] T-005 `RagAuditRecord` entity (`src/ai-chat/src/main/java/com/interviewme/aichat/model/RagAuditRecord.java`) mapping `rag_audit`, JSONB via `@JdbcTypeCode(SqlTypes.JSON)`; nullable quality/cost columns.
- [ ] T-006 `RagAuditRepository` (`src/ai-chat/src/main/java/com/interviewme/aichat/repository/RagAuditRepository.java`): save + tenant-scoped aggregate-by-strategy query over `[from,to]`.

## Phase 2 — RAG trace collection [US1][US2] (blocks US1 & US2)

- [ ] T-007 [US1] `RagTrace` mutable collector (`src/ai-chat/src/main/java/com/interviewme/aichat/service/RagTrace.java`): stage fields (strategy, resolvedPath, fallbackUsed+reason, multiQueryVariants, hydeUsed+text, vectorResults[], lexicalResults[], preRerank[], postRerank[], graph, compression before/after, funnel counts, stageLatencies) + final-call fields; null-safe adders.
- [ ] T-008 [US1] `RagTraceDto` + nested records (`src/ai-chat/src/main/java/com/interviewme/aichat/dto/RagTraceDto.java`): `DocRef`, `FinalPrompt`, `TokenBreakdown`, `CostEstimate`, `warnings[]`; builder from `RagTrace` with per-field truncation + `truncated` flag.
- [ ] T-009 [US1] Instrument `HybridRetrievalService` (`src/ai-chat/src/main/java/com/interviewme/aichat/service/HybridRetrievalService.java`): trace-aware `retrieve(...)` overload recording separate raw vector-lane and lexical-lane (BM25) lists before RRF.
- [ ] T-010 [US1] Thread `RagTrace` through `RagService` (`src/ai-chat/src/main/java/com/interviewme/aichat/service/RagService.java`): trace-aware overloads of `retrieveContext`/`retrieveWithStrategy`; populate stages in `retrieveAdvanced`/`retrieveHybrid`/`retrieveHybridGraphRerank`/`retrieveWithFallback`/`retrieveWithQueryRouting`; record resolvedPath + fallback+reason + per-stage latencies. Existing String-only signatures preserved as delegates.

## Phase 3 — Audit persistence + cost + quality [US2]

- [ ] T-011 [US2] `ChatRequest.debug` boolean (`src/ai-chat/src/main/java/com/interviewme/aichat/dto/ChatRequest.java`) default false + compat ctors (3-arg & Spec-042 4-arg stay valid).
- [ ] T-012 [US2] `ChatResponse.ragTrace` nullable `RagTraceDto` (`src/ai-chat/src/main/java/com/interviewme/aichat/dto/ChatResponse.java`) trailing component; keep `ragDebug`; new compat ctors; `degraded(...)` passes null.
- [ ] T-013 [US2] `RagAuditService` (`src/backend/src/main/java/com/interviewme/service/RagAuditService.java`): `@Async recordAndEvaluate(...)` builds+saves `RagAuditRecord` (cost via `LlmPricingService`), then `RagasEvaluationService.evaluate(...)` → updates quality columns; all failures logged+swallowed. Own transaction inside async method.
- [ ] T-014 [US2] Wire `ChatService.processMessage` (`src/backend/src/main/java/com/interviewme/service/ChatService.java`): create `RagTrace`; retrieve with it; fill final-call section (prompt text+chars+tokens+breakdown via `TokenEstimator`, history, answer, provider/model/latency, in/out/total tokens); call `ragAuditService.recordAndEvaluate(...)` on default + strategy + degraded paths; attach `RagTraceDto` to response only when `request.debug()`.

## Phase 4 — Stats endpoint [US3]

- [ ] T-015 [US3] `RagAuditStats` DTO + `RagAuditService.getStats(tenantId, from, to)` per-strategy aggregates (count, avg latency, avg in/out/total tokens, avg total cost, avg faithfulness/relevance/groundedness).
- [ ] T-016 [US3] `RagAuditController` (`src/backend/src/main/java/com/interviewme/controller/RagAuditController.java`): `GET /api/chat/rag-audit/stats?from=&to=` authenticated, tenant-scoped, `@Transactional(readOnly=true)`.

## Phase 5 — Frontend test-mode console [US1]

- [ ] T-017 [US1] `types/chat.ts` (`src/frontend/src/types/chat.ts`): `RagTrace` nested type + `ragTrace?` on `ChatResponse`/`ChatMessageDisplay` + `debug?` on request; add `DEFAULT` selector option.
- [ ] T-018 [US1] `chatApi.sendMessage(..., ragStrategy?, debug?)` (`src/frontend/src/api/chatApi.ts`) — include `debug` only when true.
- [ ] T-019 [US1] `useChat(slug, profileName, visitorToken, ragStrategy?, debug?)` (`src/frontend/src/hooks/useChat.ts`) — forward `debug`; copy `response.ragTrace` onto assistant message.
- [ ] T-020 [US1] `ChatWidget` (`src/frontend/src/components/chat/ChatWidget.tsx`): pass `debug={testMode}`; add `DEFAULT (production)` option (null strategy).
- [ ] T-021 [US1] `ChatPanel` (`src/frontend/src/components/chat/ChatPanel.tsx`): when `testMode`, expanded dims (`width: min(96vw,820)`, `height: min(92vh,720)`; mobile full-screen unchanged); render trace console per assistant message with a trace.
- [ ] T-022 [US1] `ChatTraceConsole.tsx` (`src/frontend/src/components/chat/ChatTraceConsole.tsx`) — MUI Accordion sections (strategy/path+warnings, multi-query, HyDE, vector, lexical, pre-rerank w/ scores, post-rerank, graph, compression, history, final prompt + chars/tokens + breakdown bar, LLM meta, tokens, cost + list-price caveat); empty states; data-testids `rag-trace-console`, `rag-trace-section-<key>`, `rag-trace-final-prompt`, `rag-trace-cost`, `rag-trace-tokens`. Extract `TraceSection`/`TraceDocList`/`TokenBar` helpers (≤200 lines each).
- [ ] T-023 [US1] `ChatMessageBubble` (`src/frontend/src/components/chat/ChatMessageBubble.tsx`): keep `rag-debug-info` legend as console summary; render `ChatTraceConsole` below when `message.ragTrace` present.
- [ ] T-024 [P] [US1] i18n `trace.*` keys in `chat.json` en (`src/frontend/src/locales/en/chat.json`) + pt-BR (`src/frontend/src/locales/pt-BR/chat.json`, ASCII/no accents).

## Phase 6 — Tests & verification

- [ ] T-025 [P] ai-chat unit tests (`src/ai-chat/src/test/java/com/interviewme/aichat/...`): `RagTrace` population per strategy incl. fallback (mock sub-services); `LlmPricingService` priced/unpriced math; `TokenEstimator`; `RagTraceDto` truncation + warnings.
- [ ] T-026 [P] backend unit tests (`src/backend/src/test/java/com/interviewme/service/...`): `RagAuditService` builds correct row + swallows persist/RAGAS failures; `ChatService` returns `ragTrace` only when `debug` and writes audit on default+strategy+degraded paths; stats aggregation. Confirm `ChatServiceTest`/`PublicChatControllerTest` still compile (compat ctors).
- [ ] T-027 Verify build: clear `src/sboot/build/libs/*`; `cd src && ./gradlew :backend:classes :sboot:compileJava :ai-chat:classes :billing:classes -x test`; then `cd src/frontend && npx tsc --noEmit && npm run lint`.
- [ ] T-028 [P] E2E (`e2e/src/tests/rag-audit-console.spec.ts` + POM if needed): `?test_mode=true` → `rag-trace-console` + sections render populated for a rich profile (final prompt/cost/tokens present); without `?test_mode` no trace fetched + default panel size; audit row creation verified via `/api/chat/rag-audit/stats` count delta. Migration idempotency check (re-run MARK_RAN) if covered by an existing harness.

## Phase 7 — Ship

- [ ] T-029 Bump version `1.77.0` in `src/gradle.properties` + `src/frontend/package.json`; update `.specify/memory/project-overview.md` §11 ship log.
- [ ] T-030 Deploy DEV + health + smoke + this spec's E2E + manual `?test_mode=true` console check (owner Linux-box workflow); promote PROD only when green (GET actuator only).

---

## Dependencies & parallelism

- **Phase 1** (T-001..T-006) first. T-001/T-002/T-003 are `[P]` (independent files); T-004→T-005→T-006 are sequential (schema → entity → repo).
- **Phase 2** (T-007..T-010) needs Phase 1; T-007/T-008 `[P]`, then T-009 & T-010 (T-010 depends on T-007/T-009).
- **Phase 3** (T-011..T-014) needs Phases 1–2; T-011/T-012 `[P]`, then T-013 (needs T-003/T-005/T-006/T-008), then T-014 (needs T-010/T-011/T-012/T-013).
- **Phase 4** (T-015..T-016) needs T-006; can run parallel to Phase 5.
- **Phase 5** (T-017..T-024) needs T-012 for the `ragTrace` shape; T-017 first, then T-018/T-019, then T-020..T-023; T-024 `[P]`.
- **Phase 6** after its targets exist; **Phase 7** last.

## MVP scope

**US1 + US2** (test-mode console + always-on audit): Phases 1→2→3→5 + T-025/T-026/T-027/T-028. **US3** (stats, Phase 4) can ship in the same release (small) or immediately after. This is the intended Phase-1 release (`1.77.0`).
