# Tasks 038 — LLM Resilience Contracts

**Feature ID:** 038
**Status:** Not Started
**Created:** 2026-05-08
**Last Updated:** 2026-05-08
**Spec:** [`./spec.md`](./spec.md)
**Plan:** [`./plan.md`](./plan.md)
**Hard depends on:** Spec/Plan 037 — LLM Failure Test Harness (`FakeLlmClient`, `e2e-fake-llm` profile, `X-Test-Llm-Behavior` header). **Phase 4 of this spec is BLOCKED until 037 lands on DEV.**

---

## Phase Map

| Phase | Goal | Sync gate |
|---|---|---|
| **Phase 1 — Infra** | ADR-007 + `@LlmResilience` annotation + boot validator + `Retry-After` plumbing + WARN-on-leak. No behavior change. | T-001 (ADR-007 with audit table) BLOCKS Phase 2 until Fernando signs off. |
| **Phase 2 — Annotate** | Apply `@LlmResilience(...)` to every existing AI controller method (one task per endpoint or domain group). No behavior change. | Validator flips from WARN → FAIL-FAST at end of Phase 2. |
| **Phase 3 — Behavior refactor** | For endpoints whose current behavior doesn't match its annotated policy, change behavior (mostly bubble→graceful for chat surfaces + `generate-description`). | Each endpoint independently shippable through DEV smoke. |
| **Phase 4 — Contract tests** | Per-endpoint per-mode contract tests built on 037's harness. | **HARD GATE on 037** — all Phase 4 tasks parked until 037 ships its harness on DEV. |

---

## Conventions

- Task IDs `T-001..T-NNN`, monotonic.
- `[P]` flag = task can run in parallel with siblings inside the same phase (no shared file).
- Owner-area = Gradle module or top-level dir touched primarily.
- Each task is sized for a single `im-implementer` dispatch (≤30 min focused work).
- Phase boundaries are hard sync points. Do NOT start Phase N+1 tasks until the previous phase is on `main` and DEV-green.

---

## Phase 1 — Infra

### T-001 [Phase 1] Author ADR-007 with audit-table skeleton — BLOCKS PHASE 2
- Owner-area: `docs`
- Files: `docs/adr/ADR-007-llm-resilience-policy.md` (NEW)
- Depends on: none
- Can parallel with: none (all of Phase 2 blocks on this getting Fernando signoff)
- Acceptance: ADR file exists with: §Decision (annotation + validator + Retry-After), §Modes table (`GRACEFUL_FALLBACK` vs `BUBBLE_503` semantics), §Audit table headers (Endpoint | Controller | Service | Mode | Retry-after | Rationale) populated with the 11 rows from plan.md §3.4 as RECOMMENDATIONS pending Fernando review, §FAQ (false-positive workaround per plan §11 R2), §Rejected alternatives (registry-only, ArchUnit-only). Marked "DRAFT — pending Fernando signoff" at top.

### T-002 [Phase 1] Add `@LlmResilience` annotation + `Mode` enum
- Owner-area: `ai-chat`
- Files: `src/ai-chat/src/main/java/com/interviewme/aichat/resilience/LlmResilience.java` (NEW)
- Depends on: T-001 (ADR ratifies the contract)
- Can parallel with: T-003, T-004, T-006, T-007 [P]
- Acceptance: Annotation present with `Mode mode()`, `int retryAfterSeconds() default 30`, `String rationale() default ""`, `@Target(METHOD) @Retention(RUNTIME) @Documented`. `Mode` enum has `GRACEFUL_FALLBACK` and `BUBBLE_503`. Compiles in `ai-chat` with no new dependencies.

### T-003 [Phase 1] Add `LlmDegradedEvent` (Constitution Principle 14) [P]
- Owner-area: `ai-chat`
- Files: `src/ai-chat/src/main/java/com/interviewme/aichat/event/LlmDegradedEvent.java` (NEW)
- Depends on: T-001
- Can parallel with: T-002, T-004, T-006, T-007 [P]
- Acceptance: Java record with fields `endpoint` (String), `tenantId` (UUID nullable), `reason` (String), `mode` (LlmResilience.Mode), `occurredAt` (Instant). Published via Spring `ApplicationEventPublisher` (no listener wired in this task — listener is T-021).

### T-004 [Phase 1] Add `LlmResilienceContextInterceptor` (per-request `retryAfterSeconds`) [P]
- Owner-area: `sboot`
- Files: `src/sboot/src/main/java/com/interviewme/config/LlmResilienceContextInterceptor.java` (NEW), `src/sboot/src/main/java/com/interviewme/config/WebMvcConfig.java` (MODIFIED — register interceptor)
- Depends on: T-002
- Can parallel with: T-003, T-006, T-007 [P]
- Acceptance: `HandlerInterceptor` reads `@LlmResilience` off matched `HandlerMethod` in `preHandle`, stores `retryAfterSeconds` in `ThreadLocal<Integer>`, clears in `afterCompletion`. Registered for all `/api/**` paths. ThreadLocal exposed via static getter `LlmResilienceContextInterceptor.currentRetryAfterSeconds()` returning `Optional<Integer>`.

