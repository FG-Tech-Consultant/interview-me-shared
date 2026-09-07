# Feature Specification: Public API Audit Log + Rate Limiting

**Feature ID:** 020
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0
**Target wave:** Wave 28 (post Wave 26 Google OAuth, post Wave 27 branding)
**Roadmap source:** `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` — Phase 6 (API Audit And Rate Limiting)

---

## Overview

### Problem Statement

Waves 21 / 22 (`015-public-apis-oauth2`), Wave 25 (MCP server), and the in-flight Wave 26 (`018-google-oauth-signin`) all expose the `/api/public/v1/**` and `/oauth2/**` URL families to external clients — ATS connectors, MCP agents (Claude Desktop / Code, ChatGPT), Postman/SDK consumers, future third-party tooling. Today there is **no per-request rate limit** and **no transactional audit log** on those surfaces. Concretely:

1. **DoS exposure.** A misbehaving ATS poller, a bad Zapier zap, or a buggy MCP loop can hammer `/api/public/v1/jobs` until our single backend container saturates. The first serious integrator silently eats free-tier capacity unbounded — no cap, no signal, no defense. Once SDK gen (Phase 7-8) ships, the blast radius widens to every third-party we onboard.
2. **No request audit.** When an integration engineer says "my 12:03 PM call returned 403, why?", we have nothing structured to query. When a compliance officer asks "show me every API call this client made in the last 30 days under LGPD/GDPR right-to-access", we cannot answer. `LlmRequestAudit` covers the LLM call path, but plain CRUD on `/jobs`, `/applications`, `/profile` is invisible.
3. **No abuse forensics.** A 4xx storm from a single IP is currently invisible until someone tails container logs.

### Feature Summary

Two new servlet filters in the public API filter chain, plus the surface to read/configure both:

1. **`OAuth2AuditFilter`** — wraps every request through `/api/public/v1/**` and `/oauth2/**`, captures method/path/status/timing/client/user/tenant/IP, writes an `oauth2_audit_log` row asynchronously via `@Async`. Token-leaking query params (`access_token`, `code`, `refresh_token`, `client_secret`, `client_assertion`, `id_token`) redacted to `***REDACTED***` before persist.
2. **`RateLimitFilter`** — Bucket4j 8.x in-memory buckets keyed by `(tenant_id, token_jti, ip)`. Free tier 60 RPM (1/s burst), paid tier 600 RPM (10/s burst). Headers `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset` on every response. 429 + RFC 7807 + `Retry-After` when bucket drained.
3. **`GET /api/public/v1/audit`** — paginated, tenant-scoped, gated by `audit:read` scope (already in scope vocabulary per spec 015).
4. **`PATCH/GET /api/admin/api-rate-limit/{tenantId}`** — platform `ROLE_ADMIN` runtime-tunes a tenant's tier without restart.
5. **`AuditPurgeScheduler`** — daily 04:00 UTC cron deletes rows older than 90 days (per-tenant override allowed via `audit_retention_days` column).

This intentionally does **not** unify Wave 21's earlier `api_rate_limit_bucket` table (in spec 015 it was scaffolded as a future Redis-backed store; not actually created in DB per a check of changelogs). We replace that placeholder with the in-memory Bucket4j model now and document the Redis switchover trigger.

### Target Users

- **Integration engineers** (third-party developers building ATS / Slack / SDK clients) — debug their own failures.
- **Platform owner / billing** — bill accurately based on per-tenant request volume.
- **Compliance / security analysts** — forensics, LGPD Art. 18 right-to-access exports.
- **Tenant admins (`COMPANY_ADMIN`)** — see what their own users + clients did.
- **Free-tier integrators** — get a clear 429 instead of silent service degradation.

### Non-goals (v1)

- **No webhook for audit events.** Polling only. Webhook fan-out belongs to Phase 7.
- **No long-term archival to S3.** In-DB only; 90-day retention with daily purge. Future: S3 cold-storage job.
- **No anomaly detection / fraud alerts.** Heuristic dashboards defer to Phase 7+ observability.
- **No streaming / SSE audit feed.** Poll-only `GET /audit?from=&to=`.
- **No per-endpoint rate-limit override.** One bucket per token covers all endpoints; the existing `candidates:search = 5 tokens` cost (spec 015) is not implemented in v1 — every call costs 1 token. Defer.
- **No Redis backing yet.** In-memory Bucket4j; switchover trigger documented ("when we deploy a 2nd app replica OR a single tenant sustains >50 RPS for 10 minutes").
- **No first-party `/api/v1/**` audit.** That surface is admin-action-tracked elsewhere; broadening to full first-party audit is Wave 29+.
- **No CAPTCHAs / bot detection.** Out of scope; rate limit is the only abuse mitigation here.

