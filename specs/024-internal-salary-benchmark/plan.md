# Plan 024 — Internal Salary Benchmark + Permissive Public Sources (Wave 32)

**Spec:** [spec.md](./spec.md)
**Wave target:** 32
**Status:** Draft
**Owner:** im-architect + im-planner

---

## 1. Approach

Additive, layered on top of Wave 31. Three independent surfaces, each shippable on its own PR if needed:

1. **Backend benchmark domain** — two new tables, one new service (`SalaryBenchmarkService`), one new controller, one new event listener (post-publish hook). The existing Wave 31 `SalarySuggestionService` stays intact and is *called* by the new service as the LLM-fallback step (step 4). Cache bean repurposed (renamed) but configuration unchanged.
2. **Tooling — three Python import scripts** under `tooling/` with attribution headers + idempotency on `(source, ..., year)`. Standalone; not part of the Spring Boot build. Run by admin annually.
3. **Frontend integration** — Wave 31's `SalaryRangeInput.tsx` swaps endpoint, two new tiny components for the source chip + attribution footer. No new pages. No routing changes.

Plus two Liquibase migrations + one i18n bundle + one admin endpoint for manual external imports.

The architecture recipe is the same as Wave 31 — extend, don't replace. Wave 31's deprecated alias preserves backward compat for one wave; removed in Wave 34+.

The de-tenanting of `salary_benchmark_internal` is the one architecturally significant call — formalized in ADR-024 (separate file, written by `im-architect` before impl-time).

---

## 2. Modules touched

### Backend (`src/backend/`)

| Path | Change |
|---|---|
| `com/interviewme/salary/benchmark/SalaryBenchmarkController.java` | NEW. Single `@GetMapping("/api/v1/salary/benchmark")`. `@PreAuthorize("hasRole('COMPANY_ADMIN')")`. Tenant gate intentionally skipped — code carries the documented exception comment. |
| `com/interviewme/salary/benchmark/SalaryBenchmarkService.java` | NEW (≤ 250 lines). Public `suggest(SalaryBenchmarkRequest)` → `BenchmarkSuggestion`. Private: `queryInternal(tuple)`, `queryExternal(tuple)`, `blend(internal, external)`, `cacheKey(tuple)`. Calls `SalarySuggestionService.suggest(...)` (Wave 31) for step 4. |
| `com/interviewme/salary/benchmark/dto/SalaryBenchmarkRequest.java` | NEW record. |
| `com/interviewme/salary/benchmark/dto/BenchmarkSuggestion.java` | NEW record + `Source` enum + `Confidence` enum. |
| `com/interviewme/salary/benchmark/entity/SalaryBenchmarkInternal.java` | NEW JPA entity. |
| `com/interviewme/salary/benchmark/entity/SalaryBenchmarkExternal.java` | NEW JPA entity. |
| `com/interviewme/salary/benchmark/repository/SalaryBenchmarkInternalRepository.java` | NEW Spring Data JPA. Custom `@Query(nativeQuery=true)` using `percentile_cont`. |
| `com/interviewme/salary/benchmark/repository/SalaryBenchmarkExternalRepository.java` | NEW Spring Data JPA. |
| `com/interviewme/salary/benchmark/event/JobPublishedEvent.java` | NEW Spring `ApplicationEvent`. Carries `roleFamily, seniority, countryIso2, admin1Code, workModel, currency, salaryMin, salaryMax, companySizeBand, postedAt`. |
| `com/interviewme/salary/benchmark/listener/BenchmarkContributionListener.java` | NEW `@Component`. `@EventListener @Async` for `JobPublishedEvent`. Filters out `salary_publish=false` events upstream — events for non-publish-true rows are simply not published by `JobPostingService`. |
| `com/interviewme/salary/benchmark/admin/BenchmarkAdminController.java` | NEW. `POST /api/admin/benchmark/import-external`. `@PreAuthorize("hasRole('ROLE_ADMIN')")`. Reads CSV, idempotent insert. |
| `com/interviewme/job/JobPostingService.java` | EDIT (existing). At end of `publish()`, after status flip, publish `JobPublishedEvent` if `salary_publish=true` AND structured salary fields non-null. |
| `com/interviewme/salary/SalaryCacheConfig.java` | EDIT (Wave 31). Rename bean from `salarySuggestionCache` to `salaryBenchmarkCache`; change value generic from `SalarySuggestion` to `BenchmarkSuggestion`. Same configuration (10k entries, 24h TTL, recordStats). |
| `com/interviewme/salary/SalarySuggestionService.java` | EDIT (Wave 31). No behavior change; the cache reference is renamed. Stays callable by both the deprecated alias controller and the new `SalaryBenchmarkService`. |
| `com/interviewme/salary/SalarySuggestionController.java` | EDIT (Wave 31). Add `Deprecation: true` response header. Internal implementation routes to `SalaryBenchmarkService.suggest(...)` (so deprecated callers get the better answer for free). |
| `db/changelog/YYYYMMDDHHMMSS-create-salary-benchmark-internal.xml` | NEW migration. |
| `db/changelog/YYYYMMDDHHMMSS-create-salary-benchmark-external.xml` | NEW migration. |
| `db/changelog/db.changelog-master.yaml` | APPEND two `include` lines. |
| `application.yml` (sboot) | NEW config: `salary.benchmark.threshold.high=30`, `salary.benchmark.threshold.blended=5`. Tunable per env. |