### T-005 [Phase 1] Add `LlmResilienceValidator` in WARN-only mode
- Owner-area: `sboot`
- Files: `src/sboot/src/main/java/com/interviewme/config/LlmResilienceValidator.java` (NEW)
- Depends on: T-002
- Can parallel with: T-003, T-004, T-006, T-007 [P]
- Acceptance: `ApplicationListener<ContextRefreshedEvent>` walks `@RestController` beans, identifies any `@RequestMapping`-annotated method whose declaring service tree transitively depends on `LlmRouterService` or `ByokAwareLlmRouter`, and **logs WARN** `LLM_RESILIENCE_MISSING controller=X method=Y dependsOn=Z` for each unmarked offender. Also flags any `@LlmResilience` method that ALSO has `@Transactional` (plan §7) as a WARN. Mode toggle `interviewme.llm.resilience.fail-fast` (default `false` for Phase 1; flipped in T-019). When `fail-fast=true`, throws `IllegalStateException` listing all offenders.

### T-006 [Phase 1] Modify `GlobalExceptionHandler.handleLlmUnavailableException` — emit `Retry-After` [P]
- Owner-area: `sboot`
- Files: `src/sboot/src/main/java/com/interviewme/config/GlobalExceptionHandler.java` (MODIFIED)
- Depends on: T-004
- Can parallel with: T-003, T-005, T-007 [P]
- Acceptance: 503 response now includes `Retry-After: <seconds>` header (integer-form per RFC 9110 §10.2.3) and `retryAfter: <seconds>` body field. Reads value from `LlmResilienceContextInterceptor.currentRetryAfterSeconds()`; falls back to `interviewme.llm.retry-after-seconds` property (default 30). Body shape per plan §3.3: `{timestamp, status:503, error:"Service Unavailable", code:"LLM_UNAVAILABLE", message, retryAfter}`. Preserves existing `code:"LLM_UNAVAILABLE"` for backwards compat.

### T-007 [Phase 1] Modify `GlobalExceptionHandler.handleGenericException` — WARN-on-leak [P]
- Owner-area: `sboot`
- Files: `src/sboot/src/main/java/com/interviewme/config/GlobalExceptionHandler.java` (MODIFIED)
- Depends on: T-006 (same file — sequence after T-006 lands)
- Can parallel with: none (same file as T-006)
- Acceptance: Catch-all 500 handler now walks `ex` + `ex.getCause()` chain looking for `LlmUnavailableException`. If found, logs WARN `llm_unavailable_leaked_to_500_handler endpoint={uri} — check @LlmResilience marker`. Still returns 500 (does not silently mask). Verified by unit test in T-008.

### T-008 [Phase 1] Unit tests — `GlobalExceptionHandlerTest` for `Retry-After` + WARN-on-leak
- Owner-area: `sboot`
- Files: `src/sboot/src/test/java/com/interviewme/config/GlobalExceptionHandlerTest.java` (NEW or MODIFIED)
- Depends on: T-006, T-007
- Can parallel with: T-009, T-010 [P]
- Acceptance: Tests assert (a) `LlmUnavailableException` → 503 with `Retry-After: 30` default header + `retryAfter:30` body; (b) `LlmResilienceContextInterceptor.currentRetryAfterSeconds()` override → `Retry-After: 10`; (c) `RuntimeException` wrapping `LlmUnavailableException` → 500 + WARN log line containing `llm_unavailable_leaked_to_500_handler` (use `LogCaptor`).

### T-009 [Phase 1] Unit tests — `LlmResilienceValidatorTest` (WARN + FAIL-FAST modes) [P]
- Owner-area: `sboot`
- Files: `src/sboot/src/test/java/com/interviewme/config/LlmResilienceValidatorTest.java` (NEW)
- Depends on: T-005
- Can parallel with: T-008, T-010 [P]
- Acceptance: Fixtures with (a) correctly annotated controller, (b) controller missing annotation, (c) controller with `@LlmResilience` AND `@Transactional`. WARN-mode test asserts log lines emitted but no exception. FAIL-FAST-mode test asserts `IllegalStateException` with message listing each offender.

### T-010 [Phase 1] WARN-on-leak verification test (Principle 6 — observability for fallbacks) [P]
- Owner-area: `sboot`
- Files: `src/sboot/src/test/java/com/interviewme/config/LlmResilienceLeakWarnTest.java` (NEW)
- Depends on: T-007
- Can parallel with: T-008, T-009 [P]
- Acceptance: `@SpringBootTest` integration test with a synthetic controller annotated `@LlmResilience(GRACEFUL_FALLBACK)` that DELIBERATELY rethrows `LlmUnavailableException` (simulates a service-layer regression that fails to wrap). Hits the endpoint, asserts response is 500 (catch-all fired), AND asserts WARN log line `llm_unavailable_leaked_to_500_handler` is captured. This is the explicit verification asked for in the parent task brief — confirms the WARN fires when a `GRACEFUL_FALLBACK` endpoint accidentally bubbles.