---

## Constitution Compliance

- **Principle 1 (Simplicity First):** Two new filters, one new package per concern (`audit/`, `ratelimit/`), no new deploy unit. Bucket4j in-memory keeps Redis off the critical path until we genuinely need it.
- **Principle 4 / 8 (Multi-Tenant Isolation):** Every audit row carries `tenant_id` (NOT NULL); the audit query endpoint uses the same `token.tenant_id` gate locked in spec 015. Rate-limit buckets are keyed with `tenant_id` as the first dimension; no global cross-tenant bucket exists.
- **Principle 6 (Observability and Debugging):** Structured audit log = first-class observability for the public API surface. Status code, latency, error-code, request-id are all queryable. Rate-limit headers expose state to clients without scraping logs.
- **Principle 5 (AI Cost Tracking):** Already partially solved by `LlmRequestAudit` for LLM-bearing calls. This spec covers the non-LLM transactional path so the audit picture is complete.
- **Principle 7 (Security, Privacy, Credential Management):** Query-string redaction list covers token-bearing params. IP stored full per LGPD operational-security exception, with documented rationale.
- **Principle 11 (Schema Evolution):** Two new Liquibase changesets, timestamp-named, with rollbacks.
- **Principle 12 (Async Processing):** Audit writes go through `@Async` with a bounded executor; backpressure drops audits with WARN log before it ever blocks the request thread.

No conflicts with existing principles. No ADR required (Bucket4j is a library choice, not an architecture call worth an ADR — the architecture call was already made in spec 015).

---

## Personas Affected

| Persona | How they're touched |
|---|---|
| **Integration engineer** (third-party dev) | Calls `GET /audit?path=/jobs&status=403` to debug their integration. Sees `X-RateLimit-Remaining` drop and self-throttles. |
| **Platform admin** (Fernando, support) | `PATCH /api/admin/api-rate-limit/{tenantId}` to bump a paying tenant from 600 → 6000 RPM without restart. Reads any tenant's audit via internal admin UI (Wave 29 ships UI; v1 ships REST only). |
| **Compliance / security analyst** | Pulls 30-day audit export for LGPD subject-access request; cross-references IP + user-agent to investigate suspected reconnaissance. |
| **Tenant admin (`COMPANY_ADMIN`)** | Sees only their tenant's audit rows via `audit:read` scope. Cannot tune their own rate limit (only platform admin can). |
| **Free-tier integrator** | Hits 429 at request 61. Reads `Retry-After: 60`. Backs off. Survives. |

---

## User Stories

Ranked by value:

1. **(P0)** As an integration engineer debugging my ATS connector, I `GET /api/public/v1/audit?path=/jobs&from=2026-05-06T00:00Z&status=403` and see every 403 my client got today, with timestamps and error codes, so I can isolate which call my service-account misconfigured.
2. **(P0)** As a free-tier integrator, my 61st request in a rolling minute returns `429` with `Retry-After: 60` and a `RFC 7807` body, so I can implement backoff cleanly instead of guessing why my next call also fails.
3. **(P0)** As a paid-tier integrator on 600 RPM, my 601st request in a minute returns 429 with the same shape — same code path, just a higher limit.
4. **(P0)** As a platform owner, I see per-tenant request volume per day in the audit log so I can bill paid tiers accurately and detect anomalies (e.g. a tenant suddenly doing 100x volume).
5. **(P1)** As an ATS pulling jobs every 10s for one tenant from one IP, I never hit the bucket because I'm under 60 RPM — the limit is felt only by abusers, never by well-behaved clients.
6. **(P1)** As a security analyst investigating suspected reconnaissance, I find every `403` from a specific IP in the last 7 days via `?status=403&request_ip=1.2.3.4&from=...` so I can correlate.
7. **(P1)** As a tenant admin, I can see what my own users + my own OAuth2 clients did via the API — but never another tenant's rows.
8. **(P1)** As a platform owner, the audit table doesn't grow unbounded — a daily 04:00 UTC job purges rows older than `audit_retention_days` (default 90).
9. **(P2)** As a tenant subject to LGPD Article 18 right-to-access, my user can request a full export of their API activity within 30 days (the data exists; the export UI is Wave 29).
10. **(P2)** As a platform admin, I `PATCH /api/admin/api-rate-limit/{tenantId}` body `{tier:'paid', per_token_rpm: 6000}` and the new limit takes effect on the next bucket refresh (≤60s) without a deploy.

