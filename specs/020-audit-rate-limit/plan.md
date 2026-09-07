# Implementation Plan: Public API Audit Log + Rate Limiting

**Feature ID:** 020
**Spec:** `specs/020-audit-rate-limit/spec.md`
**Created:** 2026-05-06
**Target wave:** Wave 28 (after Wave 26 Google OAuth & Wave 27 branding)
**Estimated effort:** 4 working days (≈32h)

---

## Approach

### Rate limiting
Bucket4j 8.x in-memory. Per tenant, we resolve a `Bucket` keyed by a composite of `(tenant_id, token_jti, ip)`. The bucket is built from the per-tenant `ApiRateLimitConfig` row using `Bandwidth.classic(rpm, Refill.intervally(rpm, Duration.ofMinutes(1)))`. We cache built `Bucket` instances in a Caffeine `Cache<String, Bucket>` with TTL 5 min — so config changes propagate without a restart (AC-11). The filter consumes 1 token per request; on `tryConsume == false` it short-circuits with a 429 + RFC 7807 + `Retry-After`.

Three buckets are checked per request in priority order: token-bucket → tenant-bucket → ip-bucket. First exhausted bucket determines the 429 reason (returned in the problem-details `scope` field per spec 015).

### Auditing
`OAuth2AuditFilter` extends Spring's `OncePerRequestFilter`. It captures the start time, lets the request flow through, then on the way out builds an `OAuth2AuditEntry` from the request + response and hands it to `OAuth2AuditService.writeAsync(entry)`. The service method is annotated `@Async("auditExecutor")` and uses a bounded `ThreadPoolTaskExecutor` (queue 500, max 4 threads, `DiscardPolicy` rejection logged at WARN).

Filter ordering inside `publicApiSecurityFilterChain`:
```
... → OAuth2TenantContextFilter → RateLimitFilter → OAuth2AuditFilter → DispatcherServlet
```
The audit filter runs last in the user-defined chain so it wraps the dispatcher and can record final status code, including 429s emitted by the rate-limit filter (the rate-limit filter writes the 429 response then `chain.doFilter` is short-circuited; the audit filter still observes it as part of the wrapping pattern).

### Audit query
`AuditController` → `AuditQueryService.findForTenant(tenantId, filter, pageable)` where `tenantId` is read from `Jwt.getClaim("tenant_id")` — never from the query string. Same defense-in-depth pattern as locked in spec 015 (`LeadsService.updateStatus`, `RecruiterContactService.contactCandidate`). Repository uses Spring Data JPA `@Query` with explicit WHERE clauses on indexed columns. Pagination via Spring `Pageable`.

### Purge
`AuditPurgeScheduler` mirrors `JwkRotationScheduler` from Wave 22:
```java
@Scheduled(cron = "0 0 4 * * *", zone = "UTC")
@Transactional
public void purgeOldAudits() {
    // For each tenant, delete where audited_at < now() - tenant.audit_retention_days
    auditRepo.deleteOldRowsBatched(); // single SQL with JOIN to api_rate_limit_config
}
```
Single batched SQL avoids tenant-by-tenant N+1; `DELETE` is logged with row-count.

### Admin runtime config
`PATCH /api/admin/api-rate-limit/{tenantId}` updates the row, then publishes a Spring `ApplicationEvent` (`RateLimitConfigChangedEvent(tenantId)`) that the `RateLimitBucketResolver` listens for and uses to invalidate that tenant's bucket cache entries. Combined with the Caffeine 5-min TTL, max staleness is 5 min on event miss; happy path is immediate.

### Defaults seeding
On Liquibase changeset for `api_rate_limit_config`, a `<sql>` block does `INSERT INTO api_rate_limit_config (tenant_id, tier, ...) SELECT t.id, 'free', ... FROM tenant t` to seed defaults for existing tenants. New tenants get auto-created on first request via `ApiRateLimitConfigService.getOrCreate(tenantId)` — idempotent insert with `ON CONFLICT DO NOTHING`.