### Backend tests

| Path | Change |
|---|---|
| `src/backend/src/test/java/com/interviewme/salary/benchmark/SalaryBenchmarkServiceTest.java` | NEW unit tests (Mockito) — happy path INTERNAL_BENCHMARK, BLENDED, external-only, LLM fallback, no-data fallback, cache hit/miss, threshold edge cases (n=4, n=5, n=29, n=30). |
| `src/backend/src/test/java/com/interviewme/salary/benchmark/BenchmarkContributionListenerTest.java` | NEW — anonymization correctness, async error swallow, salary_publish=false skip. |
| `src/backend/src/test/java/com/interviewme/salary/benchmark/SalaryBenchmarkIntegrationTest.java` | NEW (extends `AbstractIntegrationTest`) — full HTTP round-trip with seeded internal + external rows; covers AC-3 / AC-4 / AC-5 / AC-6 / AC-9 / AC-10 / AC-14. |
| `src/backend/src/test/java/com/interviewme/salary/benchmark/admin/BenchmarkAdminControllerTest.java` | NEW — admin-only enforcement, idempotent insert. |

### Tooling (`tooling/` at repo root)

| Path | Change |
|---|---|
| `tooling/import-stackoverflow-survey.py` | NEW. Top-of-file CC BY-SA 4.0 attribution comment. Args: `--year=YYYY`, `--db-url=...`. Downloads, normalizes, idempotent insert. |
| `tooling/import-bls-oews.py` | NEW. Public Domain attribution. |
| `tooling/import-caged.py` | NEW. CAGED/MTE attribution. |
| `tooling/README.md` | NEW. License obligations summary, run instructions, fixture-data path for tests. |
| `tooling/fixtures/` | NEW. Tiny fixture CSVs (5-10 rows each) for integration tests in CI. |

### Frontend (`src/frontend/src/`)

| Path | Change |
|---|---|
| `components/job-wizard/SalaryRangeInput.tsx` | EDIT (Wave 31). Swap fetch from `POST /api/v1/jobs/suggest-salary` to `GET /api/v1/salary/benchmark`. Replace `SalarySuggestion` type with `BenchmarkSuggestion`. Add `<BenchmarkSourceChip>` + `<BenchmarkAttributionFooter>` rendering. Add salary-publish nudge tooltip. |
| `components/salary/BenchmarkSourceChip.tsx` | NEW (~80 lines). Color-coded chip: HIGH=green, MEDIUM=blue, LOW=grey, NONE=red. Shows source label + n_samples (when applicable). |
| `components/salary/BenchmarkAttributionFooter.tsx` | NEW (~60 lines). Renders one attribution string per `attribution[]` entry. Links to source homepage. |
| `api/jobPostingApi.ts` | EDIT. New `getBenchmark(req)` method; mark `suggestSalary(req)` as `@deprecated`. |
| `types/jobPosting.ts` | EDIT. Add `BenchmarkSuggestion` type + enums. Mark `SalarySuggestion` `@deprecated`. |
| `locales/en/salaryBenchmark.json` | NEW. |
| `locales/pt-BR/salaryBenchmark.json` | NEW. |
| `i18n.ts` | EDIT. Register `salaryBenchmark` namespace. |

