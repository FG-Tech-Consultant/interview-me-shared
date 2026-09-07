# ADR-008 — LLM Resilience Policy

**Status:** DRAFT — pending Fernando signoff
**Date:** 2026-05-09
**Spec:** [`specs/038-llm-resilience-contracts/spec.md`](../../specs/038-llm-resilience-contracts/spec.md)
**Plan:** [`specs/038-llm-resilience-contracts/plan.md`](../../specs/038-llm-resilience-contracts/plan.md)
**Supersedes:** none
**Related:** ADR-007 (MCP backend endpoints — different number, just mind the gap)

> **Note on numbering:** The plan/tasks reference `ADR-007-llm-resilience-policy.md`,
> but `ADR-007-mcp-backend-endpoints.md` already exists in this repo. To avoid
> renaming a shipped ADR, this policy lands as **ADR-008**. All spec/plan/tasks
> references to "ADR-007" map to this file.

---

## Decision

Every controller method whose service tree transitively reaches
`LlmRouterService` or `ByokAwareLlmRouter` MUST declare its failure-mode
contract via the `@LlmResilience(LlmResilienceMode.X)` annotation
(`src/ai-chat/.../resilience/LlmResilience.java`). The choice is binary:

| Mode | HTTP status on LLM failure | Caller-visible discriminator |
|---|---|---|
| `GRACEFUL_FALLBACK` | 200 | top-level `source` field |
| `BUBBLE_503` | 503 | `Retry-After` header + `code:"LLM_UNAVAILABLE"` body |

`BUBBLE_503` endpoints rely on the existing `GlobalExceptionHandler` to
shape the 503; Phase 1 (separate agent) adds the `Retry-After` header.
`GRACEFUL_FALLBACK` endpoints catch `LlmUnavailableException` themselves
and return a degraded DTO with a `source` field whose value identifies
the degraded mode (e.g. `FALLBACK`, `DEGRADED_CHAT`).

Compliance is enforced at Spring `ContextRefreshedEvent` time by
`LlmResilienceValidator` (Phase 1). The validator walks the bean
dependency graph; any `@RestController` method whose declared service
tree depends on the LLM router and lacks `@LlmResilience` fails boot.

---

## Modes

### `GRACEFUL_FALLBACK`

**Use when:** the user is mid-flow and a 5xx would damage trust or brand
(public visitor chat, applicant chat, wizard steps that must complete).

**Contract:**
- HTTP 200 (always — never 4xx for an LLM-side failure, never 5xx).
- Response body carries a top-level `source` field with one of the
  documented degraded enum values (per-DTO):
  - `SalarySuggestion.Source.FALLBACK` (existing canonical reference)
  - `AiJobDescriptionResponse.Source.FALLBACK` (added Phase 3)
  - `JobFitChatResponse.Source.DEGRADED_CHAT` (added Phase 3)
  - `ApplicationChatResponse.Source.DEGRADED_CHAT` (added Phase 3)
  - `ChatResponse.Source.DEGRADED_CHAT` (added Phase 3)
- Service catches `LlmUnavailableException` (and any other
  `RuntimeException` likely to indicate degraded LLM — judgment call per
  service) and returns the degraded DTO directly.
- Service still calls `LlmUsageTrackingService.track(...)` on the
  fallback path with `source=FALLBACK` (or domain equivalent) and zero
  tokens, so observability dashboards stay populated during outages.

**Reference implementation:** `SalarySuggestionService.suggest()` —
catches `RuntimeException`, returns `SalarySuggestion.fallback(reason)`.

### `BUBBLE_503`

**Use when:** the user is performing an optional operation that can be
retried later without losing context (LinkedIn post draft, resume export,
cover-letter export, background-deck export, LinkedIn import analysis).

**Contract:**
- HTTP 503 with `Retry-After: <seconds>` header (default 30s, override
  via `@LlmResilience(retryAfterSeconds = 60)` for exports, 10s for
  chat-style if ever needed).
- Body shape: `{timestamp, status:503, error:"Service Unavailable",
  code:"LLM_UNAVAILABLE", message, retryAfter:<seconds>}` (Phase 1 adds
  the `retryAfter` field; pre-Phase-1 the body lacks it but the header
  is the contract anchor).