### T-011 [Phase 1] Add `interviewme.llm.retry-after-seconds: 30` + `interviewme.llm.resilience.fail-fast: false` to `application.yml`
- Owner-area: `sboot`
- Files: `src/sboot/src/main/resources/application.yml` (MODIFIED)
- Depends on: T-005, T-006
- Can parallel with: T-008, T-009, T-010 [P]
- Acceptance: Both keys present with documented defaults. No env-specific overrides yet.

### T-012 [Phase 1] Phase-1 regression check — bootRun + smoke
- Owner-area: `sboot` + `e2e`
- Files: none modified
- Depends on: T-008, T-009, T-010, T-011
- Can parallel with: none (gate task)
- Acceptance: `cd src && ./gradlew :sboot:bootJar -x test` succeeds. Local boot succeeds with no `LLM_RESILIENCE_MISSING` WARN cap-flip (WARNs ARE expected pre-Phase-2 — assert they appear but boot continues). `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts` passes against DEV (after deploy).

---

## Phase 2 — Annotate (one task per endpoint or domain group)

> **GATE**: All of Phase 2 is BLOCKED on Fernando signing off the ADR-007 audit table (T-001).
> Tasks in this phase are independent files (different controllers) → all marked `[P]` and can run in a single parallel batch.

### T-013 [Phase 2] Annotate `SalarySuggestionController.suggest` → `GRACEFUL_FALLBACK` [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../SalarySuggestionController.java` (MODIFIED)
- Depends on: T-001 (Fernando signoff), T-002 (annotation exists)
- Can parallel with: T-014..T-022 [P]
- Acceptance: Method has `@LlmResilience(mode = GRACEFUL_FALLBACK, rationale = "wizard must complete; manual entry valid UX")`. No behavior change.

### T-014 [Phase 2] Annotate `JobPostingController.generateDescription` → `GRACEFUL_FALLBACK` [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../JobPostingController.java` (MODIFIED — line ~105)
- Depends on: T-001, T-002
- Can parallel with: T-013, T-015..T-022 [P]
- Acceptance: Method has `@LlmResilience(mode = GRACEFUL_FALLBACK, rationale = "wizard must complete; admin can write manually")`. No behavior change yet (refactor in T-024).

### T-015 [Phase 2] Annotate `JobPostingController.linkedInPostDraft` → `BUBBLE_503` [P]
- Owner-area: `backend`
- Files: same file as T-014 (MODIFIED — line ~123)
- Depends on: T-001, T-002, T-014 (same file — sequence)
- Can parallel with: T-013, T-016..T-022 [P] (NOT T-014 — same file)
- Acceptance: Method has `@LlmResilience(mode = BUBBLE_503, retryAfterSeconds = 30, rationale = "optional draft, coins refund handles failure")`. No behavior change.

### T-016 [Phase 2] Annotate `PublicJobFitController.chat` → `GRACEFUL_FALLBACK` [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../PublicJobFitController.java` (MODIFIED — line ~105)
- Depends on: T-001, T-002
- Can parallel with: T-013..T-015, T-017..T-022 [P]
- Acceptance: Method has `@LlmResilience(mode = GRACEFUL_FALLBACK, retryAfterSeconds = 10, rationale = "anonymous visitor surface; never 5xx for brand protection")`. No behavior change yet.

### T-017 [Phase 2] Annotate `AuthenticatedJobFitController.fit` → `GRACEFUL_FALLBACK` [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../AuthenticatedJobFitController.java` (MODIFIED — line ~34)
- Depends on: T-001, T-002
- Can parallel with: T-013..T-016, T-018..T-022 [P]
- Acceptance: Method has `@LlmResilience(mode = GRACEFUL_FALLBACK, retryAfterSeconds = 10, rationale = "same chat path as public, auth side")`. No behavior change yet.

### T-018 [Phase 2] Annotate `PublicChatController.message` → `GRACEFUL_FALLBACK` [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../PublicChatController.java` (MODIFIED — line ~26)
- Depends on: T-001, T-002
- Can parallel with: T-013..T-017, T-019..T-022 [P]
- Acceptance: Method has `@LlmResilience(mode = GRACEFUL_FALLBACK, retryAfterSeconds = 10, rationale = "public profile chat, brand protection")`. No behavior change yet.

### T-019 [Phase 2] Annotate `ExportController` (resume + cover-letter + background-deck) → `BUBBLE_503` [P]
- Owner-area: `exports`
- Files: `src/exports/src/main/java/com/interviewme/.../ExportController.java` (MODIFIED — 3 methods)
- Depends on: T-001, T-002
- Can parallel with: T-013..T-018, T-020..T-022 [P]
- Acceptance: All three export methods (`exportResume`, `exportCoverLetter`, `exportBackgroundDeck`) have `@LlmResilience(mode = BUBBLE_503, retryAfterSeconds = 60, rationale = "async export job, coins refund on failure")`. Single-task because grouped by domain (export controller).