---

## Modules touched

### New packages
- `backend/src/main/java/com/interviewme/audit/`
  - `OAuth2AuditEntry.java` (entity)
  - `OAuth2AuditEntryRepository.java`
  - `OAuth2AuditService.java`
  - `OAuth2AuditFilter.java`
  - `AuditPurgeScheduler.java`
  - `AuditQueryService.java`
  - `QueryStringRedactor.java` (static utility)
- `backend/src/main/java/com/interviewme/ratelimit/`
  - `RateLimitFilter.java`
  - `RateLimitBucketResolver.java`
  - `RateLimitConfigChangedEvent.java`
  - `ApiRateLimitConfig.java` (entity)
  - `ApiRateLimitConfigRepository.java`
  - `ApiRateLimitConfigService.java`

### New controllers
- `backend/src/main/java/com/interviewme/controller/AuditController.java`
- `backend/src/main/java/com/interviewme/controller/admin/ApiRateLimitAdminController.java`

### Modified
- `sboot/src/main/java/com/interviewme/config/SecurityConfig.java` — register both filters in `publicApiSecurityFilterChain` after `OAuth2TenantContextFilter`.
- `sboot/src/main/java/com/interviewme/config/AsyncConfig.java` — add `auditExecutor` bean (or create file if absent). `@EnableAsync` already present from Wave 12.
- `backend/build.gradle.kts` — add `implementation("com.bucket4j:bucket4j-core:8.10.1")`.
- `sboot/src/main/resources/application.yml` — `interviewme.ratelimit.*`, `interviewme.audit.*` keys.
- `sboot/src/main/resources/db/changelog/db.changelog-master.yaml` — include 2 new changeset files.

### Tests
- `backend/src/test/java/com/interviewme/audit/QueryStringRedactorTest.java`
- `backend/src/test/java/com/interviewme/audit/OAuth2AuditServiceTest.java`
- `backend/src/test/java/com/interviewme/audit/OAuth2AuditFilterIntegrationTest.java`
- `backend/src/test/java/com/interviewme/audit/AuditPurgeSchedulerTest.java`
- `backend/src/test/java/com/interviewme/controller/AuditControllerTest.java`
- `backend/src/test/java/com/interviewme/ratelimit/RateLimitBucketResolverTest.java`
- `backend/src/test/java/com/interviewme/ratelimit/RateLimitFilterIntegrationTest.java`
- `backend/src/test/java/com/interviewme/controller/admin/ApiRateLimitAdminControllerTest.java`
- `interview-me-test-prj/e2e/src/tests/oauth/audit-and-rate-limit.spec.ts`

---

## API contracts

### `GET /api/public/v1/audit`

**Auth:** Bearer JWT with `audit:read` scope.

**Query params (all optional):**
| Param | Type | Notes |
|---|---|---|
| `from` | ISO-8601 timestamp | inclusive lower bound on `audited_at` |
| `to` | ISO-8601 timestamp | exclusive upper bound on `audited_at` |
| `path` | string | exact match on `request_path` |
| `status` | int | exact match on `status_code` |
| `client_id` | string | exact match |
| `user_id` | int | exact match |
| `request_ip` | string | exact match |
| `page` | int default 0 | |
| `size` | int default 50, max 200 | |

**Response 200:**
```json
{
  "rows": [
    {
      "id": 12345,
      "client_id": "greenhouse-prod-x",
      "user_id": null,
      "http_method": "GET",
      "request_path": "/api/public/v1/jobs",
      "query_string": "page=0&size=20",
      "request_ip": "1.2.3.4",
      "user_agent": "Greenhouse-ATS/1.0",
      "status_code": 200,
      "response_time_ms": 87,
      "bytes_out": 4321,
      "error_code": null,
      "request_id": "550e8400-e29b-41d4-a716-446655440000",
      "scope_used": "jobs:read",
      "audited_at": "2026-05-06T14:32:11Z"
    }
  ],
  "page": 0,
  "size": 50,
  "totalElements": 1247,
  "totalPages": 25
}
```