- Service does NOT catch `LlmUnavailableException`. Coins MUST refund on
  the bubbling path (already implemented in
  `LinkedInPostDraftService` / `ChatService` via try/catch around the
  LLM call).
- `GlobalExceptionHandler.handleLlmUnavailableException` shapes the
  response.

---

## Audit table — all 11 existing AI endpoints

| # | Endpoint | Controller method | Service | Mode | Retry-after | Rationale |
|---|---|---|---|---|---|---|
| 1 | `POST /api/v1/jobs/suggest-salary` | `SalarySuggestionController.suggest` | `SalarySuggestionService` | `GRACEFUL_FALLBACK` | n/a | wizard must complete; manual entry valid UX (canonical reference) |
| 2 | `POST /api/v1/jobs/ai/generate-description` | `JobPostingController.generateDescription` | `JobPostingAiService` | `GRACEFUL_FALLBACK` | n/a | wizard must complete; admin can write manually (CHANGED from BUBBLE_503 behavior in Phase 3) |
| 3 | `POST /api/v1/jobs/{id}/ai/linkedin-post-draft` | `JobPostingController.generateLinkedInPostDraft` | `LinkedInPostDraftService` | `BUBBLE_503` | 30s | optional draft, coins refund handles failure |
| 4 | `POST /api/public/jobs/{slug}/chat` | `PublicJobFitController.chat` | `JobFitChatService` | `GRACEFUL_FALLBACK` | n/a | anonymous visitor surface — must never 5xx for brand protection |
| 5 | `POST /api/v1/jobs/{slug}/fit-from-profile` | `AuthenticatedJobFitController.fitFromProfile` | `JobFitFromProfileService` → `JobFitChatService` | `GRACEFUL_FALLBACK` | n/a | same chat path as #4 on auth side |
| 6 | `POST /api/public/chat/{slug}/messages` | `PublicChatController.sendMessage` | `ChatService.processMessage` | `GRACEFUL_FALLBACK` | n/a | public profile chat; brand protection same as #4 |
| 7 | `POST /api/exports/resume` | `ExportController.createResumeExport` | `ExportService.createResumeExport` | `BUBBLE_503` | 60s | async export job; coins refund acceptable |
| 8 | `POST /api/exports/cover-letter` | `ExportController.createCoverLetterExport` | `ExportService.createCoverLetterExport` | `BUBBLE_503` | 60s | same rationale as #7 |
| 9 | `POST /api/exports/background-deck` | `ExportController.createBackgroundDeckExport` | `ExportService.createBackgroundDeckExport` | `BUBBLE_503` | 60s | same rationale as #7 |
| 10 | `POST /api/v1/linkedin/analyze`, `POST /api/v1/linkedin/analyses/{id}/sections/{name}/suggestions` | `LinkedInController.analyze`, `LinkedInController.generateSuggestions` | `LinkedInAnalysisService` | `BUBBLE_503` | 30s | one-shot analysis; user can re-upload / retry |
| 11 | `POST /api/public/jobs/{slug}/apply/chat`, `POST /api/public/jobs/{slug}/apply/linkedin` | `PublicApplicationController.applicationChat`, `PublicApplicationController.uploadLinkedIn` | `ApplicationChatService` | `GRACEFUL_FALLBACK` | n/a | applicant chat — degraded message beats 5xx |

### Audit notes (deviations from plan §3.4)

- **Endpoint #6 path:** plan says `/api/public/p/{slug}/messages`; actual
  controller mapping is `/api/public/chat/{slug}/messages` (see
  `PublicChatController.java` line 13: `@RequestMapping("/api/public/chat")`).
  The functional surface (recruiter public profile chat) is unchanged.
- **Endpoint #7-9 path prefix:** plan says `/api/v1/exports/...`; actual
  controller mapping is `/api/exports/...` (see `ExportController.java`
  line 22: `@RequestMapping("/api/exports")`). No `/v1/` prefix.
