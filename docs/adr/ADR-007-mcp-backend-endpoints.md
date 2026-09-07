# ADR-007: Backend Public API extensions for MCP Catalog v0.1

**Spec:** [`specs/031-mcp-catalog-v01/spec.md`](../../specs/031-mcp-catalog-v01/spec.md), [`plan.md`](../../specs/031-mcp-catalog-v01/plan.md)
**Status:** Proposed
**Decision date:** 2026-05-06
**Deciders:** Architect agent + Fernando
**Related:** ADR-001/002 (graph DB), Wave 015 (Public API OAuth2), Wave 020 (audit/rate-limit), Wave 029 (Reverse Fit Score, candidate→job direction), Wave 022 (OAuth2 scopes), Wave 024 (BYOK)

---

## Context

MCP Catalog v0.1 (Wedge 3, agent-native) ships 10 tools that delegate to `/api/public/v1/*`. The MCP server holds no business logic — every tool is a thin OAuth2-bearer pass-through. Today `PublicApiController` exposes 12 mappings; **7 endpoints required by the v0.1 catalog do not exist**. The MCP plan calls these out as `BE-DEP-1..7` and explicitly defers them to a separate wave.

This ADR is the contract sketch + sequencing plan for those 7 endpoints. It does not implement them. It locks two product calls that must not drift while the spec is in flight:

1. `score_candidate_for_job` is a **new endpoint** for an external-agent audience, not a reuse of Wave 029 `/api/v1/jobs/{id}/reverse-fit-score`. Wave 029 is the *candidate→job* transparency score (deterministic, computed on read, anti-Gupy positioning). The MCP tool needs a *single-candidate-vs-single-job* fit score with a different audience (external orchestrator agent), different signature (caller-provided `candidate_id`), and different surfaced fields (`matchedSkills`, `missingSkills`, `recommendation` enum). Conflating the two would couple the agent surface to an internal positioning lever and break either one when the other evolves.
2. **MCP coin costs are locked at:** `reveal=10`, `interview=2`, `score=1`. These are the defaults the MCP tool descriptions advertise to external agents and must be enforceable from a single config source.

---

## Constraints (immovable)

- **AGENTS.md / Constitution Principle 4 — Multi-tenant isolation.** Every new endpoint must derive `tenantId` from `OAuth2Principal.from(token).tenantId()`, never from the request body.
- **Constitution Principle 9 — Coin-based monetization.** Chargeable tools (`reveal`, `interview`, `score`) MUST debit via `CoinWalletService.spend(...)` and return a 402 with `walletBalanceAfter` semantics on insufficient balance. No client-side gating.
- **Constitution Principle 10 — Modularity.** Reuse `PublicApiController` + `PublicApiService`. Do not spawn a parallel controller. Each new method ≤ 30 LOC in the controller (delegate to service).
- **AGENTS.md Liquibase rules.** Any DB changes use timestamped Liquibase changesets with `<rollback>`. We expect zero new tables for these 7 endpoints; only enum extensions to `RefType` (additive — backwards compatible).
- **Wave 020 audit log.** Any state-changing endpoint (`submit_application`, `score_candidate_for_job` via debit, `interview_candidate` via debit) MUST emit an audit row with `client_id`, `tenant_id`, `scopes`, `tool_name`.
- **Wave 022 OAuth2 scopes.** No new scopes invented in this ADR. Reuse `candidates:search`, `candidates:read`, `jobs:read`, `applications:read`, `applications:write`. Composite scope checks (e.g., score requires `jobs:read` AND `candidates:read`) handled via `@PreAuthorize("hasAuthority(...) and hasAuthority(...)")`.
- **Wave 024 BYOK.** `interview_candidate` is the only RAG-bearing endpoint here. It MUST honor the tenant's BYOK provider selection at the LLM-call site — no MCP-specific bypass.

---

## Options considered

### Option A — Extend `PublicApiController` in place; add 7 mappings; coin costs in `application.yml` via existing `BillingProperties.costs`
- Summary: Drop all 7 mappings into the existing `PublicApiController`. Add three new entries to `RefType` (`CANDIDATE_REVEAL` already covers reveal — maps to `CONTACT_REVEAL`? — see "What this does NOT decide"). Locked costs live in `application.yml` under `billing.costs.{candidate_reveal,candidate_interview,candidate_score}`, surfaced via the existing `Map<String, Integer> costs` on `BillingProperties` and consumed by `CoinWalletService`.
- Pros: Zero new infra. One PR per endpoint cluster. Costs are environment-overridable (DEV vs PROD pricing experiments without code change). MCP tool descriptions can fetch costs at runtime via existing `GET /api/v1/billing/feature-costs`.
- Cons: `PublicApiController` grows to ~19 mappings — approaches the threshold where splitting into a `PublicApiJobController` / `PublicApiCandidateController` becomes warranted (defer that split to a follow-up).
- Reversal cost: **1 sprint** for endpoint shape; **never** for path/scope contract once external agents consume it.