**Errors:**
- `401` — no token
- `403` — no `audit:read` scope (RFC 7807 `insufficient_scope`)
- `400` — invalid `from`/`to` or `size > 200`

### `PATCH /api/admin/api-rate-limit/{tenantId}`

**Auth:** First-party JWT with `ROLE_ADMIN`.

**Body:**
```json
{
  "tier": "paid",
  "per_token_rpm": 6000,
  "per_tenant_rpm": 20000,
  "per_ip_rpm": 3000,
  "audit_retention_days": 365
}
```
All fields optional; only sent fields update. Returns full updated config.

**Response 200:** the new `ApiRateLimitConfig` row.

### `GET /api/admin/api-rate-limit/{tenantId}`

**Auth:** ROLE_ADMIN. Returns current config.

### Rate-limit headers (added to every public-API response)

| Header | Value |
|---|---|
| `X-RateLimit-Limit` | Per-token-rpm value |
| `X-RateLimit-Remaining` | Tokens left in the per-token bucket |
| `X-RateLimit-Reset` | Epoch seconds until next refill |
| `Retry-After` | (only on 429) seconds until the exhausted bucket has at least 1 token |

---

## Liquibase

### `yyyyMMddHHmmss-create-oauth2-audit-log.xml` (T+0)

```xml
<changeSet id="20260601120000-1" author="im-architect">
    <createTable tableName="oauth2_audit_log">
        <column name="id" type="BIGSERIAL"><constraints primaryKey="true"/></column>
        <column name="tenant_id" type="BIGINT"><constraints nullable="false"/></column>
        <column name="client_id" type="VARCHAR(64)"/>
        <column name="user_id" type="BIGINT"/>
        <column name="http_method" type="VARCHAR(8)"><constraints nullable="false"/></column>
        <column name="request_path" type="VARCHAR(256)"><constraints nullable="false"/></column>
        <column name="query_string" type="TEXT"/>
        <column name="request_ip" type="INET"/>
        <column name="user_agent" type="VARCHAR(256)"/>
        <column name="status_code" type="SMALLINT"><constraints nullable="false"/></column>
        <column name="response_time_ms" type="INT"><constraints nullable="false"/></column>
        <column name="bytes_out" type="INT"/>
        <column name="error_code" type="VARCHAR(64)"/>
        <column name="request_id" type="UUID"><constraints nullable="false"/></column>
        <column name="scope_used" type="VARCHAR(64)"/>
        <column name="audited_at" type="TIMESTAMPTZ" defaultValueComputed="now()">
            <constraints nullable="false"/>
        </column>
    </createTable>
    <createIndex tableName="oauth2_audit_log" indexName="idx_audit_tenant_audited_at">
        <column name="tenant_id"/><column name="audited_at" descending="true"/>
    </createIndex>
    <createIndex tableName="oauth2_audit_log" indexName="idx_audit_client_audited_at">
        <column name="client_id"/><column name="audited_at" descending="true"/>
    </createIndex>
    <createIndex tableName="oauth2_audit_log" indexName="idx_audit_status_audited_at">
        <column name="status_code"/><column name="audited_at" descending="true"/>
    </createIndex>
    <createIndex tableName="oauth2_audit_log" indexName="idx_audit_path_audited_at">
        <column name="request_path"/><column name="audited_at" descending="true"/>
    </createIndex>
    <rollback>
        <dropTable tableName="oauth2_audit_log"/>
    </rollback>
</changeSet>
```

### `yyyyMMddHHmmss-create-api-rate-limit-config.xml` (T+1s)

