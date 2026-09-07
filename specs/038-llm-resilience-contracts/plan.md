# Plan 038 — LLM Resilience Contracts

**Feature ID:** 038
**Status:** Draft
**Created:** 2026-05-08
**Last Updated:** 2026-05-08
**Version:** 1.0.0
**Hard depends on:** Spec/Plan 037 — LLM Failure Test Harness

---

## 1. Reference

- **Spec:** [`specs/038-llm-resilience-contracts/spec.md`](./spec.md)
- **Hard pre-req:** [`specs/037-llm-failure-test-harness/spec.md`](../037-llm-failure-test-harness/spec.md) — provides `FakeLlmClient` + `X-Test-Llm-Behavior` header without which AC-5 / AC-6 cannot be enforced.
- **ADR (proposed in this plan):** `docs/adr/ADR-007-llm-resilience-policy.md` — author **as Phase 1, Task 1** of tasks.md (see §10). The ADR exists before the marker is enforced so reviewers see the policy and the enforcement together.
- **Constitution principles touched:**
  - **Principle 1 — Simplicity First** (no retry libs, no circuit breakers — just a marker + a contract)
  - **Principle 5 — AI Integration and LLM Management** (resilience is the missing third leg next to cost-tracking + limits)
  - **Principle 6 — Observability and Debugging** (degraded responses must still emit `LlmUsageEvent`)
  - **Principle 14 — Event-Driven Architecture** (publish `LlmDegradedEvent` on every fallback)
  - **Principle 16 — DEV-First Deploy Gating** (every reclassification ships through DEV smoke first)

---

## 2. Executive Summary

Spec 038 promotes the choice "graceful fallback vs hard 503" from an unwritten convention to a **code-level marker** that ships beside every controller method that transitively reaches `LlmRouterService` / `ByokAwareLlmRouter`. The plan picks **Option A (annotation) plus a startup validator** (rejecting Option B's central registry as a single-file merge bottleneck and Option C's "annotation + ArchUnit-only" because we want fail-fast at boot, not "fail-eventually-in-CI"). The annotation lives in the existing `ai-chat` module so any controller in `backend/`, `linkedin/`, `exports/`, etc. can import it without a new dependency cycle. The `GlobalExceptionHandler` gains a `Retry-After` header on 503; the catch-all 500 handler logs a WARN whenever it observes `LlmUnavailableException` in the cause chain (signals a `BUBBLE_503` endpoint that failed to bubble or a `GRACEFUL_FALLBACK` endpoint that leaked).

The rollout has 4 strict phases: (1) infra (annotation + validator + `Retry-After`), (2) audit + annotate every existing endpoint, (3) refactor the endpoints whose behavior must change (notably `JobPostingAiService.generateJobDescription` switching from bubble to graceful), (4) contract tests per endpoint per mode — Phase 4 **gated** on Spec 037 landing the harness on DEV.

**Key Deliverables:**
- `@LlmResilience(GRACEFUL_FALLBACK | BUBBLE_503)` annotation in `ai-chat`
- Startup validator (`ApplicationListener<ContextRefreshedEvent>` in `sboot`) that fails boot when an AI-touching controller method is unmarked
- `GlobalExceptionHandler.handleLlmUnavailableException` rewritten to emit `Retry-After: <seconds>` header + structured body
- Audit table in ADR-007 covering all 10 endpoints in spec §Surface area, signed off by Fernando
- Per-endpoint refactors (Phase 3) so `BUBBLE_503` endpoints actually emit 503 (not 500) and `GRACEFUL_FALLBACK` endpoints catch `LlmUnavailableException` themselves
- Contract tests (Phase 4, post-037) — 1 fallback + 1 bubble assertion per endpoint

**Timeline:** 3 days behind 037 (Phases 1–3 can start immediately; Phase 4 unblocks once 037 ships)
**Complexity:** Medium

---

## 3. Technical Design

### 3.1 Marker mechanism — Option A (annotation) + startup validator

**Decision: annotation `@LlmResilience(Mode mode, int retryAfterSeconds default 30)` on the controller method. Enforcement via a `ContextRefreshedEvent` listener that walks the bean factory and fails boot if any `@RequestMapping`-annotated method whose call graph reaches `LlmRouterService` or `ByokAwareLlmRouter` is missing the annotation.**

**Why annotation, not registry:**
- Annotation lives **next to the code that returns the response**; registry forces every PR adding an AI endpoint to also touch a central enum, which becomes the merge-conflict file in a multi-agent worktree workflow (see CLAUDE.md "Parallel Agent Strategy").
- Annotation is greppable: `git grep '@LlmResilience'` is the audit. Registry requires reading a separate file.
- Annotation parameters carry the `retryAfterSeconds` override per endpoint (chat = 10s, exports = 60s — see §3.4) without polluting `application.yml`.

**Why fail-at-boot, not ArchUnit-only:**
- ArchUnit lives in `src/test`; failures only surface when tests run. The harness in 037 (per Amendment 2026-05-08) fails boot when `prod` profile coexists with `app.test.llm-fake.enabled=true`. Symmetric ergonomics: an unmarked AI controller is also a misconfiguration and should fail boot the same way.
- An ArchUnit test that "passes locally + skipped on PR" is a false-green path. Boot-time validation is unbypassable.

**Tradeoffs:**
- Annotation runtime-cost: zero. Reflection scan is one-shot at `ContextRefreshedEvent`.
- False positive risk: a controller that **transitively imports** `LlmRouterService` via constructor injection but never actually calls it on its hot path could trip the validator unnecessarily. Mitigation: the validator inspects the bean **dependency graph**, not call graphs (call-graph analysis is fragile under Spring proxies). Annotation requirement is "any controller method whose service tree contains an `LlmRouterService` bean as a transitive dependency". If a service injects the router but a specific controller method doesn't logically use it, the developer adds `@LlmResilience(BUBBLE_503)` (the safer default) with a `// not LLM-dependent in practice — annotated for the validator` comment. This false positive is logged in §11 risks.
- ArchUnit test still added in Phase 4 as a **second** gate, but it's belt-and-suspenders, not the primary defense.