---

## Acceptance Criteria

| ID | Criterion | Maps to story |
|---|---|---|
| **AC-1** | Every successful `/api/public/v1/jobs` request inserts a row in `oauth2_audit_log` within 200ms (async; verifiable via direct DB query in integration test). | 1, 4 |
| **AC-2** | Failed requests (4xx/5xx) on the public API ALSO audit, with `status_code` and `error_code` populated where the response is RFC 7807. | 1, 6 |
| **AC-3** | The 61st request from a single token bucket within 60s returns `429` with `Retry-After: <seconds-to-refill>` header and an RFC 7807 body of `type: rate-limit-exceeded`. | 2, 3 |
| **AC-4** | Headers `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset` (epoch seconds) appear on EVERY response from `/api/public/v1/**`, including 200, 4xx, and 429. | 2, 3, 5 |
| **AC-5** | Unauthenticated request to `GET /api/public/v1/audit` returns `401`. | 1, 7 |
| **AC-6** | Authenticated request to `GET /api/public/v1/audit` without `audit:read` scope returns `403` with RFC 7807 `insufficient_scope`. | 1, 7 |
| **AC-7** | With `audit:read`, `GET /api/public/v1/audit` returns ONLY the caller's tenant rows. Forging `?tenantId=` query parameter is ignored or rejected — token's `tenant_id` claim is the only source of truth. Cross-tenant attempt → 403. | 7 |
| **AC-8** | Filtering supports `?path=`, `?status=`, `?client_id=`, `?user_id=`, `?from=`, `?to=`, `?request_ip=`. Returns `{rows, totalElements, totalPages, page, size}` with `size` default 50, max 200. | 1, 6 |
| **AC-9** | `AuditPurgeScheduler` runs daily at 04:00 UTC and deletes rows where `audited_at < now() - audit_retention_days`. Integration test seeds rows older than cutoff and verifies they are gone post-run. | 8 |
| **AC-10** | Bucket persistence is in-memory; on container restart buckets reset. Documented in spec; integration test simulates restart and verifies a fresh bucket allows `n` requests immediately. | 5 |
| **AC-11** | `PATCH /api/admin/api-rate-limit/{tenantId}` body `{tier, per_token_rpm, per_tenant_rpm, per_ip_rpm, audit_retention_days}` requires `ROLE_ADMIN`. New limit takes effect within 60s without restart (cache TTL on `RateLimitBucketResolver`). | 10 |
| **AC-12** | Query-string redaction: any param key matching the redact list (`access_token`, `code`, `refresh_token`, `client_secret`, `client_assertion`, `id_token`, `password`, `secret`) has its value replaced with `***REDACTED***` BEFORE the audit row is persisted. Verified in unit test. | (security cross-cutting) |
| **AC-13** | Async audit failure (DB unavailable, queue full) does NOT block the request response. Failure logged at `WARN` with `auditDropped=true` MDC tag. Bounded executor configured with explicit reject policy. | (resilience) |
| **AC-14** | Per-tenant `RateLimitConfig` row is auto-created on first request from a new tenant with default tier `free` (idempotent insert). Verified in integration test. | 4, 5 |
| **AC-15** | `GET /api/admin/api-rate-limit/{tenantId}` returns the current config for any tenant; ROLE_ADMIN-gated. | 10 |

---

## Surface Area

### New tables

#### `oauth2_audit_log`

| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `tenant_id` | `BIGINT NOT NULL` | indexed; FK soft (no cascade — audit survives tenant delete) |
| `client_id` | `VARCHAR(64)` | nullable for the public `GET /companies/{slug}` path; indexed |
| `user_id` | `BIGINT` | nullable for `client_credentials`; indexed |
| `http_method` | `VARCHAR(8) NOT NULL` | |
| `request_path` | `VARCHAR(256) NOT NULL` | indexed |
| `query_string` | `TEXT` | redacted before persist |
| `request_ip` | `INET` | full v4 + /48 v6 (LGPD operational-security exception documented in spec) |
| `user_agent` | `VARCHAR(256)` | |
| `status_code` | `SMALLINT NOT NULL` | indexed |
| `response_time_ms` | `INT NOT NULL` | |
| `bytes_out` | `INT` | nullable |
| `error_code` | `VARCHAR(64)` | nullable; populated from RFC 7807 `type` slug for non-2xx |
| `request_id` | `UUID NOT NULL` | mirrors `X-Request-Id` response header |
| `scope_used` | `VARCHAR(64)` | which scope authorized the call (single primary scope) |
| `audited_at` | `TIMESTAMPTZ NOT NULL DEFAULT now()` | indexed |

Indexes:
- `idx_audit_tenant_audited_at` on `(tenant_id, audited_at DESC)` — primary query path
- `idx_audit_client_audited_at` on `(client_id, audited_at DESC)` — per-client filter
- `idx_audit_status_audited_at` on `(status_code, audited_at DESC)` — error analytics
- `idx_audit_path_audited_at` on `(request_path, audited_at DESC)` — endpoint analytics

#### `api_rate_limit_config`

| Column | Type | Notes |
|---|---|---|
| `tenant_id` | `BIGINT PK` | FK to `tenant.id` |
| `tier` | `VARCHAR(16) NOT NULL DEFAULT 'free'` | enum-like: `free | paid | unlimited` |
| `per_token_rpm` | `INT NOT NULL DEFAULT 60` | |
| `per_tenant_rpm` | `INT NOT NULL DEFAULT 200` | |
| `per_ip_rpm` | `INT NOT NULL DEFAULT 300` | |
| `custom_burst` | `JSONB` | nullable; reserved for future per-endpoint overrides |
| `audit_retention_days` | `INT NOT NULL DEFAULT 90` | per-tenant override of global retention |
| `updated_at` | `TIMESTAMPTZ NOT NULL DEFAULT now()` | |
| `updated_by_user_id` | `BIGINT` | nullable for system-created defaults |

Seed: on migration, insert `(tenant_id=t.id, tier='free', defaults...)` for every existing row in `tenant`.

### Modified tables

