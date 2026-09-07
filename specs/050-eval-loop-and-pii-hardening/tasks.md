# Spec 050 — Tasks

All tasks complete on DEV. Item 4 (CI gate) was descoped by the user.

## Phase 1 — PII remediation (item 1)

- [x] T-001 `ForgetMeRepository`: `deleteRagAuditBySessionTokens`, `deleteRagAuditByVisitorIds`
- [x] T-002 `ForgetMeService`: wire both paths; `VisitorPurge` record; delete before `chat_session`
- [x] T-003 `ForgetMeResult`: `deletedRagAudits` + 6-arg compat constructor + metadata
- [x] T-004 `RagAuditRepository.purgeOlderThan(cutoff, batchSize)`
- [x] T-005 `AiProperties.AuditConfig`: `retentionDays`, `purgeBatchSize`
- [x] T-006 `RagAuditPurgeScheduler` (04:20 UTC, `TransactionTemplate`, 200-batch cap)
- [x] T-007 Migration `20260819032919`: `created_at`, `session_id`, `visitor_id` indexes
- [x] T-008 `frontend/src/api/legalApi.ts`: `deletedRagAudits`
- [x] T-009 Tests: `ForgetMeServiceTest` (+5), `RagAuditPurgeSchedulerTest` (8)
- [x] T-009a `LegalController.ForgetMeResponse.deletedRagAudits` — the count was computed
      but never reached the API; caught by wiring the E2E assertion
- [x] T-009b `RagAuditRepository.purgeOrphaned` + orphan sweep in the scheduler — the
      async audit write can land after forget-me deleted the session, leaving a row no
      subject-scoped delete can reach. Found by running the E2E, not by reading code.
- [x] T-009c Fix `e2e/src/tests/legal.spec.ts` forget-me cycle: accept Spec 040 chat
      consent and pass `visitorTokens`. Broken since v1.70.0.

## Phase 2 — Eval cost attribution (item 2)

- [x] T-010 `RagasEvaluationService.REQUEST_KIND = "RAGAS_EVAL"`; switch to `completeWithRequestAudited`
- [x] T-011 `TelemetryFilter.includeEvalTraffic` + `excludeEvalTraffic()` + compat constructor
- [x] T-012 `LlmTelemetryRepository.predicates()`: emit the exclusion
- [x] T-013 `TelemetryFilterTest`, including the constant-drift guard

## Phase 3 — Prompt versioning (item 3)

- [x] T-014 `PromptHash` utility
- [x] T-015 `LlmUsageContext.Scope.promptHash` + `stampPromptHash()`
- [x] T-016 `LlmUsageEvent.promptHash`; stamped in `applyConversationScope`
- [x] T-017 `RagTrace.promptHash` → `RagTraceDto.FinalPrompt.templateHash`
- [x] T-018 `RagAuditRecord.promptHash`; persisted in `RagAuditService`
- [x] T-019 `ChatService`: hash `rag-instructions.json` at startup; stamp context + trace
- [x] T-020 `AiPromptResolverService.resolveWithHash()` + `ResolvedPrompt`
- [x] T-021 `aggregateByPromptHash` + `RagAuditStats.PromptStat` + service wiring
- [x] T-022 Migration `20260819033019`: columns on both tables + grouping index
- [x] T-023 `PromptHashTest`

## Phase 4 — Real RAGAS metrics (item 6)

- [x] T-024 `AiProperties.EvalConfig`
- [x] T-025 `RagasScores` record (nullable throughout)
- [x] T-026 `JudgeClient`: judge override, RAGAS_EVAL tag, balanced-brace JSON extraction
- [x] T-027 `RagasEvaluator`: faithfulness via claim decomposition + entailment
- [x] T-028 `RagasEvaluator`: answer relevancy via reverse questions + embedding cosine
- [x] T-029 `RagasEvaluator`: rank-weighted context precision
- [x] T-030 `RagasEvaluator`: context recall over ground-truth claims
- [x] T-031 `RagasEvaluationService` → sampling facade
- [x] T-032 `RagAuditRecord` metric columns; `updateQuality` writes only what was measured
- [x] T-033 Migration `20260819033119`
- [x] T-034 `RagasEvaluatorTest` (17), `JudgeClientTest` (10)

## Phase 5 — Golden dataset + runner (item 5)

- [x] T-035 `eval/golden-dataset.json`: 7 GUARDRAIL cases + 5 GROUNDED templates
- [x] T-036 `GoldenCase` + `isUnauthoredTemplate()`
- [x] T-037 `GoldenDataset` loader (bundled + external path)
- [x] T-038 `RagEvalReport` (per-case, aggregate with n, baseline)
- [x] T-039 `RagEvalRunner`: drives `ChatService`, assertions, aggregation, thresholds
- [x] T-040 `RagEvalController` (`POST /api/admin/rag-eval/run`, ADMIN)
- [x] T-041 `RagEvalRunnerTest` (13)

## Verification

- [x] `./gradlew :sboot:bootJar -x test` — clean
- [x] `cd frontend && npx tsc --noEmit` — clean
- [x] `:ai-chat:test` — 91/91 pass
- [x] `:backend:test` + `:ai-chat:test` — **BUILD SUCCESSFUL, 0 failures**.
      Baseline on clean `main` was 774 tests / 129 failing. Root cause: `AsyncConfig`
      (which defines `taskExecutor`) lives in `sboot`, outside the backend test
      classpath, while `PublicChatController` injects that bean by qualifier — so every
      context-loading test in the module died. Fixed by mirroring both executors in
      `AbstractIntegrationTest.TestApplication`, following the pattern that file already
      used for the sboot OAuth2 beans.
- [x] E2E `smoke.spec.ts` + `legal.spec.ts` against DEV — 15 passed, 2 skipped, 0 failed
- [x] Native SQL validated with `EXPLAIN` against the DEV database (the unit tests mock
      the repository, so the SQL itself was otherwise unexercised); all three deletes use
      the new indexes
- [x] Live data check on DEV: `PROFILE_CHAT` rows carry `prompt_hash` (2/2), `RAGAS_EVAL`
      rows are separate (4 judge calls / 2 messages, confirming the multi-call evaluator)
- [x] Orphan sweep observed firing on the real 04:20 UTC tick, removing 1 real orphan

## Post-scope additions

The user asked to "resolve tudo" after the initial five items landed:

- [x] T-042 Root-cause and fix the 129 pre-existing test failures (missing `taskExecutor`)
- [x] T-043 CI now runs `:backend:test :ai-chat:test` as a separate job in `app-ci.yml`.
      This was descoped as item 4 while the suite was red; it is green now, so the gate
      is real. Kept separate from the `build` job so a flaky integration test can never
      be mistaken for a broken build — delete the `test` job to revert.
- [x] T-044 Record the self-judging decision (no second provider available; scores are a
      relative signal only)

## Follow-ups (not in this spec)

- Author real GROUNDED ground truth for a seeded profile so precision/recall report
  numbers. Instructions sent to Fernando separately.
- Revisit `ai.eval.judge-provider` when a second provider is affordable, and compare the
  faithfulness distribution against the self-judged baseline.