### E2E (`interview-me-test-prj/`)

| Path | Change |
|---|---|
| `src/pages/CompanyJobWizardPage.ts` | EDIT (Wave 31 page object). Add locators for source chip + attribution footer. |
| `src/tests/jobs/salary-benchmark.spec.ts` | NEW. Three scenarios: (a) seeded internal n>=30 → INTERNAL_BENCHMARK chip green, (b) seeded n=10 + external row → BLENDED chip blue, (c) no data → LLM fallback chip grey. Use API-seeded fixtures via direct DB or test-only seeding endpoint. |

### ADR

| Path | Change |
|---|---|
| `specs/024-internal-salary-benchmark/adr-024-global-salary-benchmark.md` | NEW. Written by `im-architect` before impl-time. Documents the de-tenanting decision (Constitution Principle 4 exception). |

---

## 3. API contracts

### 3.1 New — `GET /api/v1/salary/benchmark`

**Query params:**
- `roleFamily` (required): one of the 11 soft-enum values
- `seniority` (required): one of the 7 soft-enum values
- `countryIso2` (required): `[A-Z]{2}`
- `workModel` (required): one of `Remote | Hybrid | On-site`
- `currency` (optional): `[A-Z]{3}`

**Response 200 — INTERNAL_BENCHMARK:**
```json
{
  "source": "INTERNAL_BENCHMARK",
  "confidence": "HIGH",
  "currency": "BRL",
  "median": 18000,
  "p25": 15000,
  "p75": 22000,
  "nSamples": 245,
  "attribution": [],
  "generatedAt": "2026-05-06T12:34:56Z",
  "fromCache": false
}
```

**Response 200 — BLENDED:**
```json
{
  "source": "BLENDED",
  "confidence": "MEDIUM",
  "currency": "BRL",
  "median": 17500,
  "p25": 14500,
  "p75": 21500,
  "nSamples": 12,
  "attribution": ["STACK_OVERFLOW"],
  "generatedAt": "2026-05-06T12:34:56Z",
  "fromCache": false
}
```

**Response 200 — External-only:**
```json
{
  "source": "STACK_OVERFLOW",
  "confidence": "MEDIUM",
  "currency": "USD",
  "median": 95000,
  "p25": 75000,
  "p75": 120000,
  "nSamples": 1842,
  "attribution": ["STACK_OVERFLOW"],
  "generatedAt": "2026-05-06T12:34:56Z",
  "fromCache": false
}
```

**Response 200 — LLM fallback:**
```json
{
  "source": "LLM",
  "confidence": "LOW",
  "currency": "EUR",
  "median": 4500,
  "p25": 3500,
  "p75": 5500,
  "nSamples": 0,
  "attribution": [],
  "generatedAt": "2026-05-06T12:34:56Z",
  "fromCache": false
}
```

**Response 200 — NONE (no data anywhere):**
```json
{
  "source": "NONE",
  "confidence": "NONE",
  "currency": null,
  "median": null,
  "p25": null,
  "p75": null,
  "nSamples": 0,
  "attribution": [],
  "generatedAt": "2026-05-06T12:34:56Z",
  "fromCache": false
}
```

**Errors:**
- `400` validation error on missing/malformed query params.
- `401` unauthenticated.
- `403` non-COMPANY_ADMIN role.

### 3.2 Deprecated alias — `POST /api/v1/jobs/suggest-salary` (Wave 31)