```xml
<changeSet id="20260601120001-1" author="im-architect">
    <createTable tableName="api_rate_limit_config">
        <column name="tenant_id" type="BIGINT"><constraints primaryKey="true" nullable="false"/></column>
        <column name="tier" type="VARCHAR(16)" defaultValue="free"><constraints nullable="false"/></column>
        <column name="per_token_rpm" type="INT" defaultValueNumeric="60"><constraints nullable="false"/></column>
        <column name="per_tenant_rpm" type="INT" defaultValueNumeric="200"><constraints nullable="false"/></column>
        <column name="per_ip_rpm" type="INT" defaultValueNumeric="300"><constraints nullable="false"/></column>
        <column name="custom_burst" type="JSONB"/>
        <column name="audit_retention_days" type="INT" defaultValueNumeric="90"><constraints nullable="false"/></column>
        <column name="updated_at" type="TIMESTAMPTZ" defaultValueComputed="now()"><constraints nullable="false"/></column>
        <column name="updated_by_user_id" type="BIGINT"/>
    </createTable>
    <addForeignKeyConstraint baseTableName="api_rate_limit_config" baseColumnNames="tenant_id"
        referencedTableName="tenant" referencedColumnNames="id"
        constraintName="fk_rl_cfg_tenant"/>
    <sql>
        INSERT INTO api_rate_limit_config (tenant_id, tier, per_token_rpm, per_tenant_rpm, per_ip_rpm, audit_retention_days)
        SELECT t.id, 'free', 60, 200, 300, 90 FROM tenant t
        ON CONFLICT (tenant_id) DO NOTHING;
    </sql>
    <rollback>
        <dropTable tableName="api_rate_limit_config"/>
    </rollback>
</changeSet>
```

### `yyyyMMddHHmmss-add-audit-redact-query-to-oauth2-clients.xml` (T+2s)

```xml
<changeSet id="20260601120002-1" author="im-architect">
    <addColumn tableName="oauth2_registered_client">
        <column name="audit_redact_query" type="BOOLEAN" defaultValueBoolean="false">
            <constraints nullable="false"/>
        </column>
    </addColumn>
    <rollback>
        <dropColumn tableName="oauth2_registered_client" columnName="audit_redact_query"/>
    </rollback>
</changeSet>
```

Master changelog: append all three `include:` entries in chronological order.

---

## Performance targets

| Metric | Target |
|---|---|
| `OAuth2AuditFilter` end-to-end overhead | < 5ms p95 (just enqueue) |
| Audit DB insert | < 50ms p95 (async, off critical path) |
| `RateLimitFilter` per-request | < 1ms p99 (in-memory bucket lookup) |
| `GET /audit` (1k row tenant, 50-row page) | < 200ms p95 |
| `AuditPurgeScheduler` for 1M rows | < 30s — runs at 04:00 UTC, off-peak |

Indexes on `(tenant_id, audited_at DESC)` keep the tenant-scoped query bounded regardless of total table size.

---

## Test strategy

### Unit
- `QueryStringRedactorTest` — confirms each redact-list key gets value replaced; non-redact keys pass through; URL-encoded values handled.
- `OAuth2AuditServiceTest` — `@Async` write happy path + queue-full path (verify WARN log + counter).
- `RateLimitBucketResolverTest` — cache populates; config-change event invalidates; eviction TTL fires.

### Integration (Spring `@SpringBootTest` + Testcontainers Postgres)
- `OAuth2AuditFilterIntegrationTest` — wired filter on `/api/public/v1/jobs`; hit endpoint; assert audit row appears within 1s.
- `RateLimitFilterIntegrationTest` — 60 requests OK, 61st returns 429 with proper headers.
- `AuditControllerTest` — scope gate, tenant gate (cross-tenant 403), pagination, filtering.
- `AuditPurgeSchedulerTest` — seed rows older than cutoff; trigger manually; verify deletion + count.
- `ApiRateLimitAdminControllerTest` — non-admin → 403; admin → 200; PATCH propagates within 60s (verify via fresh request hitting the new limit).