### T-020 [Phase 2] Annotate `LinkedInImportController` (upload + confirm) → `BUBBLE_503` [P]
- Owner-area: `linkedin`
- Files: `src/linkedin/src/main/java/com/interviewme/.../LinkedInImportController.java` (MODIFIED — 2 methods)
- Depends on: T-001, T-002
- Can parallel with: T-013..T-019, T-021..T-022 [P]
- Acceptance: Both `upload` and `confirm` methods have `@LlmResilience(mode = BUBBLE_503, retryAfterSeconds = 30, rationale = "one-shot analysis, user can re-upload")`.

### T-021 [Phase 2] Annotate `AuthenticatedApplicationController` chat path → `GRACEFUL_FALLBACK` [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../AuthenticatedApplicationController.java` (MODIFIED — verify exact controller during audit per plan §3.4 #11)
- Depends on: T-001, T-002
- Can parallel with: T-013..T-020, T-022 [P]
- Acceptance: Application chat method has `@LlmResilience(mode = GRACEFUL_FALLBACK, retryAfterSeconds = 10, rationale = "applicant chat — degraded message beats 5xx")`. If the audit (T-022) reveals the controller name differs, update this task before dispatch.

### T-022 [Phase 2] Audit grep — confirm no AI endpoint missed [P]
- Owner-area: `backend` + `ai-chat` + `linkedin` + `exports`
- Files: none modified (audit only)
- Depends on: T-001
- Can parallel with: T-013..T-021 [P]
- Acceptance: Run `git grep -nE 'LlmRouterService|ByokAwareLlmRouter|ChatLanguageModel' src/backend src/ai-chat src/linkedin src/exports`. Cross-reference findings with the 11 endpoints classified in T-013..T-021. Any extras get added to ADR-007 audit table + filed as a new annotation task in this phase. Output: comment in ADR-007 confirming "audit exhaustive — N=11 endpoints classified".

### T-023 [Phase 2] Flip validator from WARN-only to FAIL-FAST + Phase-2 regression check
- Owner-area: `sboot` + `e2e`
- Files: `src/sboot/src/main/resources/application.yml` (MODIFIED — set `interviewme.llm.resilience.fail-fast: true`)
- Depends on: T-013, T-014, T-015, T-016, T-017, T-018, T-019, T-020, T-021, T-022
- Can parallel with: none (gate task)
- Acceptance: Property flipped. `cd src && ./gradlew :sboot:bootJar -x test` then local boot succeeds with ZERO `LLM_RESILIENCE_MISSING` lines in startup log. Deploy DEV. `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts` passes.

---

## Phase 3 — Behavior refactor (only for endpoints whose current behavior doesn't match its mode)

