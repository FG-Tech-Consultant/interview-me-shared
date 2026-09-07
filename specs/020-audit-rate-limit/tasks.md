# Tasks: Public API Audit Log + Rate Limiting

**Feature ID:** 020
**Created:** 2026-05-06
**Spec:** `specs/020-audit-rate-limit/spec.md`
**Plan:** `specs/020-audit-rate-limit/plan.md`
**Target wave:** Wave 28 (post Wave 26 + Wave 27)
**Estimated wall-clock:** ~4 working days

---

## Conventions

- **Complexity:** **S** (≤2h), **M** (2-6h), **L** (6h+)
- **`[parallel]`** = can run concurrently with other tasks in the same phase
- All paths absolute under `/var/opt/workspaces/interviewme/src/...`
- Backend module = `backend/`, bootstrap module = `sboot/`, e2e = sibling project `interview-me-test-prj/`
- Liquibase timestamp prefix: replace `YYYYMMDDHHMMSS` placeholders with current `date +"%Y%m%d%H%M%S"` at task time, three filenames must be 1s apart for ordering

---

## Phase 0 — Foundation (parallel-safe; total ≈3h)

#### TASK-1 [parallel] — Add Bucket4j dependency
- **Files:** `backend/build.gradle.kts`
- **Complexity:** S
- **Dependencies:** none
- **Description:** Add `implementation("com.bucket4j:bucket4j-core:8.10.1")` to the `dependencies { }` block of `backend/build.gradle.kts`. Verify via `./gradlew :backend:dependencies --configuration runtimeClasspath | grep bucket4j` after bump. Verify the exact current 8.x version via Context7 (`mcp__plugin_context7_context7__query-docs` with library `bucket4j`) before pinning.

#### TASK-2 [parallel] — `QueryStringRedactor` static utility
- **Files:** `backend/src/main/java/com/interviewme/audit/QueryStringRedactor.java`
- **Complexity:** S
- **Dependencies:** none
- **Description:** Static `redact(String queryString)` method. Hard-coded redact-key list: `access_token`, `code`, `refresh_token`, `client_secret`, `client_assertion`, `id_token`, `password`, `secret`. Splits on `&`, splits each pair on `=`, replaces value of any redact-key with `***REDACTED***`, rejoins. Handles URL-encoded keys. Returns input unchanged when null/empty. Idempotent.

#### TASK-3 [parallel] — `AuditAsyncConfig` bean
- **Files:** `sboot/src/main/java/com/interviewme/config/AuditAsyncConfig.java` (new) OR extend existing `AsyncConfig.java` if present
- **Complexity:** S
- **Dependencies:** none
- **Description:** `@Configuration` class. Define a `@Bean("auditExecutor") ThreadPoolTaskExecutor` with `corePoolSize=2`, `maxPoolSize=4`, `queueCapacity=500`, `threadNamePrefix="audit-"`, `rejectedExecutionHandler` = custom impl that logs WARN with MDC tag `auditDropped=true` and increments a Micrometer `Counter("audit_dropped_total")`. `setWaitForTasksToCompleteOnShutdown(true)`, `setAwaitTerminationSeconds(10)`. Verify `@EnableAsync` is already on a config class (Wave 12 added it); if not, add it here.

#### TASK-4 [parallel] — `application.yml` config keys
- **Files:** `sboot/src/main/resources/application.yml`
- **Complexity:** S
- **Dependencies:** none
- **Description:** Add under `interviewme:`:
  ```yaml
  ratelimit:
    free-rpm: 60
    paid-rpm: 600
    free-burst: 1
    paid-burst: 10
    cache-ttl-minutes: 5
  audit:
    retention-days: 90
    executor:
      queue-size: 500
      max-pool: 4
  ```
  Also add to DEV-overrides if a dev profile section exists (`application-dev.yml`).

---

## Phase 1 — Audit backend (depends on P0; total ≈10h)

#### TASK-5 — Liquibase changeset: `oauth2_audit_log` table
- **Files:** `sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-create-oauth2-audit-log.xml`
- **Complexity:** S
- **Dependencies:** none (P1 entry point)
- **Description:** Create the `oauth2_audit_log` table per spec §Surface area + plan §Liquibase. 4 indexes. Rollback `<dropTable>`. Add include in `db.changelog-master.yaml`.