`oauth2_registered_client` — add optional column `audit_redact_query BOOLEAN NOT NULL DEFAULT false`. When `true`, the entire `query_string` column is replaced with `***REDACTED***` regardless of param name (for clients that send sensitive query strings the platform doesn't know about — admin opt-in per client).

### New beans / classes

| Class | Module / package | Role |
|---|---|---|
| `OAuth2AuditEntry` | `backend/com.interviewme.audit` | JPA entity for `oauth2_audit_log` |
| `OAuth2AuditEntryRepository` | same | Spring Data JPA repo with paginated query method |
| `OAuth2AuditService` | same | `@Async writeAsync(OAuth2AuditEntry)` + `@Transactional(readOnly=true) findForTenant(...)` |
| `OAuth2AuditFilter` | `backend/com.interviewme.audit` | servlet `OncePerRequestFilter`, registered in publicApiChain after `OAuth2TenantContextFilter` |
| `AuditPurgeScheduler` | same | `@Scheduled` daily 04:00 UTC purge, mirrors `JwkRotationScheduler` (Wave 22) |
| `AuditQueryService` | same | service layer for `GET /audit`, owns tenant-claim gate |
| `AuditController` | `backend/com.interviewme.controller` | `GET /api/public/v1/audit`, `audit:read` scope |
| `RateLimitFilter` | `backend/com.interviewme.ratelimit` | servlet filter, runs before audit filter |
| `RateLimitBucketResolver` | same | caches Bucket4j `Bucket` per `(tenant, token, ip)` key, evicts via Caffeine TTL |
| `ApiRateLimitConfig` | same | JPA entity for `api_rate_limit_config` |
| `ApiRateLimitConfigRepository` | same | Spring Data JPA |
| `ApiRateLimitConfigService` | same | read + update + cache-invalidate on save |
| `ApiRateLimitAdminController` | `backend/com.interviewme.controller.admin` | `PATCH /api/admin/api-rate-limit/{tenantId}` |
| `QueryStringRedactor` | `backend/com.interviewme.audit` | static utility used by both `OAuth2AuditFilter` and unit tests |
| `AuditAsyncConfig` | `sboot/com.interviewme.config` | `@EnableAsync`, bounded `ThreadPoolTaskExecutor` named `auditExecutor` (queue 500, max 4 threads, reject policy: `DiscardPolicy` with WARN log via `RejectedExecutionHandler`) |

### Modified

- `sboot/.../config/SecurityConfig.java` — wire `RateLimitFilter` and `OAuth2AuditFilter` into `publicApiSecurityFilterChain` in this order: `OAuth2TenantContextFilter` → `RateLimitFilter` → `OAuth2AuditFilter` → controllers. Audit filter runs LAST so it captures the final status code (including 429s emitted by the rate-limit filter).
- `backend/build.gradle.kts` — add `com.bucket4j:bucket4j-core:8.10.1`. (Caffeine is already pulled in transitively by Spring Boot.)
- `sboot/src/main/resources/application.yml` — add `interviewme.ratelimit.{free-rpm:60, paid-rpm:600, free-burst:1, paid-burst:10}` and `interviewme.audit.{retention-days:90, executor.queue-size:500, executor.max-pool:4}`.

### Frontend

No new pages in v1. The `/admin/audit` and `/admin/api-rate-limit` UIs are Wave 29 candidates. v1 ships REST surface only.

### i18n

No new user-facing strings (admin REST + integration debug — no UI in this wave).

### E2E test cases (interview-me-test-prj)

- `e2e/src/tests/oauth/audit-and-rate-limit.spec.ts`:
  - acquire client_credentials token
  - hit `GET /api/public/v1/jobs` once → assert 200 + 3 rate-limit headers
  - hit it 60 more times rapidly → assert at least one 429 with `Retry-After`
  - call `GET /api/public/v1/audit` with `audit:read` token → assert N+ rows where `request_path=/api/public/v1/jobs`
  - cross-tenant: token A asks for tenant B's audit → 403

---

## Open Questions for Fernando

| # | Question | Lean |
|---|---|---|
| **1** | Bucket4j 8.x or 7.x? | **8.x** — latest, JCache integration ready for Redis switchover, Java 21+ baseline (we're on Java 25). |
| **2** | Redact full IP for privacy or store only /24 (v4) / /48 (v6)? | **Full v4 + /48 v6** — full IP is needed for forensics and abuse correlation; LGPD allows operational logs for security purposes (Art. 7 §1 IX). Document the rationale in spec. |
| **3** | Should audit cover `/api/v1/**` first-party paths too? | **No in v1.** That surface is admin-action-tracked elsewhere (`AuditableEntity` + `@AuditingEntityListener`). Broadening to full first-party HTTP audit is Wave 29+. |
| **4** | Audit retention — 90 days enough? | **90 days default + per-tenant override** (`api_rate_limit_config.audit_retention_days`). Some enterprise compliance may need 7 years; future S3 archival path documented as risk R-4. |
| **5** | Per-IP bucket — what about users behind corporate NAT (one IP shared by many users)? | **Accept the constraint.** Document it: corp-NAT users from same IP share an IP-bucket; the per-token bucket is the primary fence; per-IP is anti-abuse only. Bumping per_ip_rpm via admin is the escape valve. |

---

## Risks

| ID | Risk | Mitigation |
|---|---|---|
| **R-1** | Async audit write under load → executor queue saturation → audit rows dropped silently → integrators can't debug. | Bounded queue (500) + `RejectedExecutionHandler` that logs at WARN with `auditDropped=true` MDC + counter metric `audit_dropped_total` exposed via Actuator. Acceptable: lossy audit > unavailable API. Document in operations runbook. |
| **R-2** | Bucket4j in-memory → multi-replica future means each replica has its own bucket → effective rate cap = N × configured. | Documented; switchover trigger codified ("when 2nd app replica deploys, OR a single tenant sustains >50 RPS for 10 minutes, swap to bucket4j-redis"). No code change to swap — same Bucket API, different ProxyManager. |
| **R-3** | Admin audit endpoint sees per-tenant data → an admin staring at all audit logs could deduce internal usage patterns across tenants. | Admin endpoint is `tenantId`-path-scoped; there is NO global "see all tenants" admin endpoint in v1. If we ever add one, it becomes a separate `audit:platform-read` scope and is logged itself. |
| **R-4** | 90-day retention may not satisfy enterprise compliance (some need 7 years, e.g. financial sector). | Per-tenant `audit_retention_days` override (admin-tunable); future S3 cold-archive job documented as out-of-scope path. |
| **R-5** | Rate-limit Redis failure mode (post-switchover): fail-OPEN (allow all) or fail-CLOSED (deny all)? | **Fail-OPEN with prominent ERROR log + actuator alert.** Rationale: better to keep the API available with no rate limit for 5 minutes during a Redis blip than to deny 100% of integrators. Documented; ADR-deferred until Redis switchover wave. |
| **R-6** | Audit-row volume explodes on a single chatty tenant (e.g. ATS that polls every 100ms) → table grows fast → query performance degrades before 90-day purge runs. | Indexes on `(tenant_id, audited_at)` keep query bounded; per-tenant `audit_retention_days` can be lowered admin-side; future partitioning by month documented as scale path. |
| **R-7** | Query-string redaction list incomplete → token leak in audit. | Hard-coded redact list in `QueryStringRedactor`; PR review checklist item ("any new OAuth2 param? add to redact list"); per-client `audit_redact_query=true` opt-in escape valve for unknown sensitive params. |

---

## Success Metrics

- **Adoption / coverage:** within 14 days of release, `oauth2_audit_log` contains rows from ≥80% of currently-active OAuth2 clients (measured by distinct `client_id` × seen-in-last-30d).
- **Reliability:** `audit_dropped_total` < 0.1% of `audit_written_total` over any 24h window (P99 of audit success).
- **Rate-limit effectiveness:** zero incidents of "API was unresponsive" tickets attributable to a single integrator post-launch (subjective; tracked via support tag).
- **Forensics readiness:** mean-time-to-answer "show me request X by client Y at time Z" drops from ∞ (currently impossible) to < 5min via the audit endpoint.
- **No false-positive 429s:** no 429 returned to a tenant on `paid` tier doing < 600 RPM. Verified via 7-day post-launch tail of audit_log + ratelimit headers.

---

## Out of Scope (Recap)

- Webhooks for audit events
- S3 / cold-storage archival
- Anomaly / fraud detection
- SSE streaming audit feed
- Per-endpoint rate-limit overrides
- Redis-backed buckets (in-memory only)
- First-party `/api/v1/**` audit
- CAPTCHAs / bot detection
- Admin UI (`/admin/audit`, `/admin/api-rate-limit`) — REST only in v1, UI deferred to Wave 29
- Migration of `candidates:search = 5 tokens` cost model from spec 015 (every call costs 1 token in v1)

---

## References

- `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` — Phase 6 source.
- `specs/015-public-apis-oauth2/spec.md` — base contract; scope vocabulary including `audit:read`; rate-limit goalpost numbers (60/600 RPM).
- `specs/015-public-apis-oauth2/adr-002-public-api-oauth2.md` — auth posture, two-chain split, tenant claim as source of truth.
- `specs/015-public-apis-oauth2/adr-003-jwk-rotation.md` — pattern for `@Scheduled` infra cron we mirror in `AuditPurgeScheduler`.
- `backend/src/main/java/com/interviewme/aichat/...LlmRequestAudit*` — pattern this audit table is modeled after.
- `backend/src/main/java/com/interviewme/security/OAuth2TenantContextFilter.java` — filter chain neighbor; our two new filters sit just after it.
- `backend/src/main/java/com/interviewme/controller/PublicApiController.java` — surface being protected.
- AGENTS.md — multi-tenant defense in depth, transactional boundary.
- `.specify/memory/constitution.md` v2.4.0 — Principles 4, 5, 6, 7, 8, 11, 12.
- RFC 7807 (Problem Details), RFC 6585 (429 + Retry-After), Bucket4j 8.x docs.
- LGPD Lei 13.709/2018, Art. 7 §1 IX (operational security exception for IP logging) and Art. 18 (subject right to access).