### E2E (Playwright, against DEV)
- `audit-and-rate-limit.spec.ts`:
  1. Acquire `client_credentials` token from `/oauth2/token`.
  2. Call `GET /api/public/v1/jobs` once → assert 200 + 3 rate-limit headers present.
  3. Call it 70 times in a tight loop → assert at least one 429 with `Retry-After` ≥ 1.
  4. Acquire a separate `audit:read` token (or extend the original client's scopes).
  5. `GET /api/public/v1/audit?path=/api/public/v1/jobs&size=200` → assert N+ rows with the test's request-id.
  6. Cross-tenant: token for tenant A, audit query → 403 if any tenant_id forging is attempted (and tenant scoping enforces own-tenant rows only).

---

## Rollout

### Phase A — DEV bake (24h)
1. Bump version to `1.46.0` (MINOR — net-new feature).
2. Build, deploy DEV.
3. Run E2E suite against DEV.
4. Manual smoke: `curl` the `/audit` and `/api-rate-limit` endpoints via a real token.
5. Generate synthetic load: 100 RPM for 1h on a test client; verify no 429s on paid tier and verify audit growth.
6. Bake 24h with default settings; observe `audit_dropped_total` actuator metric.

### Phase B — PROD ship (with conservative defaults)
1. Ask Fernando for PROD-deploy approval (CLAUDE.md step 6).
2. Deploy PROD with `interviewme.ratelimit.free-rpm: 60` and `interviewme.audit.retention-days: 90` (default values from spec).
3. Watch for 7 days:
   - any 429s on existing clients (should be zero — they're all paid or internal)
   - audit-row growth rate; project against 90-day retention
   - executor queue depth at peak (target: <50% saturated)

### Phase C — Tune
- If 429 ratio > 0.5% of requests → consider bumping defaults or moving an integrator to `paid`.
- If audit_dropped_total > 0.1% → bump executor queue or pool size.
- If a single-tenant table size > 10M rows projected → trigger Redis-switchover spec for the rate limiter (separate wave).

---

## Constitution compliance checks

| Principle | How plan honors it |
|---|---|
| 1 (Simplicity) | Two filters, two tables, no new deploy unit, no new infra |
| 4 / 8 (Multi-tenant) | `tenant_id` NOT NULL on audit; tenant claim is gate everywhere; per-tenant config as PK |
| 6 (Observability) | Structured audit + metrics (`audit_written_total`, `audit_dropped_total`, `ratelimit_429_total`) via Actuator |
| 7 (Security) | Query-string redaction; admin endpoint admin-gated; scope `audit:read` admin-grantable only |
| 11 (Schema) | Two timestamp-named Liquibase changesets with rollbacks |
| 12 (Async) | `@Async` audit writes via bounded executor; `@Scheduled` purge cron |

No conflicts.

---

## What this plan does NOT decide

1. Final Bucket4j 8.x version digit (8.10.1 is current as of plan date; verify via Context7 at implementation start).
2. The exact threshold of "tenant doing >50 RPS sustained" before triggering Redis switchover wave — track it as a metric, raise the trigger when crossed, write the spec then.
3. Admin UI shape for `/admin/audit` and `/admin/api-rate-limit` — REST surface ships in v1; UI is Wave 29 candidate.

---

## References

- Spec: `specs/020-audit-rate-limit/spec.md`
- Pattern source: `specs/015-public-apis-oauth2/spec.md` §Rate Limiting + §Audit Log
- Wave-22 cron pattern: `JwkRotationScheduler` (search `backend/src/main/java/com/interviewme/security/`)
- LLM audit pattern: `LlmRequestAudit` (in `backend/src/main/java/com/interviewme/aichat/`)
- Bucket4j 8.x docs: https://bucket4j.com/8.10.1/toc.html