#### TASK-6 — `OAuth2AuditEntry` JPA entity
- **Files:** `backend/src/main/java/com/interviewme/audit/OAuth2AuditEntry.java`
- **Complexity:** S
- **Dependencies:** TASK-5
- **Description:** `@Entity @Table(name = "oauth2_audit_log")`. Fields mirror table columns; `id` `@GeneratedValue(IDENTITY)`. Lombok `@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor`. Use `OffsetDateTime` for `auditedAt`, `InetAddress` or `String` for `requestIp` (use Hibernate `@Type` for `INET` if the project has a custom converter, else `String` mapped to `inet` via `@JdbcTypeCode(SqlTypes.INET)`).

#### TASK-7 [parallel after TASK-6] — `OAuth2AuditEntryRepository`
- **Files:** `backend/src/main/java/com/interviewme/audit/OAuth2AuditEntryRepository.java`
- **Complexity:** S
- **Dependencies:** TASK-6
- **Description:** `extends JpaRepository<OAuth2AuditEntry, Long>`. Methods:
  - `Page<OAuth2AuditEntry> findForTenant(@Param("tenantId") Long tenantId, @Param("from") OffsetDateTime from, ..., Pageable pageable)` via `@Query` with all optional filters using `:param IS NULL OR column = :param` pattern.
  - `@Modifying @Query("DELETE FROM OAuth2AuditEntry a WHERE a.auditedAt < :cutoff AND a.tenantId IN (SELECT c.tenantId FROM ApiRateLimitConfig c WHERE c.auditRetentionDays = :days)") int deleteOlderThan(...)` — used by purge scheduler.

#### TASK-8 [parallel after TASK-6] — `OAuth2AuditService`
- **Files:** `backend/src/main/java/com/interviewme/audit/OAuth2AuditService.java`
- **Complexity:** M
- **Dependencies:** TASK-6, TASK-7, TASK-3
- **Description:** `@Service`. Methods:
  - `@Async("auditExecutor") public void writeAsync(OAuth2AuditEntry entry)` — wraps `entryRepo.save(entry)` in try/catch, logs WARN on failure with `auditWriteFailed=true` MDC tag, increments `audit_dropped_total`. On success increment `audit_written_total`.
  - `@Transactional(readOnly = true) public Page<OAuth2AuditEntry> findForTenant(Long tenantId, AuditFilter filter, Pageable pageable)` — pure delegate to repo.
- Inject `MeterRegistry` for counters.