**Annotation skeleton (lives in `ai-chat` module):**

```java
package com.interviewme.aichat.resilience;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface LlmResilience {
    Mode mode();
    int retryAfterSeconds() default 30;
    String rationale() default ""; // free-text, copied verbatim from ADR-007 row

    enum Mode { GRACEFUL_FALLBACK, BUBBLE_503 }
}
```

The `rationale` field doubles as inline documentation: a reviewer of a new AI endpoint sees `@LlmResilience(mode = GRACEFUL_FALLBACK, rationale = "wizard must complete; manual entry valid UX")` without leaving the file.

### 3.2 Fallback response contract (`GRACEFUL_FALLBACK`)

Every `GRACEFUL_FALLBACK` response — regardless of domain payload — MUST carry a top-level `source` field. The enum values are domain-specific BUT the **field name** and **shape** are global:

```jsonc
{
  "source": "FALLBACK" | "DEGRADED_CHAT" | "MANUAL_ENTRY_HINT" | <domain-specific>,
  "reason": "AI temporarily unavailable",
  // ... domain payload (possibly null fields, e.g. min/max=null on SalarySuggestion.fallback)
}
```

- **`source`**: required, non-null, machine-readable. Frontend uses **only** this field to branch into degraded UX (per AC-8 + spec §Frontend render contract).
- **`reason`**: free-text human-readable English (i18n is the frontend's job — the value is just a hint, not a translation key).
- Existing `SalarySuggestion.fallback(reason)` is the canonical reference implementation. Other endpoints that today bubble (e.g. `JobPostingAiService.generateJobDescription`) will gain a similar `Source` enum + `fallback()` factory in their own DTO classes — **no central `Source` enum** because the values are domain-specific and a shared enum would be a god-class.
- Status code: **always 200**. Never 2xx-but-not-200 (no 202, no 204).

### 3.3 Bubble response contract (`BUBBLE_503`)

`GlobalExceptionHandler.handleLlmUnavailableException` is rewritten to:

```jsonc
HTTP/1.1 503 Service Unavailable
Retry-After: 30
Content-Type: application/json

{
  "timestamp": "2026-05-08T12:34:56Z",
  "status": 503,
  "error": "Service Unavailable",
  "code": "LLM_UNAVAILABLE",
  "message": "AI service temporarily unavailable",
  "retryAfter": 30
}
```

- `Retry-After: <seconds>` (integer-form per RFC 9110 §10.2.3 — not HTTP-date form, simpler for clients).
- `retryAfter` is also in the body for SDK / MCP clients that have trouble reading headers from middleware.
- Default 30s; per-endpoint overridable via `@LlmResilience(retryAfterSeconds = 10)` for chat surfaces, 60s for exports. The handler reads the override from a `ThreadLocal<Integer>` populated by a tiny `HandlerInterceptor` (`LlmResilienceContextInterceptor`) that resolves the matched handler method's annotation pre-controller. If no annotation is found (shouldn't happen post-validator but defense-in-depth) defaults to 30s.
- **Never 500.** The catch-all `handleGenericException` adds a WARN log when it sees `LlmUnavailableException` in the cause chain (signals a leak — covered in §10 Phase 1).

### 3.4 Endpoint classification table — proposed (FOR FERNANDO REVIEW — not signoff)

These match spec §Surface area but consolidate them into the canonical decision table that ADR-007 will publish. **Every row is a recommendation pending Fernando's review per AC-1.**

| # | Endpoint | Controller / method | Service | Proposed mode | Retry-after | Rationale |
|---|---|---|---|---|---|---|
| 1 | `POST /api/v1/jobs/suggest-salary` | `SalarySuggestionController.suggest` | `SalarySuggestionService` | `GRACEFUL_FALLBACK` | n/a | Already implemented this way; canonical reference. |
| 2 | `POST /api/v1/jobs/ai/generate-description` | `JobPostingController.generateDescription` (line 105) | `JobPostingAiService` | `GRACEFUL_FALLBACK` (change) | n/a | Wizard must complete; admin can write manually. **Behavior change in Phase 3.** |
| 3 | `POST /api/v1/jobs/{id}/ai/linkedin-post-draft` | `JobPostingController.linkedInPostDraft` (line 123) | `LinkedInPostDraftService` | `BUBBLE_503` | 30s | Optional draft, coins refund handles failure. |
| 4 | `POST /api/public/jobs/{slug}/chat` | `PublicJobFitController.chat` (line 105) | `JobFitChatService` | `GRACEFUL_FALLBACK` | n/a | Anonymous visitor surface — must never 5xx. Returns degraded `ChatMessage` with `source=DEGRADED_CHAT`. |
| 5 | `POST /api/v1/jobs/{slug}/fit-from-profile` | `AuthenticatedJobFitController.fit` (line 34) | `JobFitChatService` | `GRACEFUL_FALLBACK` | n/a | Same chat path as #4 on auth side. |
| 6 | `POST /api/public/p/{slug}/messages` | `PublicChatController.message` (line 26) | `ChatService` | `GRACEFUL_FALLBACK` | n/a | Public profile chat; brand protection. |
| 7 | `POST /api/v1/exports/resume` | `ExportController.exportResume` | resume export service + LLM | `BUBBLE_503` | 60s | Async export job; 503 + retry acceptable, coins refund. |
| 8 | `POST /api/v1/exports/cover-letter` | `ExportController.exportCoverLetter` | cover-letter export | `BUBBLE_503` | 60s | Same rationale as #7. |
| 9 | `POST /api/v1/exports/background-deck` | `ExportController.exportBackgroundDeck` | background-deck export | `BUBBLE_503` | 60s | Same rationale as #7. |
| 10 | `POST /api/v1/linkedin/upload`, `/confirm` | `LinkedInImportController.upload/confirm` | `LinkedInAnalysisService` | `BUBBLE_503` | 30s | One-shot analysis; user can re-upload. |
| 11 | `POST /api/v1/applications/{id}/chat` | `AuthenticatedApplicationController.chat` (verify path during audit) | `ApplicationChatService` | `GRACEFUL_FALLBACK` | 10s | Applicant chat — degraded message beats 5xx. |