Same response shape as Wave 31 (`SalarySuggestion`) preserved for backward compat. Adds response header `Deprecation: true` and `Sunset: <date 1 wave away>`. Internal implementation: builds a `SalaryBenchmarkRequest` from the body and calls `SalaryBenchmarkService.suggest(...)`, then maps the response back to the legacy `SalarySuggestion` shape (drops the `attribution`/`p25`/`p75` fields). Removed in Wave 34+.

### 3.3 New admin — `POST /api/admin/benchmark/import-external`

**Request:**
```json
{ "source": "STACK_OVERFLOW", "year": 2026 }
```

**Server-side:** reads CSV from `/tmp/benchmark-imports/{source}-{year}.csv` (admin uploads via SCP or volume mount) OR from a tooling-prepared file path. Validates schema. Idempotent insert via `ON CONFLICT (source, role_family, seniority, country_iso2, admin1_code, year) DO UPDATE`.

**Response 200:**
```json
{ "rowsInserted": 142, "rowsUpdated": 8, "rowsSkipped": 3, "source": "STACK_OVERFLOW", "year": 2026 }
```

**Errors:**
- `403` non-ROLE_ADMIN.
- `400` source not in {STACK_OVERFLOW, BLS, CAGED}.
- `404` if expected CSV file not found at the configured path.
- `422` if CSV schema validation fails (missing expected columns).

---

## 4. Liquibase migrations

### 4.1 Migration — `YYYYMMDDHHMMSS-create-salary-benchmark-internal.xml`

```xml
<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog
    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
    http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-4.20.xsd">

    <changeSet id="YYYYMMDDHHMMSS-1" author="wave-32-impl">
        <comment>
            Wave 32 — Internal salary benchmark table. INTENTIONAL: this table is GLOBAL
            (no tenant_id). See spec 024 §2 + ADR-024 for privacy rationale.
            Anonymization is structural: tenant_id, company_id, job_id, user_id are
            all stripped at write-time; the n>=30 guard at read-time prevents
            reverse-correlation.
        </comment>
        <createTable tableName="salary_benchmark_internal">
            <column name="id" type="BIGSERIAL" autoIncrement="true">
                <constraints primaryKey="true" nullable="false"/>
            </column>
            <column name="role_family" type="VARCHAR(32)"><constraints nullable="false"/></column>
            <column name="seniority" type="VARCHAR(16)"><constraints nullable="false"/></column>
            <column name="country_iso2" type="CHAR(2)"><constraints nullable="false"/></column>
            <column name="admin1_code" type="VARCHAR(8)"/>
            <column name="work_model" type="VARCHAR(16)"><constraints nullable="false"/></column>
            <column name="currency" type="CHAR(3)"><constraints nullable="false"/></column>
            <column name="salary_min" type="INTEGER"><constraints nullable="false"/></column>
            <column name="salary_max" type="INTEGER"><constraints nullable="false"/></column>
            <column name="company_size_band" type="VARCHAR(16)"><constraints nullable="false"/></column>
            <column name="posted_at" type="TIMESTAMPTZ"><constraints nullable="false"/></column>
        </createTable>
        <createIndex tableName="salary_benchmark_internal" indexName="idx_bench_int_tuple">
            <column name="role_family"/>
            <column name="seniority"/>
            <column name="country_iso2"/>
            <column name="work_model"/>
        </createIndex>
        <rollback>
            <dropIndex tableName="salary_benchmark_internal" indexName="idx_bench_int_tuple"/>
            <dropTable tableName="salary_benchmark_internal"/>
        </rollback>
    </changeSet>
</databaseChangeLog>
```

### 4.2 Migration — `YYYYMMDDHHMMSS-create-salary-benchmark-external.xml`