### Option B — New `PublicApiMcpController` with `/api/public/v1/mcp/...` namespace
- Summary: Carve out a separate URL prefix for MCP-specific endpoints. Coin costs live in a new `McpToolCost` enum + DB table.
- Pros: Cleaner separation of "agent surface" vs "general public API". Easier to deprecate v0.1 catalog without touching general public API.
- Cons: Violates the spec's explicit framing ("MCP server is a thin adapter, every tool is a single HTTP call to an existing public API endpoint"). Forks the agent surface from the human-developer surface — agent builders and dev integrators end up with two non-overlapping API trees. New cost table = new migration + new admin UI to edit. Reversal cost is high because the namespace is in published Smithery descriptions.
- Reversal cost: **1 quarter** (have to migrate Smithery package + external consumers).

### Option C — Hybrid: extend `/api/public/v1/*` for read endpoints, but POST writes go to `/api/public/v1/mcp/*` for clearer audit
- Summary: Mixed surface. Reads (5 endpoints) extend the existing controller; writes (2 endpoints — score, submit_application) go to an MCP-namespaced path for explicit audit-log filtering.
- Pros: Best-of-both for ops dashboards (filter audit log by URL prefix).
- Cons: Two URL conventions agents must learn. Audit log already carries `client_id` and `tool_name` — we don't need URL-prefix carving to filter it.
- Reversal cost: **1 quarter**.

---

## Decision

**We pick Option A.** Extend `PublicApiController` with 7 new mappings; lock the three chargeable costs in `application.yml` under existing `billing.costs.*`; add `RefType` enum entries for `CANDIDATE_INTERVIEW`, `CANDIDATE_SCORE`, `APPLICATION_SUBMIT`. Reuse `CONTACT_REVEAL` for `get_candidate` (already shipped Wave 7). `score_candidate_for_job` is a **new code path**, not a delegation to `ReverseFitScoreService` from Wave 029.

### Endpoint contracts (sketch — not implementation)

| # | Method + path | Path/query/body | Response | Scope | Coin cost | RefType |
|---|---------------|-----------------|----------|-------|-----------|---------|
| **EP-1** | `GET /api/public/v1/candidates/search` (extend existing) | `?role=&seniority=&location=&skills=&page=&size=` | `PageResponse<PublicApiCandidateResponse>` (masked, existing DTO) | `candidates:search` | 0 | — |
| **EP-2** | `GET /api/public/v1/jobs/by-slug/{slug}` (NEW) | `slug` path | `PublicApiJobResponse` + new `fitScoreBreakdown` field | `jobs:read` | 0 | — |
| **EP-3** | `POST /api/public/v1/jobs/{jobId}/score-candidate/{candidateId}` (NEW) | `jobId`, `candidateId` path; empty body | `{ score: int 0-100, reasoning: string, matchedSkills: string[], missingSkills: string[], recommendation: enum, walletBalanceAfter: int }` | `jobs:read` AND `candidates:read` | **1** | `CANDIDATE_SCORE` |
| **EP-4** | `POST /api/public/v1/candidates/{id}/interview` (NEW) | `id` path; body `{ question: string }` | `{ answer: string, citations: [{ contentType, snippet }], coinsDebited: int, walletBalanceAfter: int }` | `candidates:read` | **2** | `CANDIDATE_INTERVIEW` |
| **EP-5** | `GET /api/public/v1/skills/taxonomy` (NEW) | `?category=` | `{ skills: [{ canonicalName, category, aliases[] }] }` | (none — public, cacheable) | 0 | — |
| **EP-6** | `POST /api/public/v1/jobs/{jobId}/applications` (NEW) | `jobId` path; body `{ candidateId: long, context: { coverLetter?: string, answers?: Record<string,string> } }` | `{ applicationId, chatSessionUrl, status, idempotent: boolean }` | `applications:write` | 0 | `APPLICATION_SUBMIT` (audit only) |
| **EP-7** | `GET /api/public/v1/candidates/{id}` (verify existing) | `id` path | `PublicApiCandidateDetailResponse` + `walletBalanceAfter` field (verify) | `candidates:read` | **10** | `CONTACT_REVEAL` (existing) |