- **Endpoint #10 paths:** plan says `/api/v1/linkedin/upload` + `/confirm`
  (the LinkedIn ZIP import flow). The `LinkedInImportController` upload
  + confirm are **plain ZIP-parser flows** that do NOT call the LLM
  (`grep -n LlmRouterService LinkedInImportController.java` returns
  nothing). The LLM-touching LinkedIn flow lives in `LinkedInController`
  (`/api/v1/linkedin/analyze` + `/analyses/{id}/sections/{name}/suggestions`)
  via `LinkedInAnalysisService`. The audit reclassified this row.
- **Endpoint #11 path:** plan says `/api/v1/applications/{id}/chat`. The
  actual application chat is anonymous public:
  `/api/public/jobs/{slug}/apply/chat` on `PublicApplicationController`.
  `AuthenticatedApplicationController.applyToJob` is `/api/v1/jobs/{slug}/apply`
  and does NOT call the LLM. Reclassified accordingly.
- **JobPostingAiService overload classification:** the controller calls
  the `(Long, Long, AiJobDescriptionRequest)` overload. The deprecated
  `(Long, AiJobDescriptionRequest)` overload is reachable only from
  legacy tests, but is annotated implicitly via the controller method.

---

## Rejected alternatives

### Option B — central `LlmResilienceRegistry` enum/map

A single file mapping `controllerMethodSignature → mode`. Rejected
because: (a) becomes the merge-conflict bottleneck in parallel-agent
worktree work (CLAUDE.md "Parallel Agent Strategy"); (b) doesn't carry
per-endpoint `retryAfterSeconds`; (c) drift between the registry and
the controller method is invisible at code-review time.

### Option C — annotation + ArchUnit-only enforcement

Annotation everywhere, ArchUnit test asserts coverage. Rejected because
ArchUnit lives in `src/test`; failures only surface when tests run. A
boot-time validator (Phase 1's `LlmResilienceValidator`) is symmetric
with Spec 037's gate-duplo (production vs test profile mutually
exclusive at boot) and unbypassable.

### No marker — "use code review"

Rejected because the v1.61.1 incident (2026-05-08) demonstrated that
without a written policy, two endpoints with the same root cause produce
different user experiences purely because nobody decided what the right
behavior was.

---

## FAQ

### "My controller injects `LlmRouterService` for a code path that doesn't actually call the LLM. Do I still need `@LlmResilience`?"

Yes. The boot-time validator walks the bean dependency graph, not the
call graph (call-graph analysis is fragile under Spring AOP proxies).
Add `@LlmResilience(LlmResilienceMode.BUBBLE_503, rationale = "not LLM-dependent on this method — annotated for the validator")`.
The annotation is metadata-only at zero cost.

### "Why is `JobPostingAiService.generateJobDescription` switching from BUBBLE_503 to GRACEFUL_FALLBACK?"

Because the wizard MUST complete. v1.61.1 incident: salary suggestion
(graceful) silently degraded — recruiter never noticed. Job description
(bubble) 5xx'd — recruiter abandoned the wizard. Same root cause, two
UXes. The right answer is "wizard always finishes; admin types
description manually if AI is down."

### "What if my new endpoint is neither obviously graceful nor obviously bubble?"

Default to `GRACEFUL_FALLBACK`. Brand protection > theoretical correctness.
If the response payload has no meaningful "degraded" shape, that's a sign
the endpoint should be split (one query endpoint, one mutation) rather
than picking `BUBBLE_503` by elimination.

### "Does the fallback path still bill coins?"

Plan says no — the fallback path returns a degraded DTO with no LLM
output, so no coins are spent. Phase 3 implementation: each
graceful-fallback service still calls `LlmUsageTrackingService.track(...)`
with `source=FALLBACK` and `tokensUsed=0` so dashboards stay populated;
that tracking call is observability, not billing. The billing path
(`coinWalletService.spend(...)`) only fires on the success branch.

### "What about the cold outreach message generator (Spec 036)?"

Not yet shipped. When it lands, classify per the decision rule above
(probably `BUBBLE_503` — optional draft). Add a row to this table at
that time.

---

## Change log

- **2026-05-09** — initial DRAFT covering the 11 existing AI endpoints
  per Spec 038 Phase 2 audit. Pending Fernando signoff.