```xml
<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog ...>

    <changeSet id="YYYYMMDDHHMMSS-2" author="wave-32-impl">
        <comment>
            Wave 32 — External salary benchmark table. Stores annual aggregates from
            three permissive-license public sources: STACK_OVERFLOW (CC BY-SA 4.0),
            BLS (Public Domain), CAGED (Open Data Brasil). Idempotency via UNIQUE on
            (source, role_family, seniority, country_iso2, admin1_code, year).
            Attribution rendered in UI footer per spec 024 §12.
        </comment>
        <createTable tableName="salary_benchmark_external">
            <column name="id" type="BIGSERIAL" autoIncrement="true">
                <constraints primaryKey="true" nullable="false"/>
            </column>
            <column name="source" type="VARCHAR(32)"><constraints nullable="false"/></column>
            <column name="role_family" type="VARCHAR(32)"><constraints nullable="false"/></column>
            <column name="seniority" type="VARCHAR(16)"><constraints nullable="false"/></column>
            <column name="country_iso2" type="CHAR(2)"><constraints nullable="false"/></column>
            <column name="admin1_code" type="VARCHAR(8)"/>
            <column name="work_model" type="VARCHAR(16)"/>
            <column name="currency" type="CHAR(3)"><constraints nullable="false"/></column>
            <column name="median" type="INTEGER"><constraints nullable="false"/></column>
            <column name="p25" type="INTEGER"/>
            <column name="p75" type="INTEGER"/>
            <column name="sample_size" type="INTEGER"/>
            <column name="year" type="SMALLINT"><constraints nullable="false"/></column>
            <column name="imported_at" type="TIMESTAMPTZ" defaultValueComputed="now()">
                <constraints nullable="false"/>
            </column>
        </createTable>
        <addUniqueConstraint
            tableName="salary_benchmark_external"
            columnNames="source,role_family,seniority,country_iso2,admin1_code,year"
            constraintName="uq_bench_ext_tuple_year"/>
        <createIndex tableName="salary_benchmark_external" indexName="idx_bench_ext_tuple">
            <column name="role_family"/>
            <column name="seniority"/>
            <column name="country_iso2"/>
        </createIndex>
        <rollback>
            <dropIndex tableName="salary_benchmark_external" indexName="idx_bench_ext_tuple"/>
            <dropUniqueConstraint tableName="salary_benchmark_external" constraintName="uq_bench_ext_tuple_year"/>
            <dropTable tableName="salary_benchmark_external"/>
        </rollback>
    </changeSet>
</databaseChangeLog>
```

Master changelog append:
```yaml
  - include:
      file: db/changelog/YYYYMMDDHHMMSS-create-salary-benchmark-internal.xml
  - include:
      file: db/changelog/YYYYMMDDHHMMSS-create-salary-benchmark-external.xml
```

Timestamp generation: `date +"%Y%m%d%H%M%S"` at impl time. Both must sort after the Wave 31 migration.

---

## 5. Performance & Security

### 5.1 Internal benchmark percentile query

Postgres `percentile_cont` is the canonical approach:

```sql
SELECT
  count(*) AS n,
  percentile_cont(0.5)  WITHIN GROUP (ORDER BY (salary_min + salary_max) / 2) AS median,
  percentile_cont(0.25) WITHIN GROUP (ORDER BY salary_min) AS p25,
  percentile_cont(0.75) WITHIN GROUP (ORDER BY salary_max) AS p75
FROM salary_benchmark_internal
WHERE role_family = :rf AND seniority = :sen
  AND country_iso2 = :iso AND work_model = :wm;
```

Index `idx_bench_int_tuple` covers the WHERE clause; even at 100k rows, the query plan is index-scan + sort-aggregate, p95 < 100ms.

### 5.2 Cache layer

```java
@Configuration
public class SalaryCacheConfig {
    @Bean
    public Cache<String, BenchmarkSuggestion> salaryBenchmarkCache() {
        return Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofHours(24))
            .recordStats()
            .build();
    }
}
```

- Heap budget: ~5-7 MB max.
- Key format: `bench:{roleFamily}:{seniority}:{countryIso2}:{workModel}` — all lowercased/trimmed.
- BYOK callers BYPASS the cache when reaching step 4 (LLM fallback) only — internal/external/blended steps don't call LLM and are safely cacheable for everyone.
- `recordStats()` exposes hit/miss/eviction.

### 5.3 Anonymization at write-time