**Coin cost defaults locked in `application.yml`:**
```yaml
billing:
  costs:
    candidate_reveal: 10
    candidate_interview: 2
    candidate_score: 1
```
Already-existing keys (`chat_message`, `linkedin_draft`, `linkedin_suggestion`) untouched. `BillingProperties.costs` (Map<String,Integer>) is the single read site; `CoinWalletService.spend()` consumes it. Tool descriptions in MCP read from `GET /api/v1/billing/feature-costs` at startup — runtime override-able without redeploying MCP.

---

## Sequencing Plan

Effort estimates assume a single backend implementer familiar with the codebase. "Tonight-safe" = no novel integration, no AI/RAG, no new domain concept — pure controller+service+DTO+test.

| Order | Endpoint | Effort | Depends on | Tonight-safe? |
|-------|----------|--------|------------|---------------|
| **1** | EP-5 `GET /skills/taxonomy` | XS (~1h) | Existing `Skill` repo | YES — pure read, no auth, no debit |
| **2** | EP-1 extend `/candidates/search` filters | S (~2h) | Existing repo; add JPA Specification or Criteria query for AND-combined filters | YES — single repository method + new query params |
| **3** | EP-2 `GET /jobs/by-slug/{slug}` | S (~2h) | `JobPosting.slug` already exists; reuse `PublicJobController` lookup logic | YES — mirrors existing `GET /jobs/{id}` |
| **4** | EP-7 verify+amend `GET /candidates/{id}` | S (~2h) | CoinWallet, RefType `CONTACT_REVEAL` (shipped Wave 7) | YES if `walletBalanceAfter` field already returned; otherwise add DTO field |
| **5** | EP-6 `POST /jobs/{jobId}/applications` | M (~4h) | Existing `Application` entity; idempotency via `(job_id, candidate_id)` unique constraint check; audit log row | NO — needs idempotency + audit + initial chat session URL generation; defer to a planned wave |
| **6** | EP-3 `POST /score-candidate/{cid}` | M (~6h) | New scoring service distinct from `ReverseFitScoreService`; DB-backed 5-min idempotency cache (or in-memory `Caffeine`); coin debit | NO — net-new service + caching + cost debit; explicit ADR-locked product call (do not let it drift to "just call ReverseFitScore") |
| **7** | EP-4 `POST /candidates/{id}/interview` | L (~8h) | RAG pipeline + LangChain4j + BYOK (Wave 024); coin debit; citation extraction | NO — RAG path is a separate spec, requires BYOK validation, Wave 024 dependency |

**Recommended tonight scope:** EP-5 → EP-1 → EP-2 → EP-7. These four are read-only or well-trodden patterns, unblock 5 of the 10 MCP tools (`get_skill_taxonomy`, `search_candidates`, `get_job`, `list_open_jobs` already exists, `get_candidate`), and let MCP Phase 1 ship integration tests against DEV without skips.

**Defer to dedicated waves:** EP-6 (write + audit), EP-3 (new scoring service — must not collide with Wave 029), EP-4 (RAG + BYOK).

---

## Cross-cutting concerns