#### TASK-9 — `OAuth2AuditFilter`
- **Files:** `backend/src/main/java/com/interviewme/audit/OAuth2AuditFilter.java`
- **Complexity:** M
- **Dependencies:** TASK-2, TASK-8
- **Description:** Extends `OncePerRequestFilter`. In `doFilterInternal`:
  1. Capture `start = System.currentTimeMillis()`
  2. Generate or read `requestId` (header `X-Request-Id` or new `UUID.randomUUID()`); set as response header.
  3. Wrap response in `ContentCachingResponseWrapper` to capture `bytes_out`.
  4. `chain.doFilter(req, wrappedResp)`.
  5. After: read `Authentication` from `SecurityContextHolder`. Extract `Jwt` → `tenant_id`, `user_id`, `client_id`, `scope_used` (first-listed scope). For unauth public paths (`/companies/{slug}`), client_id/user_id null, tenant_id from public-resource lookup if present else `0L`-sentinel + skip insert (don't audit unauth public reads to avoid noise).
  6. Read response status, redact query string via `QueryStringRedactor`, build `OAuth2AuditEntry`, call `auditService.writeAsync(entry)`.
  7. Copy cached body back to real response (`wrappedResp.copyBodyToResponse()`).
- Annotate `@Component`. Constructor inject `OAuth2AuditService` and `OAuth2RegisteredClientRepository` (for `audit_redact_query` lookup).

#### TASK-10 — `AuditPurgeScheduler`
- **Files:** `backend/src/main/java/com/interviewme/audit/AuditPurgeScheduler.java`
- **Complexity:** S
- **Dependencies:** TASK-7, TASK-13 (`ApiRateLimitConfig` entity for join)
- **Description:** `@Component`. `@Scheduled(cron = "0 0 4 * * *", zone = "UTC") @Transactional public void purge()`. Single SQL: `DELETE FROM oauth2_audit_log a USING api_rate_limit_config c WHERE a.tenant_id = c.tenant_id AND a.audited_at < (now() - (c.audit_retention_days || ' days')::interval)`. Implement via `@Modifying` `@Query(nativeQuery=true)` on `OAuth2AuditEntryRepository`. Log `INFO` with deleted-row count + duration. Mirror style of `JwkRotationScheduler` from Wave 22.

#### TASK-11 — `AuditQueryService`
- **Files:** `backend/src/main/java/com/interviewme/audit/AuditQueryService.java`
- **Complexity:** S
- **Dependencies:** TASK-7
- **Description:** Thin service wrapper. `@Transactional(readOnly=true) public Page<OAuth2AuditEntryDto> findForTenantClaim(Jwt jwt, AuditFilter filter, Pageable pageable)`. Reads `tenant_id` from `jwt.getClaim("tenant_id")` — only source of truth. Calls `auditEntryRepo.findForTenant(...)`. Maps entity → DTO (mirrors columns; redacts query_string at read time too as defense in depth).

#### TASK-12 — `AuditController`
- **Files:** `backend/src/main/java/com/interviewme/controller/AuditController.java`
- **Complexity:** S
- **Dependencies:** TASK-11
- **Description:** `@RestController @RequestMapping("/api/public/v1/audit")`. Single `@GetMapping` method:
  ```java
  @PreAuthorize("hasAuthority('SCOPE_audit:read')")
  @Transactional(readOnly = true)
  public PageResponse<OAuth2AuditEntryDto> getAudit(
      @AuthenticationPrincipal Jwt jwt,
      AuditFilter filter, // request-param-bound
      @PageableDefault(size=50) Pageable pageable) { ... }
  ```
  Validate `pageable.getPageSize() <= 200` else 400 with RFC 7807. Wrap in standard `PageResponse` shape `{rows, page, size, totalElements, totalPages}`.

---

## Phase 2 — Rate-limit backend (parallel with Phase 1; depends on P0; total ≈8h)

#### TASK-13 — Liquibase changeset: `api_rate_limit_config` table + seed
- **Files:** `sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-create-api-rate-limit-config.xml`
- **Complexity:** S
- **Dependencies:** none
- **Description:** Per plan §Liquibase. Includes the `<sql>` seed for existing tenants. Add include in `db.changelog-master.yaml` directly after TASK-5's file.

#### TASK-14 — `ApiRateLimitConfig` entity + repo
- **Files:** `backend/src/main/java/com/interviewme/ratelimit/ApiRateLimitConfig.java`, `ApiRateLimitConfigRepository.java`
- **Complexity:** S
- **Dependencies:** TASK-13
- **Description:** Entity with `@Id Long tenantId`. Fields per table. Repo `extends JpaRepository<ApiRateLimitConfig, Long>` with `Optional<ApiRateLimitConfig> findByTenantId(Long)` and `default ApiRateLimitConfig getOrCreateDefault(Long tenantId)` that does idempotent insert (`INSERT ... ON CONFLICT DO NOTHING` via native `@Modifying @Query`).

#### TASK-15 — `ApiRateLimitConfigService`
- **Files:** `backend/src/main/java/com/interviewme/ratelimit/ApiRateLimitConfigService.java`, `RateLimitConfigChangedEvent.java`
- **Complexity:** S
- **Dependencies:** TASK-14
- **Description:** Service: `getOrCreate(tenantId)`, `update(tenantId, ApiRateLimitConfigUpdateRequest req, Long updatedByUserId)`. On `update`, save row then `applicationEventPublisher.publishEvent(new RateLimitConfigChangedEvent(tenantId))`. Event is a Java `record(Long tenantId)`.

#### TASK-16 — `RateLimitBucketResolver`
- **Files:** `backend/src/main/java/com/interviewme/ratelimit/RateLimitBucketResolver.java`
- **Complexity:** M
- **Dependencies:** TASK-15, TASK-1 (Bucket4j)
- **Description:**
  - Caffeine `Cache<String, Bucket>` with TTL = `interviewme.ratelimit.cache-ttl-minutes` (5min default).
  - Public methods: `Bucket forToken(Long tenantId, String jti)`, `Bucket forTenant(Long tenantId)`, `Bucket forIp(Long tenantId, String ip)`. Each builds the bucket from the tenant's `ApiRateLimitConfig`:
    ```java
    Bandwidth.classic(rpm, Refill.intervally(rpm, Duration.ofMinutes(1)))
    ```
  - `@EventListener(RateLimitConfigChangedEvent.class) public void onChange(...)` — invalidates all cache keys for that tenant (iterate keys, match prefix).
  - Inject `ApiRateLimitConfigService`.

#### TASK-17 — `RateLimitFilter`
- **Files:** `backend/src/main/java/com/interviewme/ratelimit/RateLimitFilter.java`
- **Complexity:** M
- **Dependencies:** TASK-16
- **Description:** Extends `OncePerRequestFilter`. In `doFilterInternal`:
  1. Resolve tenant_id, jti from JWT (if present); ip from `X-Forwarded-For` or `req.getRemoteAddr()`.
  2. Get three buckets via resolver.
  3. Try to consume 1 from token, then tenant, then ip — short-circuit if any fails.
  4. Set headers `X-RateLimit-Limit` (per-token-rpm), `X-RateLimit-Remaining` (`bucket.getAvailableTokens()`), `X-RateLimit-Reset` (epoch seconds via `EstimationProbe`).
  5. If exhausted: write 429 with `Retry-After: <seconds>` + RFC 7807 body `{ type: ".../problems/rate-limit-exceeded", title, status: 429, detail, scope: "token"|"tenant"|"ip" }`. Increment `ratelimit_429_total{scope=}` counter. Do not call chain. Return.
  6. Else: continue chain.
  - Annotate `@Component`. Inject `MeterRegistry`.

#### TASK-18 — `ApiRateLimitAdminController`
- **Files:** `backend/src/main/java/com/interviewme/controller/admin/ApiRateLimitAdminController.java`
- **Complexity:** S
- **Dependencies:** TASK-15
- **Description:** `@RestController @RequestMapping("/api/admin/api-rate-limit") @PreAuthorize("hasRole('ADMIN')")`.
  - `GET /{tenantId}` → returns `ApiRateLimitConfig`
  - `PATCH /{tenantId}` → body `ApiRateLimitConfigUpdateRequest` (record, all-optional fields), returns updated config
  - `@Transactional(readOnly = true)` on GET, `@Transactional` on PATCH.

---

## Phase 3 — Wiring + scopes (sequential after P1+P2; total ≈2h)

#### TASK-19 — Wire filters into `publicApiSecurityFilterChain`
- **Files:** `sboot/src/main/java/com/interviewme/config/SecurityConfig.java`
- **Complexity:** S
- **Dependencies:** TASK-9, TASK-17
- **Description:** Inside the `publicApiChain` `@Bean` method (the `@Order(1)` chain that matches `/api/public/v1/**`), register the two filters via `.addFilterAfter(rateLimitFilter, OAuth2TenantContextFilter.class).addFilterAfter(oauth2AuditFilter, RateLimitFilter.class)`. Ensure the existing first-party chain (`/api/v1/**`) is untouched. Constructor-inject the two filter beans.

#### TASK-20 — Confirm `audit:read` in scope vocabulary + wire to client registration grants
- **Files:** check `backend/src/main/java/com/interviewme/oauth/...ScopeVocabulary*` (or wherever the scope catalog lives — see spec 015 §Scopes Design); update `ClientRegistrationService` to allow `audit:read` only when caller has `ROLE_ADMIN` (per spec)
- **Complexity:** S
- **Dependencies:** TASK-19
- **Description:** Audit `audit:read` is in the scope vocabulary (it's listed in spec 015 catalog). Verify it's enforceable at registration. Add a guard: when `COMPANY_ADMIN` (not platform admin) tries to register a client with `audit:read` in scopes, reject with 403 + RFC 7807 `insufficient_privilege_to_grant_scope`. Platform `ROLE_ADMIN` is allowed. Reuse whatever pattern `companies:admin` uses today (per spec 015 — same constraint).

---

## Phase 4 — Tests (parallel with Phase 1-3; total ≈8h)

#### TASK-21 [parallel] — `QueryStringRedactorTest`
- **Files:** `backend/src/test/java/com/interviewme/audit/QueryStringRedactorTest.java`
- **Complexity:** S
- **Dependencies:** TASK-2
- **Description:** Unit test. Cases: each redact key with non-empty value; URL-encoded values; empty/null input; non-redact keys passthrough; multiple redact keys in same string; case sensitivity (decide: case-insensitive — document).

#### TASK-22 [parallel] — `OAuth2AuditServiceTest`
- **Files:** `backend/src/test/java/com/interviewme/audit/OAuth2AuditServiceTest.java`
- **Complexity:** S
- **Dependencies:** TASK-8
- **Description:** Mock-based unit test. Verify `writeAsync` happy path saves entry + increments `audit_written_total`. Verify exception path increments `audit_dropped_total` + WARN log (use `slf4j-test` or capture appender).

#### TASK-23 [parallel] — `RateLimitBucketResolverTest`
- **Files:** `backend/src/test/java/com/interviewme/ratelimit/RateLimitBucketResolverTest.java`
- **Complexity:** S
- **Dependencies:** TASK-16
- **Description:** Verify cache populates on first call; second call returns same instance; `RateLimitConfigChangedEvent` invalidates the cache; bucket built with correct RPM matches config.

#### TASK-24 [parallel] — `OAuth2AuditFilterIntegrationTest`
- **Files:** `backend/src/test/java/com/interviewme/audit/OAuth2AuditFilterIntegrationTest.java`
- **Complexity:** M
- **Dependencies:** TASK-9, TASK-19
- **Description:** `@SpringBootTest @AutoConfigureMockMvc` with Testcontainers Postgres. Generate token with `jobs:read` scope. Hit `/api/public/v1/jobs`. Wait up to 1s. Query `oauth2_audit_log`; assert exactly 1 row with matching `request_path`, `status_code`, non-null `request_id`. Verify redaction by passing `?access_token=secret123` in query — assert `query_string` shows `access_token=***REDACTED***`.

#### TASK-25 [parallel] — `RateLimitFilterIntegrationTest`
- **Files:** `backend/src/test/java/com/interviewme/ratelimit/RateLimitFilterIntegrationTest.java`
- **Complexity:** M
- **Dependencies:** TASK-17, TASK-19
- **Description:** Tenant config seeded with `per_token_rpm=5` (faster test). Hit endpoint 5 times → all 200. Hit 6th → 429 + `Retry-After` header present + RFC 7807 body. Assert `X-RateLimit-Remaining: 0` on the 5th 200. Assert `X-RateLimit-Reset` is a future epoch second.

#### TASK-26 [parallel] — `AuditControllerTest`
- **Files:** `backend/src/test/java/com/interviewme/controller/AuditControllerTest.java`
- **Complexity:** M
- **Dependencies:** TASK-12
- **Description:** `@SpringBootTest`. Cases:
  - No token → 401
  - Token without `audit:read` → 403
  - Token with `audit:read`, tenant A → returns only tenant A rows (seed rows for A and B; verify B's are absent)
  - Filter by `?path=`, `?status=`, `?from=`, `?to=` → narrow correctly
  - `?size=300` → 400

#### TASK-27 [parallel] — `AuditPurgeSchedulerTest`
- **Files:** `backend/src/test/java/com/interviewme/audit/AuditPurgeSchedulerTest.java`
- **Complexity:** S
- **Dependencies:** TASK-10
- **Description:** Seed: 10 rows older than 90 days for tenant T1 (default retention), 5 within window. Trigger `purge()` manually. Assert old rows gone, new rows kept. Then test override: tenant T2 with `audit_retention_days=30`, seed rows 60 days old → also purged on next run.

#### TASK-28 [parallel] — `ApiRateLimitAdminControllerTest`
- **Files:** `backend/src/test/java/com/interviewme/controller/admin/ApiRateLimitAdminControllerTest.java`
- **Complexity:** S
- **Dependencies:** TASK-18
- **Description:** Non-admin → 403; admin GET → 200 with current config; admin PATCH `{per_token_rpm: 10}` → 200, then GET returns 10. Verify within the same test that subsequent rate-limit filter calls observe the new limit (event-driven invalidation).

#### TASK-29 [parallel] — E2E spec
- **Files:** `interview-me-test-prj/e2e/src/tests/oauth/audit-and-rate-limit.spec.ts`
- **Complexity:** M
- **Dependencies:** TASK-19 deployed to DEV
- **Description:** Per plan §Test strategy E2E. Acquire token via `/oauth2/token` client_credentials. Burst `/api/public/v1/jobs`. Assert headers + 429 emergence. Acquire `audit:read` token (separate client or extended scopes); query `/audit?path=/api/public/v1/jobs&size=200`; assert N+ rows. Cross-tenant 403 case. Use `request.expect(429).toHaveHeader('Retry-After')` shape.

---

## Phase 5 — Deploy (sequential; total ≈3h)

#### TASK-30 — Version bump
- **Files:** `gradle.properties`, `frontend/package.json`
- **Complexity:** S
- **Dependencies:** TASK-1 to TASK-29
- **Description:** Bump version: `appVersion=1.46.0` (MINOR — net-new feature; PROD currently on 1.43.1, Wave 26 ships 1.44.x and Wave 27 ships 1.45.x; Wave 28 lands at 1.46.0). Update both files atomically.

#### TASK-31 — Build Docker image
- **Files:** —
- **Complexity:** S
- **Dependencies:** TASK-30
- **Description:** Run `cd /var/opt/workspaces/interviewme/src && bash buildImage.sh`. Verify build succeeds (no test failures, image tagged `1.46.0`).

#### TASK-32 — Deploy DEV + smoke
- **Files:** —
- **Complexity:** S
- **Dependencies:** TASK-31
- **Description:** `cd others/docker && docker compose up -d`. Wait for app health endpoint. Run `npm test` (or `npx playwright test audit-and-rate-limit` from the test project) against DEV. Verify the audit table has rows. Verify rate-limit headers present on a manual `curl`. Bake 24h before PROD per rollout plan.

#### TASK-33 — Ask permission for PROD deploy
- **Files:** —
- **Complexity:** S
- **Dependencies:** TASK-32 + 24h DEV bake
- **Description:** Ask Fernando explicitly per CLAUDE.md step 6. Only proceed to TASK-34 on approval.

#### TASK-34 — Deploy PROD
- **Files:** —
- **Complexity:** S
- **Dependencies:** TASK-33 (approval)
- **Description:** `cd /var/opt/workspaces/interviewme/src && docker compose up -d`. Verify health. Watch logs for first 30 min for any unexpected `audit_dropped_total` spike or 5xx.

#### TASK-35 — Commit + push
- **Files:** all changes from this wave
- **Complexity:** S
- **Dependencies:** TASK-32 (post-DEV-deploy as standard practice)
- **Description:** Standard Conventional commit. Suggested message:
  ```
  feat(api): add OAuth2 audit log + Bucket4j rate limiting (Wave 28, v1.46.0)

  - oauth2_audit_log table with async writes via @Async executor
  - api_rate_limit_config table; per-tenant tier with admin runtime tune
  - RateLimitFilter (Bucket4j 8.x in-memory) + OAuth2AuditFilter on publicApiChain
  - GET /api/public/v1/audit (audit:read scope), tenant-claim-gated
  - GET/PATCH /api/admin/api-rate-limit/{tenantId} (ROLE_ADMIN)
  - 90-day retention via daily 04:00 UTC AuditPurgeScheduler
  - Query-string redaction for token-bearing params
  - Spec/plan/tasks at specs/020-audit-rate-limit/
  ```

#### TASK-36 — Post-deploy doc update
- **Files:** `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md`
- **Complexity:** S
- **Dependencies:** TASK-34
- **Description:** Mark Phase 6 as **Shipped (Wave 28, v1.46.0, 2026-MM-DD)** in the roadmap header. Link to spec 020. (Touch-only edit; nothing else changes in that file.)

---

## Task summary

| Phase | Tasks | Wall-clock |
|---|---|---|
| 0 — Foundation | 4 (1, 2, 3, 4) | ~3h, all parallel |
| 1 — Audit backend | 8 (5, 6, 7, 8, 9, 10, 11, 12) | ~10h, mixed parallel |
| 2 — Rate-limit backend | 6 (13, 14, 15, 16, 17, 18) | ~8h, mixed parallel; concurrent with P1 |
| 3 — Wiring + scopes | 2 (19, 20) | ~2h, sequential |
| 4 — Tests | 9 (21-29) | ~8h, all parallel; can start as P1/P2 lands |
| 5 — Deploy | 7 (30-36) | ~3h sequential + 24h DEV bake |
| **Total** | **36 tasks** | **≈4 working days + 24h DEV bake before PROD** |

---

## Dependency graph (high-level)

```
P0 (1,2,3,4) ──┬──> P1 (5 → 6 → 7,8 → 9,10,11,12)
                │
                └──> P2 (13 → 14 → 15 → 16,17,18)
                                                  │
                                                  ▼
                                P3 (19 → 20) ────────┐
                                                     │
P4 (21-29) parallel, gated on relevant P1/P2 task ──┤
                                                     ▼
                                          P5 (30 → 31 → 32 → 33 → 34 → 35 → 36)
```