`BenchmarkContributionListener.handleEvent(JobPublishedEvent event)`:

```java
@EventListener
@Async
public void handleEvent(JobPublishedEvent event) {
    if (!event.salaryPublish()) return;  // privacy: respect the company's choice
    if (event.salaryMin() == null || event.salaryMax() == null
        || event.currency() == null || event.roleFamily() == null
        || event.seniority() == null || event.countryIso2() == null
        || event.workModel() == null) return;

    SalaryBenchmarkInternal row = new SalaryBenchmarkInternal();
    // INTENTIONAL: tenantId, companyId, jobId, userId NOT copied.
    row.setRoleFamily(event.roleFamily());
    row.setSeniority(event.seniority());
    row.setCountryIso2(event.countryIso2());
    row.setAdmin1Code(event.admin1Code());
    row.setWorkModel(event.workModel());
    row.setCurrency(event.currency());
    row.setSalaryMin(event.salaryMin());
    row.setSalaryMax(event.salaryMax());
    row.setCompanySizeBand(deriveBand(event.companySize()));
    row.setPostedAt(event.postedAt());

    try {
        repository.save(row);
    } catch (Exception e) {
        log.warn("Benchmark contribution failed (non-blocking)", e);
    }
}

private static String deriveBand(Integer size) {
    if (size == null || size <= 10)  return "1-10";
    if (size <= 50)                  return "11-50";
    if (size <= 200)                 return "51-200";
    if (size <= 1000)                return "201-1000";
    return "1000+";
}
```

### 5.4 Tenant isolation exception (intentional)

The new `GET /api/v1/salary/benchmark` controller method does NOT call any `tenantGate.verify(...)` helper. The code carries an explicit comment block at the top of the method:

```java
// INTENTIONAL: salary_benchmark_internal is GLOBAL (no tenant_id column).
// This is the single documented exception to AGENTS.md "every authenticated tenant-scoped
// endpoint applies a service-level tenantId == user.tenantId gate". The benchmark exists
// because aggregating across tenants is the value proposition. Privacy is preserved by
// (a) tenant_id stripped at write-time, (b) n>=30 guard at read-time prevents
// reverse-correlation. See spec 024 §2 + ADR-024.
@PreAuthorize("hasRole('COMPANY_ADMIN')")
```

This must survive code review. PR description must explicitly call out the exception.

### 5.5 Reverse-correlation defense

`SalaryBenchmarkService.suggest(...)`:

```java
if (internalCount >= thresholds.high()) {  // default 30
    return new BenchmarkSuggestion(Source.INTERNAL_BENCHMARK, Confidence.HIGH, ...);
}
if (internalCount >= thresholds.blended()) {  // default 5
    var external = queryExternal(tuple);
    if (external != null) {
        return blend(internalStats, external);  // BLENDED
    }
    // n in [5, 30) but no external — fall through to external-or-LLM
}
// n < 5: never expose internal data alone — fall through
```

The HIGH-confidence path is the ONLY path that exposes raw internal aggregates. n<30 always blends with external or falls back to LLM. This is the structural reverse-correlation guard.

### 5.6 External CSV ingest validation

`BenchmarkAdminController.importExternal(...)`:
1. Reject if `source` not in `{STACK_OVERFLOW, BLS, CAGED}`.
2. Read CSV from `/tmp/benchmark-imports/{source}-{year}.csv` (configurable path).
3. Validate column presence per source — fail loudly with the missing column name.
4. Per-row: validate `country_iso2` matches `[A-Z]{2}`, `currency` matches ISO 4217, `median > 0`.
5. Idempotent insert: `ON CONFLICT (source, role_family, seniority, country_iso2, admin1_code, year) DO UPDATE SET median=EXCLUDED.median, p25=EXCLUDED.p25, ...`.
6. Return aggregate counts.

---

## 6. Test strategy

### 6.1 Unit tests (Mockito, fast — `:backend:test`)