- **Wave 020 (audit log).** EP-3, EP-4, EP-6 MUST write `audit_log` rows with `(tenant_id, client_id, scopes, tool_name=<mcp tool>, http_status, latency_ms)`. Confirm the audit infra is invocable from `PublicApiController` via existing `@AuditLog` aspect or explicit `auditLogService.record(...)` call — verify before EP-6 implementation.
- **Wave 022 (OAuth2 scopes).** EP-3 needs composite scope. Verify `@PreAuthorize("hasAuthority('SCOPE_jobs:read') and hasAuthority('SCOPE_candidates:read')")` is supported by current Spring Security config (it is, by default — but flag if a custom `SecurityExpressionRoot` overrides).
- **Wave 024 (BYOK).** EP-4 alone is BYOK-affected. Tenant's BYOK config is resolved inside `LlmService` per call — no MCP-side change needed. ADR-024 governs the LLM provider resolution; EP-4 is just another caller.
- **Wave 029 (Reverse Fit Score).** EP-3 is **not** Wave 029. Wave 029 endpoint is `/api/v1/jobs/{id}/reverse-fit-score` (no candidateId in path — score is *of the job's transparency*, not a candidate match). EP-3 is `/api/public/v1/jobs/{jobId}/score-candidate/{candidateId}`. Different audience (external agent), different scope (composite OAuth2), different math (skills overlap + recommendation enum), different cost (1 coin). Implement as `ExternalCandidateMatchService` to keep the boundary visible.
- **RefType enum extension.** Adding `CANDIDATE_INTERVIEW`, `CANDIDATE_SCORE`, `APPLICATION_SUBMIT` to `RefType` is additive and backwards-compatible — DB column is text, no schema migration needed; only the enum source file changes. Verify no `@Enumerated(EnumType.ORDINAL)` usage on `CoinTransaction.refType` (it should be `STRING`).

---

## Consequences

- **Positive:** MCP Phase 1 unblocks within the night for 4 of 7 endpoints. External agent surface stays inside `PublicApiController` — one auth model, one rate-limit gate, one audit aspect. Coin costs become `application.yml`-tunable in DEV without redeploying MCP. The score-vs-reverse-fit-score boundary is explicit in code (separate service class), so neither feature can accidentally cannibalize the other.
- **Negative:** `PublicApiController` will hit ~19 mappings — visibly fat. Follow-up ADR will need to split it (`PublicApiJobController`, `PublicApiCandidateController`, `PublicApiSkillController`). EP-3 duplicates *some* skill-overlap math with Wave 029 — accepted cost for audience separation.
- **Neutral:** The MCP package can ship Phase 1 with 4/5 tools fully integration-tested and `score_candidate_for_job` running on `msw` mocks until EP-3 lands. That's already the contingency in the MCP plan.

---

## What this decision does NOT decide

1. **Whether `CONTACT_REVEAL` (Wave 7) and "MCP candidate reveal" (EP-7) should share one RefType or be split** (e.g., `CONTACT_REVEAL_WEB` vs `CONTACT_REVEAL_MCP`). Cheap to split later if reporting needs distinguish; punt to first quarterly billing review.
2. **EP-3 idempotency cache substrate** — Caffeine in-memory vs Redis vs new `external_candidate_score_cache` table. Re-decide when EP-3 spec is written.
3. **EP-4 RAG citation format** — `{ contentType, snippet }` per spec, but `snippet` length cap and `contentType` enum values not locked. Re-decide in EP-4 spec.
4. **`PublicApiController` split** into per-resource controllers. Out of scope for tonight; mandatory follow-up ADR before this controller exceeds ~25 mappings.
5. **Smithery-side cost display caching** — does MCP fetch `/billing/feature-costs` at every tool call or at server boot? MCP plan punts to "tool description string" — re-decide if costs become tenant-variable.

---

## Validation plan

Within 2 weeks of EP-1, EP-2, EP-5, EP-7 shipping:

- **Smoke metric:** `MCP_INTEGRATION=1 npm test` against DEV passes for `search_candidates`, `get_job`, `get_skill_taxonomy`, `get_candidate` with no `test.skip` reasons.
- **Cost sanity:** `GET /api/v1/billing/feature-costs` returns `candidate_reveal=10, candidate_interview=2, candidate_score=1` (`interview` and `score` keys present even though those endpoints don't ship tonight — config is the source of truth).
- **Audit sanity:** `audit_log` table contains rows with `tool_name='get_candidate'` and `client_id` populated for every MCP-driven reveal.
- **Reversal trigger:** If any of the 4 night-1 endpoints needs a path or scope change within 30 days post-merge, treat as architectural failure — review whether the contract sketch in this ADR was inadequate.

Within 30 days of full v0.1 catalog ship (post EP-3, EP-4, EP-6):

- **Differentiation check:** External agent feedback distinguishes `score_candidate_for_job` from anything Wave 029 surfaces. If feedback conflates the two, the audience-separation thesis is wrong and we need to revisit whether one endpoint can serve both.

---

## References

- [`specs/031-mcp-catalog-v01/spec.md`](../../specs/031-mcp-catalog-v01/spec.md) — REQ-001..REQ-010 (10 tools), REQ-011..REQ-014 (cross-cutting)
- [`specs/031-mcp-catalog-v01/plan.md`](../../specs/031-mcp-catalog-v01/plan.md) — Backend Dependencies table (BE-DEP-1..7)
- [`specs/029-reverse-fit-score/spec.md`](../../specs/029-reverse-fit-score/spec.md) — confirms different audience and direction
- [`src/backend/src/main/java/com/interviewme/controller/PublicApiController.java`](../../src/backend/src/main/java/com/interviewme/controller/PublicApiController.java) — 12 existing mappings
- [`src/billing/src/main/java/com/interviewme/billing/config/BillingProperties.java`](../../src/billing/src/main/java/com/interviewme/billing/config/BillingProperties.java) — `Map<String, Integer> costs` config home
- [`src/billing/src/main/java/com/interviewme/billing/model/RefType.java`](../../src/billing/src/main/java/com/interviewme/billing/model/RefType.java) — enum to extend
- Strategy: `/home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/strategy/2026-05-06-positioning-icp-narrative.md` § 4 (agent-native wedge), § 5.3 (10-tool table)
- [`AGENTS.md`](../../src/AGENTS.md) — multi-tenant + Liquibase rules
- [`.specify/memory/constitution.md`](../../.specify/memory/constitution.md) — Principles 4, 9, 10, 11