Spec listed 10; the audit found 11 by splitting `/api/v1/exports/{resume, cover-letter, background-deck}` into 3 distinct endpoints and treating `/api/v1/linkedin/upload` + `/confirm` as one "LinkedIn analysis" surface. ADR-007 must reconcile and publish the final count.

The Phase 2 audit MUST also `git grep -nE 'LlmRouterService|ByokAwareLlmRouter' src/backend src/linkedin src/exports src/ai-chat` to confirm no endpoint was missed and update this table accordingly.

---

## 4. Module Map

### `ai-chat/`
- **NEW** `src/main/java/com/interviewme/aichat/resilience/LlmResilience.java` — annotation + `Mode` enum.
- **NEW** `src/main/java/com/interviewme/aichat/event/LlmDegradedEvent.java` — published by service-layer fallbacks; consumed by observability listener (Constitution Principle 14).
- **NO change** to `LlmRouterService`, `LlmUsageTrackingService`, or `LlmUnavailableException` — interface stable per spec (out-of-scope §3).

### `sboot/`
- **NEW** `src/main/java/com/interviewme/config/LlmResilienceValidator.java` — `ApplicationListener<ContextRefreshedEvent>` that walks `ApplicationContext` for `@RestController` beans, inspects each `@RequestMapping`-annotated method, computes whether its declaring service tree contains `LlmRouterService` / `ByokAwareLlmRouter` as a transitive dependency, and throws `IllegalStateException` listing every unmarked offender. Logs a single line per violation: `LLM_RESILIENCE_MISSING controller=X method=Y dependsOn=Z`.
- **NEW** `src/main/java/com/interviewme/config/LlmResilienceContextInterceptor.java` — `HandlerInterceptor` that reads `@LlmResilience` off the matched `HandlerMethod` in `preHandle` and stores `retryAfterSeconds` in a `ThreadLocal<Integer>`; clears in `afterCompletion`. Registered via `WebMvcConfigurer.addInterceptors`.
- **MODIFIED** `src/main/java/com/interviewme/config/GlobalExceptionHandler.java`:
  - `handleLlmUnavailableException` reads `ThreadLocal<Integer>` for `Retry-After`, falls back to `interviewme.llm.retry-after-seconds` property (default 30) if absent. Adds header + body field.
  - `handleGenericException` checks `ex` and `ex.getCause()` chain for `LlmUnavailableException`; if found, logs WARN `llm_unavailable_leaked_to_500_handler endpoint=... — check @LlmResilience marker`. Still returns 500 (don't silently mask), but observability sees the leak.
- **NEW** `src/main/resources/application.yml` entry: `interviewme.llm.retry-after-seconds: 30` (overridable per env).

### `backend/`
- **MODIFIED** every existing AI controller method per §3.4 audit table — add `@LlmResilience(mode = ..., retryAfterSeconds = ..., rationale = "...")`.
- **MODIFIED** `JobPostingAiService.generateJobDescription` — Phase 3 refactor: catch `LlmUnavailableException`, return new `JobDescriptionResponse.fallback(reason)` (analogous to `SalarySuggestion.fallback`). Add `Source` enum to `JobDescriptionResponse`.
- **MODIFIED** `JobFitChatService` — for the `GRACEFUL_FALLBACK` paths (endpoints 4, 5), catch `LlmUnavailableException` and return a `ChatMessage` with assistant content "I'm temporarily unable to evaluate fit — please try again in a moment." and `source=DEGRADED_CHAT`. Spec wording is the default; final wording subject to Open Question #2.
- **MODIFIED** `ChatService.sendMessage` (public profile chat, endpoint 6) — same pattern as `JobFitChatService`.
- **MODIFIED** `ApplicationChatService` (endpoint 11) — same pattern.
- **NO change** to `LinkedInPostDraftService`, `LinkedInAnalysisService`, export services — they remain `BUBBLE_503` and rely on `GlobalExceptionHandler`. Phase 3 verifies they actually return 503 (not 500) by writing the contract test before any code touch (TDD).
- **NEW** `JobDescriptionResponse.java` — wrap the existing return shape with a `source` field + `fallback(reason)` factory. The frontend already renders `JobDescriptionResponse` so this is a backwards-compatible field addition (existing consumers ignore unknown fields).

### `linkedin/`, `exports/`
- Annotation only; no behavior change. Both classified `BUBBLE_503`.

### `common/`
- No changes.

### `billing/`
- **VERIFY** that `BUBBLE_503` paths refund coins on the bubbling exception. Spec §3.4 rationale leans on this; the audit confirms (current state per `LinkedInPostDraftService` already refunds on `LlmUnavailableException` via try/finally). Document in ADR-007.

### `frontend/`
- Per spec §Frontend render contract — no new components, only updates:
  - `JobCreateWizard.tsx` already renders `source=FALLBACK` for salary; **add** the same yellow-banner pattern to the description step once `JobDescriptionResponse.source=FALLBACK` ships in Phase 3.
  - `JobFitChatWidget.tsx` (and the auth-side equivalent) — render `source=DEGRADED_CHAT` as a normal assistant turn with a small "(AI temporarily degraded)" caption. No red error banner.
  - `useRetryAfter()` hook (NEW, `frontend/src/hooks/useRetryAfter.ts`) — reads `Retry-After` from a 503 response, returns a countdown for the retry button (used in `JobPostingAiActions`, `LinkedInPostDraftButton`, `ExportButton`).
  - **i18n keys** added to `frontend/src/locales/{en,pt-BR}/errors.json`:
    - `errors.llm.degradedFallback`
    - `errors.llm.degradedChat`
    - `errors.llm.retryIn` (uses `{{seconds}}` interpolation)
- `data-testid` additions (per spec + AGENTS.md "data-testid on every new interactive element"):
  - `llm-degraded-banner`
  - `llm-retry-button`
  - `llm-degraded-chat-message`

### `e2e/`
- **NEW** POM `e2e/src/pages/LlmResilienceContractsPage.ts` — thin wrapper exposing locators for the three `data-testid` above, plus assertion methods `expectFallbackBanner()`, `expectRetryButton(seconds)`, `expectDegradedChatMessage()`.
- **NEW** test file `e2e/src/tests/llm-resilience-contracts.spec.ts` — 1 contract test per endpoint per mode (≥11 endpoints × 1 test = ≥11 tests). Each test uses `withLlmBehavior('unavailable', ...)` from 037's `e2e/src/utils/llmHarness.ts`.
- **NEW** unit-test-style spec `e2e/src/tests/llm-resilience-archunit.spec.ts` — runs the JVM ArchUnit-style validator against a deliberately-broken fixture and asserts the build / boot fails (belt-and-suspenders).

---

## 5. Data Model

**No schema changes.** No migration. Spec §DB schema explicitly says "no schema changes."

---

## 6. API Contracts

| Endpoint | Method | Old failure shape | New failure shape | Behavior change |
|---|---|---|---|---|
| `POST /api/v1/jobs/suggest-salary` | POST | 200 + `source=FALLBACK` | unchanged | none |
| `POST /api/v1/jobs/ai/generate-description` | POST | 503 `{code:"LLM_UNAVAILABLE"}` | **200 + `source=FALLBACK`** in `JobDescriptionResponse` | **CHANGE** — wizard now completes; admin manual-entry path. |
| `POST /api/v1/jobs/{id}/ai/linkedin-post-draft` | POST | 503 (no `Retry-After`) | **503 + `Retry-After: 30`** | header added |
| `POST /api/public/jobs/{slug}/chat` | POST | depends on current code path | **200 + `ChatMessage` with `source=DEGRADED_CHAT`** | **CHANGE** — never 5xx for visitors. |
| `POST /api/v1/jobs/{slug}/fit-from-profile` | POST | depends on current code path | **200 + `source=DEGRADED_CHAT`** | **CHANGE** — same. |
| `POST /api/public/p/{slug}/messages` | POST | depends on current code path | **200 + `source=DEGRADED_CHAT`** | **CHANGE** — same. |
| `POST /api/v1/exports/{resume\|cover-letter\|background-deck}` | POST | 5xx mix | **503 + `Retry-After: 60`** | header + status-code stabilization |
| `POST /api/v1/linkedin/upload`, `/confirm` | POST | 5xx mix | **503 + `Retry-After: 30`** | header + status-code stabilization |
| `POST /api/v1/applications/{id}/chat` | POST | depends on current code path | **200 + `source=DEGRADED_CHAT`** | **CHANGE** — same. |

Error codes (unchanged for callers that already handle 503):
- 400 — validation (existing)
- 402 — insufficient balance (existing)
- 403 — wrong tenant (existing — see §7)
- 404 — entity not found (existing)
- 422 — n/a for these endpoints
- **503 — LLM unavailable, NEVER 500** (new contract)

Example payload — `GRACEFUL_FALLBACK` for `JobDescriptionResponse`:

```json
{
  "source": "FALLBACK",
  "reason": "AI temporarily unavailable",
  "title": null,
  "description": null,
  "responsibilities": null,
  "qualifications": null,
  "generatedAt": "2026-05-08T12:34:56Z",
  "fromCache": false
}
```

Example payload — `BUBBLE_503`:

```http
HTTP/1.1 503 Service Unavailable
Retry-After: 30
Content-Type: application/json

{
  "timestamp": "2026-05-08T12:34:56Z",
  "status": 503,
  "error": "Service Unavailable",
  "code": "LLM_UNAVAILABLE",
  "message": "AI service temporarily unavailable",
  "retryAfter": 30
}
```

---

## 7. Security & Multi-Tenant Gate

**Zero new attack surface.** This spec changes failure-mode shapes, not authorization paths. The audit MUST confirm that for every endpoint reclassified from 503 to 200 (notably endpoints 2, 4, 5, 6, 11), the tenant gate fires **before** the LLM call, so a degraded response cannot be a vector for cross-tenant data leakage (impossible because the degraded payload contains no DB content, but verified explicitly).

Quoting AGENTS.md verbatim:

> **Multi-tenancy gate (defense in depth)**
>
> Every authenticated controller path under `/api/v1/**` that touches a tenant-scoped resource must do BOTH:
>
> 1. `@PreAuthorize("hasRole('...')")` for role enforcement
> 2. Explicit `app.tenantId == user.tenantId` check in the service, throwing `AccessDeniedException` on mismatch (returns 403 to the client)
>
> Role check alone is insufficient — any COMPANY_ADMIN could fish other tenants' lead IDs without the tenant gate.

Application to spec 038:
- The annotation + validator + 503 wiring run AFTER controller method dispatch (i.e. after `@PreAuthorize` and after the service-layer tenant check). They cannot loosen authentication.
- Fallback DTOs MUST contain **no tenant data**. The `reason` field is a static string; `source` is an enum. Audit Phase 2 verifies no fallback factory accidentally interpolates tenant identifiers.
- The tenant ID context propagates into `LlmDegradedEvent` (Principle 14) so observability dashboards can per-tenant the degradation rate. This is the **only** new place tenant ID flows; verified covered by `MDC.get("tenantId")` already populated by upstream filters — no new propagation code.

Quoting AGENTS.md again:

> **`@Transactional` boundary**
>
> Don't double-wrap `@Transactional` on a controller method that calls an `@Transactional` service AND catches checked exceptions to map to HTTP codes. The inner service marks the transaction rollback-only on throw; the outer controller `@Transactional` then throws `UnexpectedRollbackException` at commit, masking the intended 422/404 with a 500.

Application: Phase 3 refactors that introduce service-layer `try/catch (LlmUnavailableException)` MUST keep `@Transactional` on the **service**, not the controller. The catch-and-fallback pattern returns a normal DTO from the service so no rollback is triggered. **No controller in scope of this plan adds `@Transactional`.** Validator includes a check: any `@LlmResilience` controller method that ALSO has `@Transactional` is a build error.

---

## 8. Tx / JPA Gate — Observability MUST track fallback events

Per Constitution Principle 6 + spec Constitution alignment §, **every fallback path MUST still call `LlmUsageTrackingService.track(...)` so the dashboards that count "LLM calls per tenant" don't go silent during a degraded period.**

Mechanism:
- `LlmUsageTrackingService.track(...)` is already `@Transactional(propagation = REQUIRES_NEW, noRollbackFor = Throwable.class)` (verified at `ai-chat/.../LlmUsageTrackingService.java:40`). This is exactly the design that prevents the v1.61.1 SQLState 25006 incident from recurring during fallbacks.
- For `GRACEFUL_FALLBACK` services (`SalarySuggestionService` already does this; `JobPostingAiService`, `JobFitChatService`, `ChatService`, `ApplicationChatService` will be modified in Phase 3): in the `catch (LlmUnavailableException)` block, BEFORE returning the fallback DTO, call `usageTrackingService.track(tenantId, userId, LlmSource.FALLBACK, 0L, 0L, ...)` with token counts of zero and a `failureReason` field on `LlmUsageEvent` (verify the model has this field; if not, add it via migration — but per spec "no schema changes," prefer reusing an existing column or piggybacking on the existing `metadata` JSONB).
- For `BUBBLE_503` services: usage tracking happens **before** the LLM call (existing pattern in `LlmRouterService`); the bubbling exception does not need a second track call. Document this in the ADR.
- Every fallback also publishes an `LlmDegradedEvent` (new, in `ai-chat/event/`) with `endpoint`, `tenantId`, `reason`, `mode` so a dashboard listener can aggregate the fallback rate per endpoint.

This is **not** optional and **not** Phase 4 — it's part of Phase 3 because shipping a fallback without observability means we can't measure success metric §AC-7 ("Zero `LlmUnavailableException` reaching `handleGenericException` over 30 days").

---

## 9. Frontend Wiring

### Routes
No new routes. All changes are in existing components.

### i18n
Two locale files modified — `frontend/src/locales/en/errors.json` and `frontend/src/locales/pt-BR/errors.json`. New namespace tree under `errors.llm`:

```
errors.llm.degradedFallback         (new — fallback banner copy)
errors.llm.degradedChat             (new — degraded chat caption)
errors.llm.retryIn                  (new — retry button countdown)
```

Translations land in tasks.md, not here.

### State management (React Query)
- No new query keys.
- For `BUBBLE_503` mutations: existing mutations already invalidate on success; on 503 the `onError` handler now reads `Retry-After` (via the new `useRetryAfter()` hook) and disables the retry button until the countdown elapses.
- For `GRACEFUL_FALLBACK` responses: cache the response normally — `source=FALLBACK` is data, not error. **Do not** invalidate or retry automatically.

### `data-testid` additions
- `llm-degraded-banner` — yellow info banner (fallback)
- `llm-retry-button` — countdown button (bubble)
- `llm-degraded-chat-message` — degraded turn in chat widgets

### Frontend impact summary (per spec §Out of scope #9 — only newly-changing endpoints)
| Component | Change |
|---|---|
| `JobCreateWizard.tsx` (description step) | Render `JobDescriptionResponse.source=FALLBACK` with yellow banner + manual-entry textarea (mirrors salary step) |
| `JobFitChatWidget.tsx` | Render `source=DEGRADED_CHAT` as normal assistant turn + caption |
| `AuthenticatedJobFitBanner.tsx` | Same as above |
| `PublicChatWindow.tsx` (recruiter chat) | Same |
| `ApplicationChatPanel.tsx` | Same |
| `LinkedInPostDraftButton.tsx` | Wire `useRetryAfter()` to retry button |
| `ExportButton.tsx` | Wire `useRetryAfter()` to retry button |
| `LinkedInImportFlow.tsx` | Wire `useRetryAfter()` to retry button |

Existing surfaces that already conform (salary suggestion) are untouched.

---

## 10. Test Strategy

### Unit tests (JUnit, Java)
- **`LlmResilienceValidatorTest`** in `sboot/src/test/...` — fixtures with controllers that (a) correctly annotate, (b) miss the annotation, (c) double-wrap `@Transactional`. Asserts validator throws `IllegalStateException` listing each offender. Lives in `sboot` because the validator is a Spring boot-time concern.
- **`GlobalExceptionHandlerTest`** — extend the existing test (if any; create if not) to assert `Retry-After` header presence on `LlmUnavailableException`, default 30, override via `ThreadLocal`. Body shape includes `retryAfter` field.
- **DTO factory tests** — `JobDescriptionResponse.fallback(reason)`, etc. — assert `source` is `FALLBACK`, all data fields null.

### Integration tests (Spring `@SpringBootTest`)
- **`LlmResilienceContractIntegrationTest`** — for each of the 11 endpoints, `@SpringBootTest` + `@TestPropertySource(properties="app.test.llm-fake.enabled=true")` + send `X-Test-Llm-Behavior: unavailable` + assert response matches the endpoint's declared mode (200 + `source` for graceful, 503 + `Retry-After` for bubble). **Depends on 037's `FakeLlmClient` + `app.test.llm-fake.enabled` flag (per 037 Amendment 2026-05-08 — no profile, just the flag).**
- **`LlmResilienceObservabilityTest`** — asserts that on a `GRACEFUL_FALLBACK` response, `llm_usage_event` row is written with `source=FALLBACK`. Asserts `LlmDegradedEvent` is published. Uses `@RecordApplicationEvents`.
- **`TenantGateAcrossFallbackTest`** — asserts that a wrong-tenant request to a `GRACEFUL_FALLBACK` endpoint still returns 403, NOT 200-with-fallback (security gate fires before LLM).

### E2E (Playwright POM)
- `e2e/src/tests/llm-resilience-contracts.spec.ts` — 11 endpoints × 1 unavailable test = 11 tests. Uses `withLlmBehavior('unavailable', async () => { ... })` from 037's harness. Each test asserts one of:
  - For graceful: response 200, JSON has `source` field, frontend shows `data-testid=llm-degraded-banner` OR `llm-degraded-chat-message`
  - For bubble: response 503, `Retry-After` header is positive integer, frontend shows `data-testid=llm-retry-button` with countdown text
- `e2e/src/tests/smoke.spec.ts` — add 1 test: `/actuator/info` returns no `llmResilienceMissing` warnings (signals validator passed at boot, post-merge).

### Test pyramid

```
                E2E (12% — 12 tests, slow)
              /                          \
        Integration (33% — ~33 tests, depends on 037)
       /                                          \
  Unit (55% — ~55 tests, fast)
```

**Target coverage:** 100% of the 11 endpoints exercise both their declared mode AND the leak-to-500 negative path. ArchUnit-style validator test in JVM unit layer.

---

## 11. Versioning Bump

**MINOR — 1.61.x → 1.62.0.**

Rationale: behavior changes for API consumers (notably `JobPostingAiService.generateJobDescription` switching from 503 to 200 + `source=FALLBACK`) are technically backwards-compatible (existing 503-handling clients still see 200 with empty data; they degrade to "no description" rather than error), but the addition of `Retry-After` headers on 503 and the new `source` field constitute a meaningful contract enhancement. MINOR captures this without claiming MAJOR breakage.

If any reclassification turns out to break a known external integrator (none expected per spec §ICP fit "external integrator" wants this), bump to MAJOR — but the spec frames this as an integrator-improvement, not a break.

Both files updated atomically: `src/gradle.properties` and `src/frontend/package.json`.

---

## 12. Deployment Plan

DEV-first per Constitution Principle 16 (cited verbatim in AGENTS.md). Standard sequence:

1. Bump version in both `gradle.properties` + `frontend/package.json` to `1.62.0`.
2. `cd src && bash buildImage.sh 1.62.0`.
3. `docker tag interview-me:1.62.0 interview-me:latest`.
4. `cd src/others/docker && docker compose up -d` — DEV deploy.
5. **Wait for DEV health UP**: `curl -sf https://dev-apps.fhgomes.com/interviewme-app/actuator/info | jq .build.version` returns `1.62.0`.
6. Verify validator passed at boot — inspect `/actuator/info` for `llmResilienceMissing` (must be absent or empty array).
7. Run smoke + the new contract tests against DEV: `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts llm-resilience-contracts.spec.ts`.
8. Commit + push.
9. **STOP.** Ask Fernando before promoting to PROD.
10. PROD promotion: update `src/.env IM_APP_VERSION=1.62.0`, `cd src && docker compose up -d`, verify PROD `/actuator/info`.

**Hotfix exception:** if Phase 3 lands a regression that breaks an existing endpoint contract (e.g. `JobPostingResponse` schema change breaks the wizard mid-flight), allow rollback to the previously-known-good tag without DEV gate, per Constitution Principle 16 hotfix exception.

**WIP backlog drain:** if 037 is still in flight when 038 ships to DEV, both must be DEV-green before either touches PROD. The 037 + 038 pair ships together to PROD.

---

## 13. ADR Required? — YES

**Path:** `docs/adr/ADR-007-llm-resilience-policy.md`
**Authoring sequence:** ADR-007 is **Phase 1 Task 1** in tasks.md — written before the annotation lands so reviewers reading the first PR see (a) the policy, (b) the marker, (c) the validator, (d) the new exception handler in one self-contained change set. The ADR's audit table (per AC-1) is filled in incrementally during Phase 2 audit work and finalized before Phase 3 (behavior change) merges.

**One-paragraph summary of the decision the ADR ratifies:**

> ADR-007 mandates that every controller method whose service tree transitively reaches `LlmRouterService` or `ByokAwareLlmRouter` MUST declare `@LlmResilience(mode)` with `mode ∈ {GRACEFUL_FALLBACK, BUBBLE_503}`. `GRACEFUL_FALLBACK` returns HTTP 200 with a top-level `source` field whose value identifies the degraded mode; the response NEVER returns 5xx. `BUBBLE_503` returns HTTP 503 with a `Retry-After: <seconds>` header (default 30s, overridable per endpoint via the annotation parameter); the body matches `{code: "LLM_UNAVAILABLE", retryAfter: <seconds>, ...}`. Compliance is enforced at Spring `ContextRefreshedEvent` time by `LlmResilienceValidator` which fails boot listing every unmarked offender — symmetric ergonomics to Spec 037's gate-duplo. The ADR includes the audit table classifying every existing AI endpoint with a 1-line rationale, signed off by Fernando before Phase 3 reclassifications merge.

---

## 14. Risk Register

| # | Risk | Probability | Impact | Mitigation |
|---|---|---|---|---|
| R1 | **Scope creep into UI redesign**: Phase 3 changes the failure UX; designers want a new component library for fallback states. | Medium | Medium | Plan §9 explicitly limits frontend changes to the 8 components listed. UI redesign is OUT (spec §Out of scope #9). Push back to a separate spec if pressure emerges. |
| R2 | **False-positive validator**: a controller injects `LlmRouterService` for a non-LLM code path (e.g. health check) and trips the validator. | Medium | Low | Annotation is cheap (`@LlmResilience(BUBBLE_503, rationale="not LLM-dependent on this method — annotated for the validator")`). Validator emits a clear log line so the developer knows what to do. Document the workaround in ADR-007 §FAQ. |
| R3 | **Retry storm**: `Retry-After: 30` on a popular endpoint during a real LLM outage causes thousands of clients to all retry at second 31, amplifying the outage. | Low | High | Default tier 30s; chat tier 10s; export tier 60s. Recommend frontend `useRetryAfter()` adds 0–10% jitter (not in scope of this spec — flag in tasks.md). External integrators get the same `Retry-After`; if they don't jitter, that's their bug. Document the jitter recommendation in ADR-007. |
| R4 | **Behavior change breaks an unannounced external consumer**: a tenant's automation script depends on the 503 from `generate-description` and breaks when it becomes 200 + `source=FALLBACK`. | Low | Medium | Constitution Principle 1 + spec §AC-2 explicitly say the fallback path SHOULD never have been 503 — this is a fix, not a break. Document in ADR-007 + release notes. If a complaint surfaces, add a per-tenant feature flag to opt back into 503 (out of scope of this spec). |
| R5 | **Performance temptation — `repository.findAll().stream().filter()` in the validator** when scanning all controller methods. | Low | Low | Validator uses `BeanFactory.getBeansWithAnnotation(RestController.class)` + `Method.getAnnotation(...)` — no `findAll`. Explicitly forbidden per AGENTS.md "Performance: use repository queries for filtering. Do not fetch broad datasets and filter with streams in application memory." Validator is in-memory bean scan, not DB — flagged here as a temptation to watch for in code review. |
| R6 | **Phase 4 unblocks late** (Spec 037 slips): 038 ships Phases 1–3 without contract tests. | Medium | Medium | Phases 1–3 are independently valuable (annotation enforced, headers added, behavior fixed). Phase 4 adds tests as soon as 037 lands. Document the gap in the release notes. |
| R7 | **Audit misses an endpoint**: Phase 2 grep doesn't find a service that uses `RagService` or `ChatLanguageModel` directly without going through `LlmRouterService`. | Low | Medium | Validator scans for both `LlmRouterService` AND `ByokAwareLlmRouter` AND `dev.langchain4j.model.chat.ChatLanguageModel` (LangChain4j base interface). If a service calls LangChain4j directly bypassing the router, that's a separate bug — surface it during Phase 2 audit and fix or escalate. |

---

## 15. Migration / Phase Order

Strict dependency order. **No phase starts until the previous phase is on `main` and DEV-green.**

### Phase 1 — Infra (no behavior change)
**Goal:** Land the marker, validator, and `Retry-After` plumbing so Phase 2 has something to apply.

1. Author `docs/adr/ADR-007-llm-resilience-policy.md` (skeleton + audit-table headers + decision rationale; rows filled in Phase 2).
2. Add `@LlmResilience` annotation + `Mode` enum to `ai-chat`.
3. Add `LlmResilienceValidator` to `sboot`. Initial mode: **WARN-only** (logs unmarked offenders, does NOT fail boot). This lets Phase 2 land incrementally without one missing annotation breaking DEV.
4. Add `LlmResilienceContextInterceptor` to `sboot`.
5. Modify `GlobalExceptionHandler.handleLlmUnavailableException` to emit `Retry-After` + `retryAfter` body field.
6. Modify `GlobalExceptionHandler.handleGenericException` to log WARN on `LlmUnavailableException` cause-chain leaks.
7. Add `interviewme.llm.retry-after-seconds: 30` to `application.yml`.
8. Unit tests: `LlmResilienceValidatorTest`, `GlobalExceptionHandlerTest` (Retry-After).
9. Bump 1.62.0-SNAPSHOT.0 (or equivalent). Deploy DEV. Smoke.

### Phase 2 — Audit + annotate (no behavior change)
**Goal:** Apply the annotation to every existing AI endpoint per the §3.4 table. Fernando signs off the audit table in ADR-007.

1. `git grep -nE 'LlmRouterService|ByokAwareLlmRouter|ChatLanguageModel' src/backend src/linkedin src/exports` — produce the full endpoint list.
2. For each endpoint, add `@LlmResilience(mode = ..., retryAfterSeconds = ..., rationale = "...")` to the controller method.
3. Update ADR-007 audit table with finalized rows.
4. Fernando reviews + signs off ADR-007 (AC-1 satisfied).
5. Flip `LlmResilienceValidator` from WARN-only to FAIL-FAST mode.
6. Bump 1.62.0. Deploy DEV. Smoke + annotation-presence verification (`actuator/info` reports zero unmarked).

### Phase 3 — Behavior change refactors
**Goal:** Honor the declared mode for every endpoint. Endpoints whose old behavior didn't match their declared mode get refactored.

Per the §6 contract table, the following endpoints change behavior:
- Endpoint 2 (`generate-description`): bubble → graceful. Add `JobDescriptionResponse.fallback(reason)`. Refactor `JobPostingAiService` to catch `LlmUnavailableException`. Track usage with `source=FALLBACK`. Publish `LlmDegradedEvent`. Frontend: extend `JobCreateWizard.tsx` description step with the fallback banner.
- Endpoints 4, 5, 6, 11 (chat surfaces): bubble → graceful. Add degraded `ChatMessage` factory. Refactor each chat service. Frontend: extend chat widgets with degraded-message rendering.
- Endpoints 3, 7, 8, 9, 10 (`BUBBLE_503` already): verify the bubble actually emits 503 (not 500). Write a targeted test forcing a `LlmUnavailableException` and asserting status code; refactor any service that swallows the exception.

Each endpoint is a separate PR (or grouped by domain — chat services share enough code to land together). Each PR ships through DEV smoke before merge.

Bump 1.62.0 → 1.62.x for each PR if needed; final bump to 1.63.0 is allowed if the cumulative behavior change feels MINOR-worthy in retrospect.

### Phase 4 — Contract tests (DEPENDS ON 037)
**GATE:** Phase 4 cannot start until Spec 037 ships `FakeLlmClient` + `X-Test-Llm-Behavior` header support to DEV. If 037 is still in flight, Phase 4 is parked.

1. Add `e2e/src/pages/LlmResilienceContractsPage.ts`.
2. Add `e2e/src/tests/llm-resilience-contracts.spec.ts` — 11 tests (one per endpoint).
3. Add `LlmResilienceContractIntegrationTest` (JVM `@SpringBootTest`).
4. Add `LlmResilienceObservabilityTest` (asserts usage event written + `LlmDegradedEvent` published).
5. Add `TenantGateAcrossFallbackTest` (asserts 403 still beats 200-fallback).
6. Add ArchUnit-style test as belt-and-suspenders.
7. Wire into the `llm-resilience` Gradle test tag (defined in 037).
8. Bump version. Deploy DEV. Smoke + new contract suite must pass.
9. Fernando approves PROD promote.

---

## 16. Dependency on Spec 037

**Hard gate, repeated explicitly because it is THE most likely failure mode of this plan:**

- **Phase 1, 2, 3** can proceed without 037. They use the existing live `claude-proxy` to test indirectly (acknowledging that this is exactly the gap 037 fixes). **Tradeoff:** Phase 3 behavior changes might ship without deterministic tests. This is acceptable for the MINOR bump because a manual smoke test (kill `claude-proxy` on DEV, hit each endpoint, eyeball the response) is feasible for 11 endpoints.
- **Phase 4** is the **first big customer** of 037. The integration tests (`LlmResilienceContractIntegrationTest`) require `@TestPropertySource(properties="app.test.llm-fake.enabled=true")` + `FakeLlmTestHelper.withBehavior(...)` from 037. The E2E tests require `withLlmBehavior(...)` helper from 037 (header `X-Test-Llm-Behavior`). Per 037 Amendment 2026-05-08, no profile activation needed — just the flag.
- **If 037 ships first** (recommended sequence per spec §Deps + sequencing): 038 Phase 4 lands the day 037 hits DEV. Total elapsed: ~3 days for 038 if 037 is already there.
- **If 037 + 038 ship in parallel** (acceptable per spec): 038 Phases 1–3 land first; Phase 4 waits for 037. Coordinate via the worktree-merge-verify protocol in CLAUDE.md so the two specs don't fight over `GlobalExceptionHandler`, `LlmRouterService`, or the `e2e/src/utils/` directory.

Communication protocol: this plan's tasks.md **must** declare the 037 dependency on every Phase 4 task and tag them `blocked-on-037` so any task-decomposer agent can defer them automatically.

---

## 17. Open Questions (carried from spec)

- **Q1 — Mode for `generate-description`**: plan recommends `GRACEFUL_FALLBACK` per spec §Open Q#1; pending Fernando confirm.
- **Q2 — Public visitor chat wording**: plan uses spec's default ("I'm temporarily unable to evaluate fit — please try again in a moment."); pending brand voice review.
- **Q3 — `Retry-After` tiering**: plan uses tiered defaults (chat=10s, default=30s, exports=60s); pending Fernando confirm.
- **Q4 — Marker mechanism**: **resolved by this plan** — annotation + boot-time validator. Fernando can override at Phase 1 review.
- **Q5 — ADR-007 ownership**: plan declares Claude drafts the ADR as Phase 1 Task 1; Fernando reviews + signs off in Phase 2.
- **Q6 — Wave numbering**: plan parks at Wave 40 per spec; ROADMAP update is a tasks.md item, not a plan concern.

---

## 18. References

- [Spec 038](./spec.md)
- [Spec 037](../037-llm-failure-test-harness/spec.md)
- [Constitution](../../.specify/memory/constitution.md) — Principles 1, 5, 6, 14, 16
- [AGENTS.md](../../src/AGENTS.md) — Multi-tenancy gate, `@Transactional` boundary, performance rules
- [GlobalExceptionHandler](../../src/sboot/src/main/java/com/interviewme/config/GlobalExceptionHandler.java)
- [LlmUnavailableException](../../src/ai-chat/src/main/java/com/interviewme/aichat/exception/LlmUnavailableException.java)
- [LlmUsageTrackingService](../../src/ai-chat/src/main/java/com/interviewme/aichat/service/LlmUsageTrackingService.java) — REQUIRES_NEW pattern
- [SalarySuggestion (canonical fallback DTO)](../../src/backend/src/main/java/com/interviewme/salary/dto/SalarySuggestion.java)

---

## 5-Line Digest

Plan 038 picks `@LlmResilience(GRACEFUL_FALLBACK | BUBBLE_503)` annotation on controller methods + a `ContextRefreshedEvent` validator that fails boot if any controller method whose service tree reaches `LlmRouterService` is unmarked — symmetric to spec 037's gate-duplo. `GlobalExceptionHandler` gains `Retry-After: <seconds>` header (tiered: chat 10s, default 30s, exports 60s) and a WARN-on-leak in the catch-all 500 handler; every fallback path still calls `LlmUsageTrackingService.track(...)` (REQUIRES_NEW preserves observability). Rollout is 4 strict phases — infra → annotate → behavior refactor → contract tests — with Phase 4 hard-gated on Spec 037 landing the `FakeLlmClient` harness. ADR-007 is Phase 1 Task 1 and carries the per-endpoint audit table for Fernando signoff. No DB schema changes, no new entities, MINOR version bump (1.62.0), DEV-first per Constitution Principle 16; risks tracked are scope creep into UI redesign, validator false positives, retry storms, and Phase 4 slipping if 037 slips.