`SalaryBenchmarkServiceTest`:
- `suggest_internalHighConfidence_returnsInternal()` — mock repo to return n=50; assert source=INTERNAL_BENCHMARK, confidence=HIGH.
- `suggest_blendedRange_returnsBlended()` — mock repo n=10 + external row; assert source=BLENDED, formula correct.
- `suggest_externalOnly_returnsExternal()` — mock repo n=2, external row exists; assert source=STACK_OVERFLOW (or country-preferred).
- `suggest_noData_callsLlmFallback()` — mock repos empty; assert `salarySuggestionService.suggest(...)` invoked.
- `suggest_noDataNoLlm_returnsNone()` — mock LLM also returns FALLBACK; assert source=NONE.
- `suggest_secondCall_hitsCache()` — call twice; assert second has `fromCache=true`.
- `suggest_threshold_n29_doesNotReturnInternal()` — exactly n=29; assert source != INTERNAL_BENCHMARK.
- `suggest_threshold_n30_returnsInternal()` — exactly n=30; assert source=INTERNAL_BENCHMARK.
- `suggest_externalPreference_brPrefersCaged()` — country=BR with both SO and CAGED; assert CAGED chosen.

`BenchmarkContributionListenerTest`:
- `handleEvent_publishTrue_writesRow()` — assert one row written, all anonymous fields populated.
- `handleEvent_publishFalse_skipsRow()` — assert no row written.
- `handleEvent_repoThrows_doesNotPropagate()` — assert no exception bubbles up; WARN logged.
- `deriveBand_boundaryCases()` — 1, 10, 11, 50, 51, 200, 201, 1000, 1001 → correct bands.

### 6.2 Integration tests (Testcontainers + `@SpringBootTest`)

`SalaryBenchmarkIntegrationTest extends AbstractIntegrationTest`:
- Pre-seed `salary_benchmark_internal` with 35 rows for `(Backend, Senior, BR, Remote)`. Pre-seed external for same tuple. Hit `GET /api/v1/salary/benchmark` → assert source=INTERNAL_BENCHMARK, n=35.
- Pre-seed n=10 internal + 1 external row. Assert source=BLENDED.
- Pre-seed n=2 internal + 1 external. Assert source=STACK_OVERFLOW.
- No data: assert source=LLM (mocked via `@MockBean SalarySuggestionService` returning a stub).
- Cross-tenant: tenant A and tenant B both query same tuple, assert identical responses (no tenant filter).
- Caching: hit twice, assert `fromCache=true` on second.

`BenchmarkAdminControllerTest`:
- Non-ROLE_ADMIN → 403.
- ROLE_ADMIN with valid CSV at `/tmp/benchmark-imports/STACK_OVERFLOW-2026.csv` (fixture) → 200, rows inserted.
- Re-running same → 0 inserted, X updated, rest skipped.

### 6.3 E2E (`interview-me-test-prj/`)

`src/tests/jobs/salary-benchmark.spec.ts`:
- **internal_benchmark_high_confidence** — seed via test-only DB endpoint or direct SQL fixture; login as COMPANY_ADMIN; walk wizard to step 4 for the seeded tuple; assert chip text "Internal benchmark · 35 samples · High confidence" + green color.
- **blended_with_attribution** — seed n=10 internal + external SO row; walk wizard; assert chip "Blended · 10 samples · Medium" + footer contains "Stack Overflow Developer Survey".
- **llm_fallback_no_data** — query an exotic tuple (Iceland Principal ML); assert chip "AI estimate · Low confidence".
- **attribution_footer_renders** — for any non-internal source, assert `[data-testid="benchmark-attribution-footer"]` is visible with the exact license string.

### 6.4 Tooling tests (Python, in CI)

`tooling/tests/test_imports.py`:
- For each script: run with `--year=2026` against fixture CSVs; assert N rows inserted into a test-DB. Re-run; assert 0 new rows.
- License-header presence test: assert each script's first 30 lines contain the required attribution string.

---

## 7. Rollout