> Per plan §6 contract table, the following endpoints need behavior changes. Endpoints already conforming (salary suggestion #1, exports #7-9, LinkedIn analysis #10, LinkedInPostDraft #3) only need T-029 verification — no source changes.

### T-024 [Phase 3] Refactor `JobPostingAiService.generateJobDescription` — bubble→graceful + new `JobDescriptionResponse.fallback()`
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../JobPostingAiService.java` (MODIFIED), `src/backend/src/main/java/com/interviewme/.../dto/JobDescriptionResponse.java` (NEW or MODIFIED — add `Source` enum + `source` field + `fallback(reason)` factory)
- Depends on: T-014 (annotation in place), T-021 (LlmDegradedEvent type exists), T-023 (validator FAIL-FAST verified)
- Can parallel with: T-025, T-026, T-027 [P]
- Acceptance: `try { ... } catch (LlmUnavailableException ex) { usageTrackingService.track(tenantId, userId, Source.FALLBACK, 0L, 0L, ...); eventPublisher.publishEvent(new LlmDegradedEvent("generate-description", tenantId, ex.getMessage(), GRACEFUL_FALLBACK, Instant.now())); return JobDescriptionResponse.fallback(ex.getMessage()); }`. Response now always 200 with `source` field. `Source` enum has `LLM`, `FALLBACK` at minimum. Existing 200-path response gets `source = LLM`. Verify no `@Transactional` is on the controller (plan §7).

### T-025 [Phase 3] Refactor `JobFitChatService` — bubble→graceful (covers endpoints 4 + 5) + degraded `ChatMessage` factory [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../JobFitChatService.java` (MODIFIED), `src/backend/src/main/java/com/interviewme/.../dto/ChatMessage.java` (MODIFIED — add `source` field if absent + `degraded(reason)` factory)
- Depends on: T-016, T-017, T-021, T-023
- Can parallel with: T-024, T-026, T-027 [P]
- Acceptance: Public + auth fit paths catch `LlmUnavailableException` and return `ChatMessage.degraded("I'm temporarily unable to evaluate fit — please try again in a moment.")` with `source = "DEGRADED_CHAT"`. Tracks usage event with `Source.FALLBACK` + zero tokens. Publishes `LlmDegradedEvent`. Response status 200 always.

### T-026 [Phase 3] Refactor `ChatService.sendMessage` (public profile chat — endpoint 6) — bubble→graceful [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../ChatService.java` (MODIFIED)
- Depends on: T-018, T-021, T-023, T-025 (reuses `ChatMessage.degraded` factory)
- Can parallel with: T-024, T-027 [P]
- Acceptance: Same pattern as T-025 — catch `LlmUnavailableException`, return `ChatMessage.degraded(...)`, track usage, publish event. Response 200 always.

### T-027 [Phase 3] Refactor `ApplicationChatService` (endpoint 11) — bubble→graceful [P]
- Owner-area: `backend`
- Files: `src/backend/src/main/java/com/interviewme/.../ApplicationChatService.java` (MODIFIED)
- Depends on: T-021, T-021 (LlmDegradedEvent), T-023, T-025 (`ChatMessage.degraded` factory)
- Can parallel with: T-024, T-026 [P]
- Acceptance: Same pattern. Response 200 always. Tracks usage as fallback. Publishes event.

### T-028 [Phase 3] Frontend — `JobCreateWizard.tsx` description step renders `source=FALLBACK`
- Owner-area: `frontend`
- Files: `src/frontend/src/pages/admin/JobCreateWizard.tsx` (MODIFIED), `src/frontend/src/locales/en/errors.json` (MODIFIED — add `errors.llm.degradedFallback`), `src/frontend/src/locales/pt-BR/errors.json` (MODIFIED — add same key, exhaustive pt-BR translation)
- Depends on: T-024 (backend ships `source=FALLBACK`)
- Can parallel with: T-029, T-030 [P]
- Acceptance: Description step mirrors salary step's yellow info banner + manual-entry textarea when `JobDescriptionResponse.source === 'FALLBACK'`. `data-testid="llm-degraded-banner"` on the banner. i18n keys `errors.llm.degradedFallback` exist en + pt-BR with no English fallback in pt.

### T-029 [Phase 3] Frontend — `useRetryAfter()` hook + wire to `LinkedInPostDraftButton`, `ExportButton`, `LinkedInImportFlow` [P]
- Owner-area: `frontend`
- Files: `src/frontend/src/hooks/useRetryAfter.ts` (NEW), `src/frontend/src/components/.../LinkedInPostDraftButton.tsx` (MODIFIED), `src/frontend/src/components/.../ExportButton.tsx` (MODIFIED), `src/frontend/src/components/.../LinkedInImportFlow.tsx` (MODIFIED), `src/frontend/src/locales/en/errors.json` + `pt-BR/errors.json` (MODIFIED — add `errors.llm.retryIn`)
- Depends on: T-006 (backend emits `Retry-After`)
- Can parallel with: T-028, T-030 [P]
- Acceptance: Hook reads `Retry-After` header from a 503 axios response, returns `{ secondsRemaining, canRetry }`. Three retry buttons disabled until countdown elapses, with `data-testid="llm-retry-button"` and label `errors.llm.retryIn` interpolating `{{seconds}}`. en + pt-BR translations exhaustive.

### T-030 [Phase 3] Frontend — chat widgets render `source=DEGRADED_CHAT` as inline assistant turn [P]
- Owner-area: `frontend`
- Files: `src/frontend/src/components/.../JobFitChatWidget.tsx` (MODIFIED), `src/frontend/src/components/.../AuthenticatedJobFitBanner.tsx` (MODIFIED), `src/frontend/src/components/.../PublicChatWindow.tsx` (MODIFIED), `src/frontend/src/components/.../ApplicationChatPanel.tsx` (MODIFIED), `src/frontend/src/locales/en/errors.json` + `pt-BR/errors.json` (MODIFIED — add `errors.llm.degradedChat`)
- Depends on: T-025, T-026, T-027
- Can parallel with: T-028, T-029 [P]
- Acceptance: Each widget renders messages whose `source === 'DEGRADED_CHAT'` as a normal assistant bubble with a small `(AI temporarily degraded)` caption (i18n key `errors.llm.degradedChat`). No red error banner. `data-testid="llm-degraded-chat-message"` on the bubble. en + pt-BR translations exhaustive.

### T-031 [Phase 3] Verify `BUBBLE_503` endpoints actually emit 503 (not 500) for endpoints 3, 7, 8, 9, 10
- Owner-area: `sboot` + `backend` + `linkedin` + `exports`
- Files: none modified unless audit reveals a wrap (then those services get a small fix)
- Depends on: T-006, T-015, T-019, T-020
- Can parallel with: T-024..T-030 [P]
- Acceptance: Manual smoke against DEV: kill `claude-proxy` OR rely on existing 503 behavior. Hit `linkedin-post-draft`, `exports/resume`, `exports/cover-letter`, `exports/background-deck`, `linkedin/upload`. All return 503 with `Retry-After` header. If any returns 500, file a fix in this task scope (likely an over-broad `try/catch` swallowing the typed exception — replace with explicit re-throw of `LlmUnavailableException`).

### T-032 [Phase 3] Phase-3 regression check — bootRun + smoke + manual eyeball of refactored endpoints
- Owner-area: `e2e`
- Files: none modified
- Depends on: T-024, T-025, T-026, T-027, T-028, T-029, T-030, T-031
- Can parallel with: none (gate task)
- Acceptance: `cd src && ./gradlew :sboot:bootJar -x test` succeeds. Deploy DEV. `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts` passes. Manual smoke (per plan §16 — pre-037 acceptable): kill `claude-proxy` on DEV briefly, hit each refactored endpoint, eyeball that 200+source for graceful and 503+Retry-After for bubble.

---

## Phase 4 — Contract tests (HARD GATE on Spec 037)

> **GATE — BLOCKED by 037**: every task in this phase requires Spec 037's `FakeLlmClient` + `e2e-fake-llm` profile + `X-Test-Llm-Behavior` header live on DEV.
> Reference dependency: 037 plan §2 (`FakeLlmTestHelper.withBehavior(...)`) + §7 (`e2e/src/utils/llmHarness.ts`).
> If 037 has not yet shipped: park all of Phase 4. Phases 1–3 are independently shippable per plan §16.

### T-033 [Phase 4] [BLOCKED-ON-037] Add `e2e/src/pages/LlmResilienceContractsPage.ts` (POM) [P]
- Owner-area: `e2e`
- Files: `e2e/src/pages/LlmResilienceContractsPage.ts` (NEW), `e2e/src/pages/index.ts` (MODIFIED — re-export)
- Depends on: 037 harness landed on DEV
- Can parallel with: T-034..T-054 once 037 lands [P]
- Acceptance: POM exposes locators for `data-testid="llm-degraded-banner"`, `llm-retry-button`, `llm-degraded-chat-message`. Assertion methods `expectFallbackBanner()`, `expectRetryButton(seconds)`, `expectDegradedChatMessage()`. ≤150 lines.

### T-034 [Phase 4] [BLOCKED-ON-037] Endpoint 1 — `suggest-salary` × `GRACEFUL_FALLBACK` test [P]
- Owner-area: `e2e`
- Files: `e2e/src/tests/llm-resilience-contracts.spec.ts` (NEW or APPENDED)
- Depends on: T-033, 037 harness
- Can parallel with: T-035..T-054 [P]
- Acceptance: With `withLlmBehavior('unavailable')` from 037, hit `POST /api/v1/jobs/suggest-salary` → assert HTTP 200, JSON `source === 'FALLBACK'`, no 5xx leak.

### T-035 [Phase 4] [BLOCKED-ON-037] Endpoint 1 — `suggest-salary` × `BUBBLE_503` no-leak test [P]
- Owner-area: `e2e`
- Files: same test file as T-034 (APPENDED)
- Depends on: T-033, 037 harness, T-034 (same file — sequence)
- Can parallel with: T-036..T-054 [P]
- Acceptance: Negative test — even though endpoint is `GRACEFUL_FALLBACK`, assert that under `withLlmBehavior('unavailable')` the response is NEVER 500 and NEVER 503 (i.e. graceful is honored). Belt-and-suspenders for AC-7.

### T-036 [Phase 4] [BLOCKED-ON-037] Endpoint 2 — `generate-description` × `GRACEFUL_FALLBACK` test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-024, 037 harness
- Can parallel with: T-037..T-054 [P]
- Acceptance: With `withLlmBehavior('unavailable')`, hit `POST /api/v1/jobs/ai/generate-description` → 200, `source === 'FALLBACK'`, frontend `JobCreateWizard` shows `data-testid="llm-degraded-banner"`.

### T-037 [Phase 4] [BLOCKED-ON-037] Endpoint 2 — `generate-description` no-500 leak test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-036, 037 harness
- Can parallel with: T-038..T-054 [P]
- Acceptance: Same endpoint, `withLlmBehavior('garbage')` and `withLlmBehavior('timeout')`. Assert response is NEVER 500 (graceful contract).

### T-038 [Phase 4] [BLOCKED-ON-037] Endpoint 3 — `linkedin-post-draft` × `BUBBLE_503` test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-015, 037 harness
- Can parallel with: T-039..T-054 [P]
- Acceptance: With `withLlmBehavior('unavailable')`, hit `POST /api/v1/jobs/{id}/ai/linkedin-post-draft` → 503, `Retry-After: 30` header present and is positive integer, body has `code:"LLM_UNAVAILABLE"`.

### T-039 [Phase 4] [BLOCKED-ON-037] Endpoint 3 — `linkedin-post-draft` no-500 leak test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-038, 037 harness
- Can parallel with: T-040..T-054 [P]
- Acceptance: Force `withLlmBehavior('garbage')` and `withLlmBehavior('timeout')`. Assert response is 503 (not 500) with `Retry-After`.

### T-040 [Phase 4] [BLOCKED-ON-037] Endpoint 4 — `public/jobs/{slug}/chat` × `GRACEFUL_FALLBACK` test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-025, 037 harness
- Can parallel with: T-041..T-054 [P]
- Acceptance: With `withLlmBehavior('unavailable')`, hit `POST /api/public/jobs/{slug}/chat` → 200, JSON `source === 'DEGRADED_CHAT'`, content matches degraded copy.

### T-041 [Phase 4] [BLOCKED-ON-037] Endpoint 4 — visitor chat no-500 leak test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-040, 037 harness
- Can parallel with: T-042..T-054 [P]
- Acceptance: Force `withLlmBehavior('garbage')` and `withLlmBehavior('timeout')`. Assert visitor never sees a 5xx (graceful contract for brand protection).

### T-042 [Phase 4] [BLOCKED-ON-037] Endpoint 5 — `fit-from-profile` × `GRACEFUL_FALLBACK` test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-025, 037 harness
- Can parallel with: T-043..T-054 [P]
- Acceptance: With `withLlmBehavior('unavailable')`, hit `POST /api/v1/jobs/{slug}/fit-from-profile` → 200, `source === 'DEGRADED_CHAT'`.

### T-043 [Phase 4] [BLOCKED-ON-037] Endpoint 5 — `fit-from-profile` no-500 leak test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-042, 037 harness
- Can parallel with: T-044..T-054 [P]
- Acceptance: `withLlmBehavior('garbage'|'timeout')` → never 5xx.

### T-044 [Phase 4] [BLOCKED-ON-037] Endpoint 6 — `public/p/{slug}/messages` × `GRACEFUL_FALLBACK` test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-026, 037 harness
- Can parallel with: T-045..T-054 [P]
- Acceptance: With `withLlmBehavior('unavailable')`, hit `POST /api/public/p/{slug}/messages` → 200, `source === 'DEGRADED_CHAT'`.

### T-045 [Phase 4] [BLOCKED-ON-037] Endpoint 6 — recruiter public chat no-500 leak test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-044, 037 harness
- Can parallel with: T-046..T-054 [P]
- Acceptance: `withLlmBehavior('garbage'|'timeout')` → never 5xx.

### T-046 [Phase 4] [BLOCKED-ON-037] Endpoint 7 — `exports/resume` × `BUBBLE_503` test (Retry-After=60) [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-019, 037 harness
- Can parallel with: T-047..T-054 [P]
- Acceptance: `withLlmBehavior('unavailable')` → 503, `Retry-After: 60` (positive int), body `code:"LLM_UNAVAILABLE"`.

### T-047 [Phase 4] [BLOCKED-ON-037] Endpoint 7 — `exports/resume` no-500 leak test [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-046, 037 harness
- Can parallel with: T-048..T-054 [P]
- Acceptance: `withLlmBehavior('garbage'|'timeout')` → 503 with `Retry-After`, never 500.

### T-048 [Phase 4] [BLOCKED-ON-037] Endpoints 8 + 9 — `exports/cover-letter` + `exports/background-deck` × `BUBBLE_503` + no-500 [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-019, 037 harness
- Can parallel with: T-049..T-054 [P]
- Acceptance: 4 sub-tests (2 endpoints × {unavailable assert 503+Retry-After=60, garbage/timeout assert never 500}).

### T-049 [Phase 4] [BLOCKED-ON-037] Endpoint 10 — `linkedin/upload` + `/confirm` × `BUBBLE_503` + no-500 [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-020, 037 harness
- Can parallel with: T-050..T-054 [P]
- Acceptance: 4 sub-tests (2 paths × {unavailable assert 503+Retry-After=30, garbage/timeout assert never 500}).

### T-050 [Phase 4] [BLOCKED-ON-037] Endpoint 11 — `applications/{id}/chat` × `GRACEFUL_FALLBACK` + no-500 leak [P]
- Owner-area: `e2e`
- Files: same test file (APPENDED)
- Depends on: T-027, 037 harness
- Can parallel with: T-051..T-054 [P]
- Acceptance: With `withLlmBehavior('unavailable')` → 200, `source === 'DEGRADED_CHAT'`. With `withLlmBehavior('garbage'|'timeout')` → never 5xx.

### T-051 [Phase 4] [BLOCKED-ON-037] JVM `LlmResilienceContractIntegrationTest` (mirrors E2E in-process)
- Owner-area: `sboot`
- Files: `src/sboot/src/test/java/com/interviewme/.../LlmResilienceContractIntegrationTest.java` (NEW)
- Depends on: 037 harness (FakeLlmClient + e2e-fake-llm profile classpath-available)
- Can parallel with: T-033..T-050, T-052..T-054 [P]
- Acceptance: `@SpringBootTest @ActiveProfiles({"test","e2e-fake-llm"})`. For each of 11 endpoints, send `X-Test-Llm-Behavior: unavailable` via MockMvc, assert mode-specific response (200+source for graceful, 503+Retry-After for bubble). Uses `FakeLlmTestHelper.withBehavior(...)` from 037.

### T-052 [Phase 4] [BLOCKED-ON-037] `LlmResilienceObservabilityTest` — fallback emits usage event + LlmDegradedEvent
- Owner-area: `sboot`
- Files: `src/sboot/src/test/java/com/interviewme/.../LlmResilienceObservabilityTest.java` (NEW)
- Depends on: T-024..T-027 (fallback paths emit events), 037 harness
- Can parallel with: T-051, T-053, T-054 [P]
- Acceptance: For one representative graceful endpoint per service (`generate-description`, `JobFitChat`, `ChatService`, `ApplicationChatService` = 4 endpoints), assert `llm_usage_event` row written with `source=FALLBACK` AND `LlmDegradedEvent` published (use `@RecordApplicationEvents`). This is the explicit Constitution Principle 6 verification — fallbacks MUST stay observable.

### T-053 [Phase 4] [BLOCKED-ON-037] `TenantGateAcrossFallbackTest` — 403 still beats 200-fallback
- Owner-area: `sboot`
- Files: `src/sboot/src/test/java/com/interviewme/.../TenantGateAcrossFallbackTest.java` (NEW)
- Depends on: T-024..T-027, 037 harness
- Can parallel with: T-051, T-052, T-054 [P]
- Acceptance: Wrong-tenant request to a `GRACEFUL_FALLBACK` endpoint with `withLlmBehavior('unavailable')` → response is 403 (security gate fires BEFORE LLM call), NOT 200-with-fallback. Confirms tenant gate isn't degraded by the fallback path.

### T-054 [Phase 4] [BLOCKED-ON-037] ArchUnit-style belt-and-suspenders test
- Owner-area: `sboot`
- Files: `src/sboot/src/test/java/com/interviewme/.../LlmResilienceArchUnitTest.java` (NEW)
- Depends on: T-005 (validator infra), 037 harness optional
- Can parallel with: T-051, T-052, T-053 [P]
- Acceptance: ArchUnit rule — every `@RestController` method that transitively depends on `LlmRouterService` must carry `@LlmResilience`. Runs as a unit test (no Spring context). Belt-and-suspenders against the boot-time validator (per plan §3.1 — fail-eventually-in-CI as the second gate).

### T-055 [Phase 4] Phase-4 regression check — full Gradle build + e2e suite + SQL fallback-row count
- Owner-area: `sboot` + `e2e` + DB
- Files: none modified
- Depends on: T-033..T-054
- Can parallel with: none (gate task — final regression)
- Acceptance: (1) `cd src && ./gradlew clean build` succeeds (all unit + integration tests including new contract tests pass). (2) `cd e2e && TEST_ENV=dev npx playwright test` (full suite + new `llm-resilience-contracts.spec.ts`) passes. (3) SQL count check on DEV: `SELECT count(*), source FROM llm_usage_event WHERE created_at > now() - interval '10 minutes' GROUP BY source` — must show non-zero rows for `source = 'FALLBACK'` after the test run (proves Phase 3 + observability stayed wired). Document the count in the deploy commit message.

---

## Cross-spec dependency map

| 037 deliverable | 038 task that consumes it |
|---|---|
| `FakeLlmClient` registered under all provider names | T-033..T-054 |
| `e2e-fake-llm` profile + `application-e2e-fake-llm.yml` | T-051, T-052, T-053 |
| `X-Test-Llm-Behavior` header read by filter | T-034..T-050 |
| `e2e/src/utils/llmHarness.ts` `withLlmBehavior(...)` helper | T-034..T-050 |
| `FakeLlmTestHelper.withBehavior(...)` JVM helper | T-051, T-052, T-053 |

If any of the above 037 deliverables slip, the corresponding 038 tasks remain `[BLOCKED-ON-037]` and Phases 1–3 ship without them. Phase 4 ships as a follow-up release once 037 lands on DEV.

---

## Versioning + Deploy

**MINOR — 1.62.0** per plan §11. Bump in `src/gradle.properties` AND `src/frontend/package.json` together at the end of Phase 1 (or Phase 2 if Phases 1+2 ship in the same release wave). DEV-first per Constitution Principle 16; ask Fernando before PROD promote (per CLAUDE.md autonomy rules).

If 037 ships independently before 038's Phase 4, both must be DEV-green before either touches PROD per CLAUDE.md "WIP backlog drain" rule.

---

## 5-line digest

- **Total tasks: 55** — Phase 1: 12 (T-001..T-012), Phase 2: 11 (T-013..T-023), Phase 3: 9 (T-024..T-032), Phase 4: 23 (T-033..T-055).
- **Parallelism map**: Phase 1 inner-batch [T-003, T-004, T-005, T-006, T-007 sequenced via shared file, T-008, T-009, T-010, T-011] → up to 8-wide. Phase 2 batch [T-013..T-022] (T-014↔T-015 same file → sequence) → up to 9-wide. Phase 3 batch [T-024..T-031] → up to 8-wide. Phase 4 batch [T-033..T-054] → up to 22-wide once 037 lands.
- **Hard sync gates**: T-001 (ADR signoff) BLOCKS Phase 2; T-023 (FAIL-FAST flip) BLOCKS Phase 3; T-032 (Phase-3 smoke) BLOCKS Phase 4; T-055 (final regression) BLOCKS PROD.
- **Cross-spec gate**: **Phase 4 (T-033..T-055) BLOCKED by Spec 037 shipping `FakeLlmClient` + `e2e-fake-llm` profile + `X-Test-Llm-Behavior` header to DEV.** Phases 1–3 ship independently per plan §16.
- **Estimated total**: ~22h focused work across 55 tasks (Phase 1 ~5h, Phase 2 ~3h, Phase 3 ~7h, Phase 4 ~7h post-037).

**Next handoff:** dispatch `im-implementer` per task or in parallel batches per the parallelism map above. Phase 4 dispatch is **deferred** until Spec 037 ships its harness on DEV.
