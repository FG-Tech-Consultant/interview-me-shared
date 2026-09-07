# Spec 038 — LLM Resilience Contracts

**Wave target:** 40 — platform hygiene / reliability bundle
**Status:** spec only
**Author:** Claude (drafted from Fernando's request 2026-05-08)
**Depends on:** Spec 037 (LLM Failure Test Harness) — HARD. Without the harness, the contract assertions in this spec are unenforceable.

---

## Problem

InterviewMe has 10+ endpoints that depend on the LLM. Today each one handles LLM failure differently and inconsistently — there is **no documented policy** for when to fall back gracefully vs when to fail loudly.

- `SalarySuggestionService.suggest()` (`POST /api/v1/jobs/suggest-salary`) → **graceful fallback** via `SalarySuggestion.fallback(reason)`. Returns 200 with `source=FALLBACK` and a manual-entry hint. Never throws past the controller.
- `JobPostingAiService.generateJobDescription()` (`POST /api/v1/jobs/ai/generate-description`) → **bubbles `LlmUnavailableException`** which `GlobalExceptionHandler` maps to `503 {code:"LLM_UNAVAILABLE"}`. The wizard step shows a generic error and the user is stuck.
- `LinkedInPostDraftService`, `JobFitChatService` (public anon + auth fit-from-profile), `ChatService` (recruiter chat), `LinkedInAnalysisService`, `ApplicationChatService` — each makes its own ad-hoc choice without a written rule.
- `GlobalExceptionHandler` returns 503 but **no `Retry-After` header**, so well-behaved clients (SDK, MCP, ATS integrations from Wave 21+) cannot back off intelligently.

The v1.61.1 incident (commit `c0b7424` — `fix(ai-chat): isolate llm_usage_event INSERT from caller's readOnly tx`) showed that an inner LLM-side failure (PostgreSQL SQLState 25006 on the audit insert) bubbled to two endpoints with different blast radii: salary suggestion silently fell back (good — recruiter never noticed), but job-description generation 5xx'd. The same root cause produced two different user experiences purely because nobody had decided what the right behavior was.

When Spec 037 lands the FakeLlmClient harness, contract tests will need a norm to assert against — otherwise the harness is "a tool without a rule" and each new test arbitrarily encodes its author's opinion. This spec writes the rule.

## Personas affected

- **Recruiter / Company Admin** — wants predictable behavior when the LLM is degraded. "Does my wizard finish or not?" must have one answer.
- **Visitor on a public job page** — expects the JobFit chat to "always work" even if degraded. A 503 mid-conversation reads as "the company is broken", not "the AI is having a bad day".
- **Backend dev (us)** — needs a decision rule when adding a new AI endpoint, so reviewers don't have to re-derive the answer in every PR.
- **Tech lead / architect (Fernando)** — needs a policy doc to point at during code review and for ADR conversations.
- **External integrator (ATS, MCP client, future SDK consumer)** — needs `Retry-After` on 503 and a stable `source` field on graceful fallbacks so their clients can back off and render UX correctly.

## ICP fit

- **C8 — Talent Acquisition Lead at scale-up FinTech** (recruiter side): the difference between "wizard greys out the salary box and says 'enter manually'" and "wizard hard-errors mid-flight" is the difference between trust and a support ticket.
- **A1 — Public job visitor** (chat surface): degraded ≠ broken. Soft-fail with "I'm having trouble connecting, try again in a moment" beats a red 503 banner.
- **Phase 8/9 readiness** (SDK + MCP wedge): external clients need a contract — `Retry-After` on 503 + machine-readable `source` field on fallback — to be good citizens.

## User stories

| ID | Priority | Story |
|---|---|---|
| US-1 | P1 | As a **Company Admin** running the job-creation wizard, when the LLM is degraded, I want the wizard to complete with a clearly-marked manual-entry path on the salary step, and a soft-skip on the description step ("we couldn't draft for you — write it yourself or retry"), so I never lose my place. |
| US-2 | P1 | As a **Visitor** chatting on a public job page, when the LLM is degraded, I want the chat to respond with a friendly degraded message ("I'm temporarily unable to evaluate fit — please try again in a moment") instead of a 503, so the company's brand isn't damaged by my outage UX. |
| US-3 | P1 | As a **Backend dev**, when I add a new AI endpoint, I want a single decision rule (`GRACEFUL_FALLBACK` vs `BUBBLE_503`) and a marker (annotation or registry entry) that makes the choice explicit and reviewable, so my PR can't merge without making the call. |
| US-4 | P2 | As a **Tech lead**, I want a single ADR (`docs/adr/ADR-007-llm-resilience.md`) that I can link from any code review comment, so the policy survives team rotation and is the canonical reference. |
| US-5 | P2 | As an **External integrator** (ATS / SDK / MCP), when I hit an endpoint and the LLM is down, I want either (a) a 200 response with a stable `source: "FALLBACK"` field telling me the answer is degraded, or (b) a 503 response with a `Retry-After` header so my client can back off — never a 500. |
| US-6 | P3 | As **Fernando**, I want the rollout to start by auditing every existing AI endpoint and producing a public table of `endpoint → mode → rationale` in the ADR, so I can sanity-check the classification before the implementation lands. |
| US-7 | P3 | As a **Backend dev**, I want CI to fail when an AI service method calls `LlmRouterService` / `ByokAwareLlmRouter` without its enclosing controller method being marked with `@LlmResilience(...)` or registered, so the policy is enforced at compile / build time, not at code review. |

## Acceptance criteria

| # | Given | When | Then |
|---|---|---|---|
| AC-1 | The audit phase of the rollout | All existing AI endpoints are reviewed | A public table in `ADR-007` lists every endpoint as either `GRACEFUL_FALLBACK` or `BUBBLE_503` with a 1-line rationale, signed off by Fernando. |
| AC-2 | An endpoint marked `GRACEFUL_FALLBACK` (e.g. `POST /api/v1/jobs/suggest-salary`) | LLM throws `LlmUnavailableException` | Response is 200 with a machine-readable `source` field whose value identifies the degraded mode (e.g. `FALLBACK`, `MANUAL_ENTRY_HINT`, `DEGRADED_CHAT`). The HTTP status is **never** 5xx. |
| AC-3 | An endpoint marked `BUBBLE_503` (e.g. `POST /api/v1/jobs/ai/generate-description`) | LLM throws `LlmUnavailableException` | Response is 503 with a `Retry-After: <seconds>` header (default 30s, configurable). Body matches the existing `{code: "LLM_UNAVAILABLE", ...}` shape. **Never** returns 500. |
| AC-4 | A new AI endpoint is added without an `@LlmResilience(...)` annotation OR registry entry | The build runs (or a check runs in CI / `bootRun`) | The build/check **fails** with a clear message identifying the offending controller method. Choice between annotation, registry, or `ArchUnit`-style test is deferred to plan.md. |
| AC-5 | Spec 037's FakeLlmClient harness is wired in | Contract tests run for an endpoint marked `GRACEFUL_FALLBACK` | A test asserts the LLM is forced to throw, the HTTP response is 200, and the `source` field is one of the documented degraded values. |
| AC-6 | Spec 037's FakeLlmClient harness is wired in | Contract tests run for an endpoint marked `BUBBLE_503` | A test asserts the LLM is forced to throw, the HTTP status is 503, the `Retry-After` header is present and is a positive integer. |
| AC-7 | An endpoint historically returned 500 on LLM failure | The fix lands | Production logs show **zero** `LlmUnavailableException` reaching `GlobalExceptionHandler.handleGenericException` (the catch-all 500 path) over a 30-day window post-rollout. |
| AC-8 | A `GRACEFUL_FALLBACK` response | Frontend receives it | The recruiter UI renders an explicit degraded affordance modeled on the existing `SalarySuggestion` UX (yellow info banner + "manual entry" CTA), not a generic error toast. The `source=FALLBACK` field is the single source of truth for "show degraded UI". |
| AC-9 | A `BUBBLE_503` response | Frontend receives it | The recruiter UI shows a retry-with-backoff affordance ("AI is having trouble — retry in 30s") that respects the `Retry-After` header. |
| AC-10 | Public visitor chat (`POST /api/public/jobs/{slug}/chat`) classified as `GRACEFUL_FALLBACK` | LLM degraded | The chat returns a `ChatMessage` with assistant content like "I'm temporarily unable to evaluate fit — please try again in a moment" and `source: "DEGRADED_CHAT"`. The visitor never sees a 5xx. |
| AC-11 | The `@LlmResilience` marker (or registry equivalent) is in place | The Wave 38/39 backlog adds new AI endpoints (cold outreach, share images sidecar, etc.) | Each new endpoint ships with an explicit marker — no new "ad-hoc choice" path lands. |

## Surface area

### Backend — endpoint inventory (audit + classify)

This list is the audit input for AC-1. **Each entry below is a candidate; the rationale column is a recommendation, not a final decision** (final decisions land in `ADR-007` after Fernando review).

| Endpoint | Controller | Service | Recommended mode | Rationale |
|---|---|---|---|---|
| `POST /api/v1/jobs/suggest-salary` | `SalarySuggestionController.java` | `SalarySuggestionService.java` | `GRACEFUL_FALLBACK` | Already implemented this way. Wizard must complete; manual entry is a valid UX. |
| `POST /api/v1/jobs/ai/generate-description` | `JobPostingController.java:105` | `JobPostingAiService.java` | `GRACEFUL_FALLBACK` (change from current 503) | Same wizard, same logic — admin can write the description manually if AI is down. **Change required.** |
| `POST /api/v1/jobs/{id}/ai/linkedin-post-draft` | `JobPostingController.java:123` | `LinkedInPostDraftService.java` | `BUBBLE_503` | Optional draft, not blocking. 503 + retry is fine; coins are refunded. |
| `POST /api/public/jobs/{slug}/chat` | `PublicJobFitController.java:105` | `JobFitChatService.java` | `GRACEFUL_FALLBACK` | Public visitor surface — must never 5xx for anonymous users. Return a degraded chat message. |
| `POST /api/v1/jobs/{slug}/fit-from-profile` | `AuthenticatedJobFitController.java:34` | `JobFitChatService.java` | `GRACEFUL_FALLBACK` | Same chat path, auth side. Same UX rule. |
| `POST /api/public/p/{slug}/messages` (recruiter chat) | `PublicChatController.java:26` | `ChatService.java` | `GRACEFUL_FALLBACK` | Public profile chat — same brand-protection rule as JobFit chat. |
| `POST /api/v1/exports/resume`, `/cover-letter`, `/background-deck` | `ExportController.java` | export services + LLM | `BUBBLE_503` | Async export jobs; 503 with retry is acceptable, coins refund on failure. |
| `POST /api/v1/linkedin/upload`, `/confirm` | `LinkedInImportController.java` | `LinkedInAnalysisService.java` | `BUBBLE_503` | One-shot analysis; user can re-upload. No partial state to recover. |
| `POST /api/v1/applications/{id}/chat` | (find `AuthenticatedApplicationController` chat path) | `ApplicationChatService.java` | `GRACEFUL_FALLBACK` | Applicant-side chat — degraded message beats 5xx. |
| Future Wave 38: `POST .../ai/outreach-draft` (spec 036) | TBD | `ColdOutreachDraftService` (planned) | `BUBBLE_503` | Optional draft; coin refund handles failure. |
| Future Wave 39: career GPS, async interview prep, reverse-fit (specs 027–029) | TBD | TBD | **Decide at audit time** | Spec defers; plan.md will revisit. |

> **Note**: `LinkedInDraftService` (the inbox-reply draft, Wave 4-era) and `AiPromptsController` (admin prompt CRUD — does NOT call LLM directly) are explicitly **out of the LLM-resilience contract** scope. The former is a candidate for `BUBBLE_503` if/when revived; the latter doesn't talk to LLMs.

The audit MUST also `grep -rEn 'LlmRouterService|ByokAwareLlmRouter' src/backend` to catch any service the spec missed.

### Backend — mechanism (deferred to plan.md)

The marker/enforcement mechanism is **plan.md territory**. Spec only requires that *some* mechanism exist. Candidates plan.md will choose between:

- **Option A:** `@LlmResilience(GRACEFUL_FALLBACK | BUBBLE_503)` annotation on controller methods, enforced via an `ArchUnit` test that fails when a controller method's call graph reaches `LlmRouterService` without the annotation.
- **Option B:** A central `LlmResilienceRegistry` enum/map (`controllerMethodSignature → mode`), enforced via a startup check that walks `BeanFactory` and fails fast if an AI-touching controller method isn't registered.
- **Option C:** Combination — annotation for declaration, ArchUnit for enforcement.

### Backend — `GlobalExceptionHandler` updates (`src/sboot/.../GlobalExceptionHandler.java:367`)

- `handleLlmUnavailableException` MUST add a `Retry-After` header (default 30s, configurable via `interviewme.llm.retry-after-seconds`).
- The catch-all `handleGenericException` MUST log a WARN-level alert when it sees an `LlmUnavailableException` in the cause chain (signals a `BUBBLE_503` endpoint missed its bubbling — should never happen, but observability matters).
- Service-layer fallbacks (e.g. `JobPostingAiService` if classified `GRACEFUL_FALLBACK`) MUST catch `LlmUnavailableException` themselves and return a degraded DTO with `source` field — they MUST NOT rely on the global handler.

### Frontend — render contract

- For any DTO with `source` field, frontend uses **`source` as the single source of truth** for the degraded-vs-OK render branch. Hardcoded HTTP-status checks for "fallback" UX are forbidden.
- Reference implementation: `frontend/src/pages/admin/JobCreateWizard.tsx` salary step (already renders `source=FALLBACK` with a yellow info banner + manual-entry input). Use this as the visual + interaction model for all new `GRACEFUL_FALLBACK` UIs.
- For `BUBBLE_503` responses, frontend reads `Retry-After` header and renders a countdown retry button (e.g. `useRetryAfter()` hook — to be added in plan.md).
- Public visitor chat (`JobFitChatWidget.tsx`) renders the degraded assistant message in-line as a regular bot turn with a subtle "(AI temporarily degraded)" caption — no red error banner.

### DB schema

**No schema changes.** This spec is backend logic + ADR + tests only.

### i18n

Two new namespaces / keys (en + pt-BR):

- `errors.llm.degradedFallback` — "AI is having trouble — we filled in defaults, you can edit manually." (recruiter UI)
- `errors.llm.degradedChat` — "I'm temporarily unable to evaluate fit. Please try again in a moment." (visitor chat)
- `errors.llm.retryIn` — "AI is degraded — retry in {{seconds}}s" (BUBBLE_503 retry button label)

### E2E tests (depend on Spec 037 harness)

Per AC-5 and AC-6, every endpoint in the inventory gets at least 2 contract tests:

- `*-llm-fallback.spec.ts` — force LLM failure via Spec 037 harness, assert 200 + `source` field shape (for `GRACEFUL_FALLBACK` endpoints).
- `*-llm-bubble.spec.ts` — force LLM failure, assert 503 + `Retry-After` header (for `BUBBLE_503` endpoints).

Plus 1 architecture test:
- `llm-resilience-contracts.test.ts` (or Java `ArchUnitTest`) — fails when an AI-touching controller method has no marker.

### Documentation

- `docs/adr/ADR-007-llm-resilience.md` — written as part of this spec's implementation (NOT this spec). Spec only requires the ADR exist and contain the audit table per AC-1. The ADR is a hard deliverable, not a nice-to-have.

## Constitution alignment

- **Principle 5 (AI Integration and LLM Management)** — "All AI/LLM functionality MUST reside in the backend… Cost tracking and usage limits MUST be enforced." Resilience policy is the missing third leg of this principle: cost-tracked, limited, **and** predictable on failure.
- **Principle 6 (Observability and Debugging)** — "Track critical metrics: LLM calls per tenant (count, provider, model, latency, cost proxy)" — extend with **failure-mode classification** (`GRACEFUL_FALLBACK` triggered N times vs `BUBBLE_503` triggered N times per endpoint).
- **Principle 14 (Event-Driven Architecture)** — degraded responses SHOULD publish a `LlmDegradedEvent` so observability, alerting, and future "auto-page on prolonged degradation" features can subscribe without coupling to the controller layer.
- **Principle 16 (DEV-First Deploy Gating)** — the rollout MUST follow standard DEV-first discipline. Each endpoint reclassification MUST run its new contract tests on DEV before PROD promote.
- **Principle 1 (Simplicity First)** — this spec resists the temptation to invent retries, circuit breakers, or fallback LLMs. It only writes a rule and enforces it. Resilience patterns beyond that are explicitly out of scope.

## Out of scope

The following are explicitly excluded from this spec:

1. ❌ Implementing the test harness itself — that is **Spec 037**. This spec consumes the harness; it does not build it.
2. ❌ Adding new AI endpoints. Audit-and-classify only; no new surface area.
3. ❌ Changing LLM provider topology (router, BYOK, OpenAI-compat proxy, Ollama bean wiring) — this spec is about *how to react to failure*, not *how to call the LLM*.
4. ❌ Multi-region failover / hot-spare LLM provider routing.
5. ❌ Circuit-breaker library introduction (Resilience4j, Failsafe, etc.) — could be a future plan.md choice but is NOT a spec requirement. The spec only requires the resilience-mode marker.
6. ❌ Auto-retry inside the service layer. Retry is the **client's** responsibility (driven by `Retry-After`), not the server's.
7. ❌ Changing the existing `source: "LLM" | "BYOK" | "FALLBACK" | ...` enum semantics on `SalarySuggestion`. New `source` enum entries (e.g. `DEGRADED_CHAT`, `MANUAL_ENTRY_HINT`) MAY be added per endpoint; renaming or removing existing values is out of scope.
8. ❌ ADR-007 itself — the spec mandates the ADR but does NOT write it. ADR text lands in the implementation PR.
9. ❌ Frontend full migration of all existing AI surfaces. Spec only requires the **new contract** is honored end-to-end on the endpoints whose backend mode changes (notably `generate-description` and any visitor chat surfaces newly classified `GRACEFUL_FALLBACK`). Existing surfaces that already conform stay as-is.

## Success metrics

- **Coverage**: 100% of existing AI endpoints classified in `ADR-007` table by end of Wave 40.
- **Production hygiene**: Zero `LlmUnavailableException` reaching `GlobalExceptionHandler.handleGenericException` (the 500 path) in PROD over 30 days post-rollout. Tracked via existing `interview-me-prj` log aggregation.
- **CI gate**: New AI endpoints fail compile / `bootRun` / CI without an explicit `@LlmResilience` (or registry) entry. Verified by adding a deliberately-unmarked controller method in a test branch and confirming the build fails.
- **External-client correctness**: 100% of 503 responses from AI endpoints carry a `Retry-After` header (asserted per-endpoint in contract tests).
- **UX consistency**: Frontend renders degraded UI **only** off the `source` field, never off HTTP status. Verified by code-review checklist + grep audit (`grep -r "status.*===.*503" frontend/src` should return zero matches in AI-touching components).

## Open questions for Fernando

1. **Mode for `JobPostingAiService.generateJobDescription`**: spec recommends switching from `BUBBLE_503` to `GRACEFUL_FALLBACK` so the wizard always completes. Confirm? (Counter-argument: empty description is a worse UX than "AI down, retry" because it puts pressure on the admin to write 200 words from scratch on the spot.)
2. **Public visitor chat degraded message wording**: spec proposes "I'm temporarily unable to evaluate fit — please try again in a moment." Is the brand voice OK with that, or should we route through tenant `Custom Branding` for the agent-name + tone?
3. **`Retry-After` default**: spec proposes 30s. Is 30s the right floor, or should we tier (10s for chat, 60s for exports)?
4. **Marker mechanism (annotation vs registry vs ArchUnit-only)**: deferred to plan.md, but flag if you have a strong preference now to save a planning round.
5. **ADR-007 ownership**: spec says the ADR is written in the implementation PR. Do you want to draft it yourself first as a strategic-positioning artifact, or is "Claude drafts, you review" fine?
6. **Wave numbering**: spec proposes Wave 40. ROADMAP today shows Waves 37–38 in flight. Confirm wave slot or bump.

## Deps + sequencing

- **HARD pre-req**: Spec 037 (LLM Failure Test Harness). Without `FakeLlmClient` (or equivalent) you cannot write the contract tests in AC-5 / AC-6, and the spec's enforcement teeth are gone. Recommend implementing 037 first OR running 037 + 038 in parallel agents (sequence: 037 lands the harness on DEV → 038 writes the audit + ADR + the marker + the 503 `Retry-After` change → 037-style tests get added per-endpoint).
- **Soft pre-req**: None. The audit phase can start immediately and surface the recommended mode table for Fernando review even before the test harness is functional.
- **Pairs well with**: ADR-007 lands in the same PR as the marker mechanism, so reviewers see both the policy and its enforcement together.

---

## 5-line digest

Spec 038 writes the missing rule: every AI endpoint must declare `GRACEFUL_FALLBACK` (200 + `source` field) or `BUBBLE_503` (503 + `Retry-After` header), enforced by a code-level marker and contract tests built on Spec 037's harness. The audit covers ~10 existing endpoints (salary, job description, JobFit chat both surfaces, visitor chat, recruiter chat, exports, LinkedIn analysis, application chat, LinkedIn post draft) with recommended classifications subject to Fernando review. `GlobalExceptionHandler` adds `Retry-After` on 503; service-layer code adds explicit `LlmUnavailableException` catches for `GRACEFUL_FALLBACK` endpoints. Out of scope: test harness implementation (Spec 037), new endpoints, retry libraries, multi-region failover. Hard-depends on Spec 037; recommend running both in parallel with 037 landing the harness first.