1. **Schema migrations on DEV first.** `bash buildImage.sh` + `cd others/docker && docker compose up -d`. Verify migrations apply cleanly. Liquibase tracks both new changesets.
2. **Backfill internal benchmark from existing PROD JobPostings (one-time admin script).** Wave 31 has been live for ~30 days at Wave 32 deploy time; existing `job_posting` rows with `salary_publish=true` and structured salary fields populate the benchmark with a one-time SQL script:
   ```sql
   INSERT INTO salary_benchmark_internal
     (role_family, seniority, country_iso2, admin1_code, work_model, currency,
      salary_min, salary_max, company_size_band, posted_at)
   SELECT
     jp.role_family, jp.seniority, jp.country_iso2, jp.admin1_code, jp.work_model,
     jp.salary_currency, jp.salary_min, jp.salary_max,
     CASE WHEN c.size <= 10 THEN '1-10'
          WHEN c.size <= 50 THEN '11-50'
          WHEN c.size <= 200 THEN '51-200'
          WHEN c.size <= 1000 THEN '201-1000'
          ELSE '1000+' END,
     jp.published_at
   FROM job_posting jp
   JOIN company c ON c.id = jp.company_id
   WHERE jp.salary_publish = true
     AND jp.salary_min IS NOT NULL AND jp.salary_max IS NOT NULL
     AND jp.salary_currency IS NOT NULL
     AND jp.role_family IS NOT NULL AND jp.seniority IS NOT NULL
     AND jp.country_iso2 IS NOT NULL AND jp.work_model IS NOT NULL
     AND jp.status = 'PUBLIC';
   ```
   Run via `psql` against PROD post-migrate. Idempotent (or wrap in TRUNCATE + INSERT for clean re-run).
3. **Initial external imports.** Run `tooling/import-stackoverflow-survey.py --year=2025` (latest available SO survey) on DEV first, then PROD. Same for BLS and CAGED. Without external data, the BLENDED path can't activate — these imports are essential to launch.
4. **Soft-launch with bias toward external + LLM.** First 30 days: internal benchmark is sparse; most queries return BLENDED or external or LLM. UI explains "Internal benchmark grows as more salaries are published."
5. **PROD deploy gating** — only after DEV runs for ≥ 24h with the new endpoint producing valid metrics (at least one sample of each source path).
6. **Post-launch — 30/60/90-day reviews.** Pull metrics for: source distribution, threshold crossings, cache hit rate, salary-publish opt-in rate change. If any KPI is red (no tuples crossing 30 by day 90, opt-in drops), file Wave 32.1 patch spec.

---

## 8. Risks recap (full list in spec §8)

R-1 SO CC BY-SA share-alike · R-2 cold-start internal sparse · R-3 BLS/CAGED taxonomy mismatch · R-4 gaming via inflated salaries · R-5 currency mismatch under same tuple · R-6 external CSV format changes year-over-year.

Plan-level reminders:
- AC-7 + AC-8 (license attribution) MUST land before merge — they are the legal contract. Failure to render attribution is a license violation.
- AC-10 (reverse-correlation guard, n>=30) MUST land before merge — it is the privacy contract.
- AC-1 + AC-2 (anonymization at write-time, salary_publish=false respect) MUST land before merge — also privacy contract.
- ADR-024 MUST land before impl-time — the de-tenanting decision needs Fernando's sign-off, not a sneak through PR review.

---

## 9. Open architecture questions (deferred)

- **Cross-currency mixing within a single tuple?** *Lean: partition by currency in the aggregation; return the dominant currency for that tuple.* Documented in §5 R-5. If a future wave wants explicit BR-USD-paid comparison, needs an FX layer.
- **What if multiple external sources match for non-BR/non-US country?** *Lean: prefer Stack Overflow (most international coverage), then any others alphabetically.* Documented in `SalaryBenchmarkService.queryExternal()`.
- **Should we publish a public benchmarks API?** *Lean: NO in v1. CC BY-SA share-alike obligation makes this an ADR-grade decision in a future wave.* Documented in spec §9 out-of-scope.
- **Outlier filtering — `salary_max / salary_min > 5` rows?** *Lean: tag and skip in v1.1 if KPI signals gaming.* Currently aggregated as-is; median resists outliers.
