# Plan 022 — Job URL Hierarchy + Editable Slug + Local Location Autocomplete (Wave 30)

**Spec:** `specs/022-job-url-hierarchy-and-location/spec.md`
**Wave target:** 30
**Status:** Draft
**Depends on:** Wave 29 (`specs/021-tech-debt-cleanup`) — see spec §10.

---

## 1. Approach

Three coherent surface fixes, one wave:

1. **URL hierarchy** — additive routing: new canonical `/jobs/{companySlug}/{jobSlug}` + legacy single-segment route handled by `LegacyJobRedirect.tsx` + backend `slug_history` lookup. No DB-destructive operations.
2. **Editable slug** — new `slug_history` table + `PATCH /api/v1/jobs/{id}/slug` + `GET /api/v1/jobs/check-slug`. React Hook Form-friendly real-time validation via react-query with 300ms debounce.
3. **Local location autocomplete** — Liquibase `loadData` (Option C from spec §0) seeding 3 GeoNames CSVs into 3 new tables (`geo_country`, `geo_admin1`, `geo_city`). Backend service + REST endpoints; frontend component reused in 4 surfaces.

Cross-cutting: sitemap.xml `@Scheduled` + JSON-LD `JobPosting` emission + companySlug freeze guard + footer attribution.

### Key technology choices (locked)

- **Liquibase `<loadData>`** (Option C from spec §0) over Liquibase `<sqlFile>` (Option A) or runtime ApplicationRunner (Option B). Reasons: idempotent (Liquibase tracks the changeset), declarative (no custom Java code), integrated with the existing migration pipeline, and the CSVs are version-controlled in `sboot/src/main/resources/db/data/geo/`.
- **`pg_trgm`** PostgreSQL extension for fuzzy autocomplete (typo tolerance). Enabled via `CREATE EXTENSION IF NOT EXISTS pg_trgm;` in the geo-schema changeset. Bundled with PostgreSQL 18.
- **MUI `Autocomplete`** + **react-query** + **300ms debounce** for the frontend autocomplete component. Re-uses existing patterns from `frontend/src/pages/CompanyProfilePage.tsx` countries autocomplete.
- **Spring `@Scheduled` cron `0 0 3 * * *` UTC** for sitemap regen. No new infra (no Quartz, no JobRunr) — `@EnableScheduling` is already on.
- **`CREATE INDEX CONCURRENTLY`** for the new partial-unique `(company_id, slug)` constraint, keeping PROD writes unblocked. Wraps in `<changeSet runInTransaction="false">` per Wave 29's pattern.
- **No external geocoding API.** Hard-stopped per spec.
- **No build-time fetch of GeoNames.** Tooling is annual-manual; CSVs are committed.

---

## 2. Modules Touched

### Backend (Gradle modules + packages)

| Module | Path | Change |
|---|---|---|
| `backend` | `com.interviewme.geo.model.GeoCountry` (new) | JPA entity. |
| `backend` | `com.interviewme.geo.model.GeoAdmin1` (new) | JPA entity. |
| `backend` | `com.interviewme.geo.model.GeoCity` (new) | JPA entity. |
| `backend` | `com.interviewme.geo.repository.GeoCountryRepository` (new) | Spring Data JPA + custom `@Query` for autocomplete. |
| `backend` | `com.interviewme.geo.repository.GeoAdmin1Repository` (new) | Same. |
| `backend` | `com.interviewme.geo.repository.GeoCityRepository` (new) | Same — includes population-weighted prefix + trigram fuzzy queries. |
| `backend` | `com.interviewme.geo.service.GeoLocationService` (new) | Autocomplete + cascade lookup. |
| `backend` | `com.interviewme.geo.controller.LocationAutocompleteController` (new) | REST endpoints under `/api/v1/locations/*`. |
| `backend` | `com.interviewme.model.SlugHistory` (new) | JPA entity. |
| `backend` | `com.interviewme.repository.SlugHistoryRepository` (new) | Spring Data JPA. |
| `backend` | `com.interviewme.service.SlugHistoryService` (new) | Insert old slug on rename + lookup for redirect. |
| `backend` | `com.interviewme.service.JobPostingService` (existing) | Add `renameSlug(jobId, newSlug, principal)` + `checkSlugAvailability(slug, companyId, excludeJobId)` + `resolveBySlug(companySlug, jobSlug)` overload. |
| `backend` | `com.interviewme.controller.JobPostingController` (existing) | Add `PATCH /api/v1/jobs/{id}/slug` + `GET /api/v1/jobs/check-slug`. |
| `backend` | `com.interviewme.controller.PublicJobFitController` (existing) | Add `/api/public/jobs/{companySlug}/{jobSlug}` route variants; keep legacy `/api/public/jobs/{slug}` returning 301 for 30d. |
| `backend` | `com.interviewme.service.CompanyService` (existing) | Add `companySlugFrozen(companyId)` check + reject PATCH when first PUBLIC job exists. |
| `backend` | `com.interviewme.controller.SitemapController` (new — or under existing public controller) | `GET /sitemap.xml` regenerated nightly. |
| `backend` | `com.interviewme.config.SitemapScheduler` (new) | `@Scheduled` job rewriting cached sitemap. |
| `backend` | `com.interviewme.model.JobPosting` (existing) | Add nullable `country_iso2`, `admin1_code`, `city_geonames_id`, `latitude`, `longitude`. |
| `backend` | `com.interviewme.model.Profile` (existing) | Same 5 nullable columns. |
| `backend` | `com.interviewme.model.Company` (existing) | Same 5 nullable columns. |
| `sboot` | `db/changelog/*.xml` (4 new migrations) | See §4. |
| `sboot` | `db/data/geo/{countries,admin1,cities15000}.csv` (new resources) | Built by `tooling/geonames-import.{py,sh}`. |
| `sboot` | `db.changelog-master.yaml` (existing) | Add 4 `<include>` entries in chronological order. |

### Frontend (`frontend/src/`)

| Path | Change |
|---|---|
| `App.tsx` | Add `<Route path="/jobs/:companySlug/:jobSlug" element={<PublicJobPage />} />`. Replace existing `<Route path="/jobs/:slug" />` with `<LegacyJobRedirect />`. |
| `pages/PublicJobPage.tsx` | Read `useParams` for both segments; emit JSON-LD; canonical `<link rel="canonical">`. |
| `pages/LegacyJobRedirect.tsx` (NEW, ≤80 lines) | Calls `GET /api/public/jobs/{slug}/resolve` → `{ companySlug, jobSlug }`; `<Navigate to={canonical} replace />`. |
| `pages/JobPostingFormPage.tsx` | Wire `LocationAutocompleteInput`; expose editable slug field with real-time check via react-query; canonical URL preview line. |
| `pages/JobPostingListPage.tsx` | Render canonical hierarchical URL in cards. |
| `pages/CompanyProfilePage.tsx` | Wire `LocationAutocompleteInput`; freeze companySlug field once first public job exists (server enforces; UI gets `frozen` flag from `GET /api/v1/company/profile`). |
| `pages/ProfileEditorPage.tsx` | Wire `LocationAutocompleteInput`. |
| `components/location/LocationAutocompleteInput.tsx` (NEW, ≤300 lines) | MUI Autocomplete + react-query + debounce. |
| `components/location/LocationAttribution.tsx` (NEW, ~30 lines) | Footer note. |
| `components/PublicLayout.tsx` (existing) | Mount `<LocationAttribution />` in footer. |
| `api/locationApi.ts` (NEW) | `getAutocomplete`, `getCountries`, `getAdmin1`. |
| `api/jobsApi.ts` (existing) | Add `renameSlug`, `checkSlug`. |
| `locales/{en,pt-BR}/location.json` (NEW) | i18n keys. |
| `locales/{en,pt-BR}/jobs.json` (existing) | Add slug-edit + URL-preview keys. |
| `locales/{en,pt-BR}/company.json` (existing) | Add companySlug-frozen tooltip. |
| `i18n.ts` (existing) | Register `location` namespace. |

### Tooling

| Path | Change |
|---|---|
| `tooling/geonames-import.py` (NEW, optional fallback to `.sh`) | Downloads + transforms GeoNames TSV → committable CSVs. |
| `tooling/GEONAMES-LICENSE.txt` (NEW) | CC BY 4.0 license text. |

---

## 3. API Contracts

### `GET /api/v1/locations/autocomplete`
Query params: `q` (required, ≥2 chars), `type` (`city|admin1|country`, default `city`), `country` (optional ISO2 to scope), `lang` (`en|pt`, default `en`), `limit` (default 10, max 25).
Response (200):
```json
{
  "results": [
    {
      "type": "city",
      "geonamesId": 3448439,
      "name": "São Paulo",
      "asciiName": "Sao Paulo",
      "admin1Code": "SP",
      "admin1Name": "São Paulo",
      "countryIso2": "BR",
      "countryName": "Brazil",
      "population": 12325232,
      "latitude": -23.5475,
      "longitude": -46.63611,
      "displayLabel": "São Paulo, SP, Brazil"
    }
  ]
}
```

### `GET /api/v1/locations/countries`
Returns `{results: [{iso2, iso3, name, continent, ...}]}` — full country list. Cacheable client-side (Cache-Control: max-age=86400).

### `GET /api/v1/locations/admin1?country=BR`
Returns all admin1 regions for the country.

### `GET /api/v1/jobs/check-slug?slug=...&companyId=...&excludeJobId=...`
Auth: `COMPANY_ADMIN`. Tenant-gated (companyId must belong to principal's tenant).
Response: `{available: bool, suggested: string | null}`. The `suggested` is `<slug>-2`, `<slug>-3`, ... up to `<slug>-9` if base is taken.

### `PATCH /api/v1/jobs/{id}/slug`
Auth: `COMPANY_ADMIN`. Tenant-gated.
Body: `{newSlug: "kebab-case-string"}`.
Response (200): updated `JobPostingDto` with new `slug` and new `canonicalUrl`.
Response (409): `{error: "slug_taken", suggested: "..."}` if collision (race past `check-slug`).
Response (403): cross-tenant.
Response (422): invalid slug format (regex `^[a-z0-9](-?[a-z0-9])*$`, max 100 chars).
Side effect: insert into `slug_history` `(jobPostingId, oldSlug, redirectedUntil = NOW + 30d)`.

### `GET /api/public/jobs/{companySlug}/{jobSlug}` (NEW canonical)
Replaces `GET /api/public/jobs/{slug}` for the new URL shape. Returns 200 + `JobPostingDto` (extended with `companySlug`, `companyName`, `canonicalUrl`, structured location fields).

### `GET /api/public/jobs/{slug}/resolve` (NEW, transitional)
Used by `LegacyJobRedirect.tsx`. Looks up either:
1. A live job whose `slug = ?` (legacy single-segment lookup, only works if company is unambiguous — first match by `created_at DESC`).
2. A `slug_history` row with `old_slug = ? AND redirected_until > NOW()`.

Response (200): `{companySlug, jobSlug}`. Response (404): no match (after 30d TTL).

### `GET /sitemap.xml`
Public; cached server-side; regenerated nightly by `SitemapScheduler`. `Cache-Control: max-age=3600`.

### Error model
RFC 7807 `application/problem+json` for 4xx/5xx, matching Wave 21+ pattern.

---

## 4. Liquibase Migrations

Four migrations, in chronological order. All in `src/sboot/src/main/resources/db/changelog/`. All registered in `db.changelog-master.yaml`.

### 4.1 `YYYYMMDDHHMMSS-create-geo-schema.xml`
Creates 3 geo tables + indices + `pg_trgm` extension. Single `runInTransaction="false"` changeset for the `CREATE EXTENSION` line; rest in normal transactional changesets.

```xml
<changeSet id="..." author="im-architect" runInTransaction="false">
    <sql>CREATE EXTENSION IF NOT EXISTS pg_trgm;</sql>
    <rollback>DROP EXTENSION IF EXISTS pg_trgm;</rollback>
</changeSet>
<changeSet id="..." author="im-architect">
    <createTable tableName="geo_country">...</createTable>
    <createTable tableName="geo_admin1">...</createTable>
    <createTable tableName="geo_city">...</createTable>
    <createIndex tableName="geo_admin1" indexName="idx_geo_admin1_country">...</createIndex>
    <createIndex tableName="geo_city" indexName="idx_geo_city_country_admin1">...</createIndex>
    <createIndex tableName="geo_city" indexName="idx_geo_city_population">...</createIndex>
    <sql>CREATE INDEX idx_geo_city_ascii_name_lower ON geo_city (LOWER(ascii_name) text_pattern_ops);</sql>
    <sql>CREATE INDEX idx_geo_city_ascii_name_trgm ON geo_city USING GIN (ascii_name gin_trgm_ops);</sql>
    <rollback>
        <dropTable tableName="geo_city"/>
        <dropTable tableName="geo_admin1"/>
        <dropTable tableName="geo_country"/>
    </rollback>
</changeSet>
```

### 4.2 `YYYYMMDDHHMMSS-load-geo-data.xml`
Three `<loadData>` changesets — countries → admin1 → cities (FK-soft order; cities reference admin1 codes, admin1 references country iso2).

```xml
<changeSet id="...-1" author="im-architect">
    <loadData file="db/data/geo/countries.csv" tableName="geo_country" separator="," quotchar="&quot;">
        <column name="iso2" type="STRING"/>
        <column name="iso3" type="STRING"/>
        <column name="name" type="STRING"/>
        <column name="continent" type="STRING"/>
        <column name="currency_code" type="STRING"/>
        <column name="phone_prefix" type="STRING"/>
    </loadData>
    <rollback><sql>DELETE FROM geo_country;</sql></rollback>
</changeSet>
<changeSet id="...-2" author="im-architect">
    <loadData file="db/data/geo/admin1.csv" tableName="geo_admin1" separator="," quotchar="&quot;">
        <!-- columns: country_iso2, code, name, ascii_name, geonames_id -->
    </loadData>
    <rollback><sql>DELETE FROM geo_admin1;</sql></rollback>
</changeSet>
<changeSet id="...-3" author="im-architect">
    <loadData file="db/data/geo/cities15000.csv" tableName="geo_city" separator="," quotchar="&quot;">
        <!-- columns: geonames_id, country_iso2, admin1_code, name, ascii_name, population, latitude, longitude -->
    </loadData>
    <rollback><sql>DELETE FROM geo_city;</sql></rollback>
</changeSet>
```

CSV files at `src/sboot/src/main/resources/db/data/geo/{countries,admin1,cities15000}.csv` are produced by `tooling/geonames-import.py` and committed.

### 4.3 `YYYYMMDDHHMMSS-create-slug-history.xml`
```xml
<changeSet id="..." author="im-architect">
    <createTable tableName="slug_history">
        <column name="id" type="BIGSERIAL" autoIncrement="true">
            <constraints primaryKey="true" nullable="false"/>
        </column>
        <column name="job_posting_id" type="BIGINT">
            <constraints nullable="false" foreignKeyName="fk_slug_history_job"
                         references="job_posting(id)" deleteCascade="true"/>
        </column>
        <column name="old_slug" type="VARCHAR(100)"><constraints nullable="false"/></column>
        <column name="redirected_until" type="TIMESTAMPTZ"><constraints nullable="false"/></column>
        <column name="created_at" type="TIMESTAMPTZ" defaultValueComputed="NOW()">
            <constraints nullable="false"/>
        </column>
    </createTable>
    <createIndex tableName="slug_history" indexName="idx_slug_history_lookup">
        <column name="old_slug"/><column name="redirected_until"/>
    </createIndex>
    <createIndex tableName="slug_history" indexName="idx_slug_history_job">
        <column name="job_posting_id"/>
    </createIndex>
    <rollback><dropTable tableName="slug_history"/></rollback>
</changeSet>
```

### 4.4 `YYYYMMDDHHMMSS-job-posting-slug-per-company-unique.xml`
**Behavior depends on Wave 29 status — see spec §10.**

Scenario A (Wave 29 already shipped):
```xml
<changeSet id="...-1" author="im-architect" runInTransaction="false">
    <sql>DROP INDEX CONCURRENTLY IF EXISTS uq_job_posting_slug_active;</sql>
    <rollback>
        <sql>CREATE UNIQUE INDEX CONCURRENTLY uq_job_posting_slug_active ON job_posting (slug) WHERE deleted_at IS NULL;</sql>
    </rollback>
</changeSet>
<changeSet id="...-2" author="im-architect" runInTransaction="false">
    <sql>CREATE UNIQUE INDEX CONCURRENTLY uq_job_posting_company_slug_active ON job_posting (company_id, slug) WHERE deleted_at IS NULL;</sql>
    <rollback><sql>DROP INDEX CONCURRENTLY IF EXISTS uq_job_posting_company_slug_active;</sql></rollback>
</changeSet>
```

Scenario B (Wave 29 NOT yet shipped — Wave 30 absorbs the cleanup): same migration drops `job_posting_slug_key` constraint + `idx_job_posting_slug` and creates the per-company index in one go.

### 4.5 `YYYYMMDDHHMMSS-add-structured-location-to-job-and-profile-and-company.xml`
Adds 5 nullable columns to each of `job_posting`, `profile`, `company`. `<addColumn>` × 3 tables. Rollback drops them.

---

## 5. Build Tooling — `tooling/geonames-import`

### 5.1 Purpose
Convert GeoNames TSV dumps into Liquibase-compatible CSVs committed to `sboot/src/main/resources/db/data/geo/`.

### 5.2 Inputs
- `https://download.geonames.org/export/dump/cities15000.zip` (~3.1MB → ~25MB unzipped)
- `https://download.geonames.org/export/dump/countryInfo.txt` (~31KB)
- `https://download.geonames.org/export/dump/admin1CodesASCII.txt` (~148KB)

### 5.3 Outputs
- `countries.csv` — columns `iso2,iso3,name,continent,currency_code,phone_prefix`
- `admin1.csv` — columns `country_iso2,code,name,ascii_name,geonames_id`
- `cities15000.csv` — columns `geonames_id,country_iso2,admin1_code,name,ascii_name,population,latitude,longitude`

All UTF-8, comma-separated, double-quoted strings, no header row (Liquibase reads positionally).

### 5.4 Implementation choice
**Primary:** `tooling/geonames-import.py` (Python 3.10+, stdlib only — `urllib`, `zipfile`, `csv`).
**Fallback (per `tech-context.md` Windows constraint):** `tooling/geonames-import.sh` (bash + `curl` + `unzip` + `awk`).

The plan picks Python as primary because it's clearer for the data-transformation logic (filtering `feature_class='P'`, joining `admin1` codes to country prefixes, etc.). Fernando runs Linux/Docker (per CLAUDE.md `Platform: linux`) so Python is available. Fallback `.sh` documented for cross-platform contributors.

### 5.5 Run frequency
- Once at Wave 30 implementation (Phase 0).
- Annually thereafter when re-importing fresh GeoNames.
- NOT in CI. NOT in app boot.

### 5.6 Attribution
Tooling writes `tooling/GEONAMES-LICENSE.txt` (CC BY 4.0 full text + link) on each run.

---

## 6. Performance

### 6.1 Autocomplete query (target <50ms p95)

Primary query (prefix match, population-weighted):
```sql
SELECT geonames_id, country_iso2, admin1_code, name, ascii_name, population, latitude, longitude
  FROM geo_city
 WHERE LOWER(ascii_name) LIKE LOWER($1) || '%'
   AND ($2 IS NULL OR country_iso2 = $2)
 ORDER BY population DESC
 LIMIT 10;
```
Uses `idx_geo_city_ascii_name_lower` (BTREE on `LOWER(ascii_name) text_pattern_ops`) for the prefix scan + `idx_geo_city_population` for sort.

Fallback fuzzy query (when prefix returns 0 results — typo tolerance):
```sql
SELECT *, similarity(ascii_name, $1) AS score
  FROM geo_city
 WHERE ascii_name % $1
 ORDER BY score DESC, population DESC
 LIMIT 10;
```
Uses `idx_geo_city_ascii_name_trgm` (GIN trigram).

### 6.2 Materialized view "top 1000 cities" (deferred to v2 if necessary)
If autocomplete p95 breaches 50ms after launch, ship a refreshable matview `geo_city_top1000` (top 1000 by population) and add a router that queries matview first, then falls back to full table. Keep behind a feature flag. **Not in Wave 30 scope.**

### 6.3 Sitemap.xml regeneration
- `@Scheduled(cron = "0 0 3 * * *", zone = "UTC")` — once daily at 03:00 UTC (low-traffic window).
- Query: `SELECT j.id, j.slug, j.updated_at, c.slug FROM job_posting j JOIN company c ON c.id = j.company_id WHERE j.deleted_at IS NULL AND j.status = 'ACTIVE'`.
- Render to a single string; cache in memory + write to `/tmp/sitemap.xml` (or in-memory bean) for the controller to serve.
- For ~10k jobs: <1s wall-clock. Acceptable.

### 6.4 Slug-check race tolerance
The `GET /api/v1/jobs/check-slug` is advisory. The DB unique constraint is the source of truth. PATCH slug returns 409 if a race past check-slug created a collision. UI handles the 409 gracefully (re-runs check-slug, suggests next number).

---

## 7. Test Strategy

### 7.1 Backend integration tests (Junit 5 + Testcontainers)

| Test class | Coverage |
|---|---|
| `GeoLocationServiceIntegrationTest` | AC-1 (seed loaded), AC-2 (autocomplete returns top-N by population), AC-14 (trigram fuzzy). Uses `AbstractIntegrationTest` per Wave 22+ pattern. |
| `JobPostingSlugRenameIntegrationTest` | AC-7 (per-company uniqueness), AC-8 (slug history insert + 30d TTL), AC-9 (check-slug suggested), AC-13 (cross-tenant 403). |
| `LegacySlugRedirectIntegrationTest` | AC-6 (legacy 301 → canonical), 30d TTL boundary. |
| `CompanySlugFreezeIntegrationTest` | AC-12 (409 on slug change with active jobs). |
| `SitemapControllerIntegrationTest` | AC-10 (XML structure, all PUBLIC jobs, canonical URL shape, lastmod). |
| `StructuredLocationPersistIntegrationTest` | AC-3 (structured fields persisted), AC-4 (existing free-text rows untouched). |

### 7.2 Backend unit tests (Mockito)

| Class | Method covered |
|---|---|
| `GeoLocationServiceTest` | `autocomplete()` ranking + filtering. |
| `JobPostingServiceTest` | `renameSlug()`, `checkSlugAvailability()`, `resolveBySlug()`. |
| `SlugHistoryServiceTest` | TTL math + lookup. |

### 7.3 Frontend (Playwright E2E in `interview-me-test-prj`)

| Spec file | Coverage |
|---|---|
| `e2e/src/tests/jobs/job-url-hierarchy.spec.ts` | AC-5 (canonical URL), AC-6 (legacy 301), AC-7 (two companies, same slug). |
| `e2e/src/tests/jobs/job-slug-edit.spec.ts` | AC-8 (rename + alias), AC-9 (real-time check). |
| `e2e/src/tests/locations/autocomplete.spec.ts` | AC-2 (top-N rendered), AC-11 (footer attribution visible). |
| `e2e/src/tests/jobs/structured-location-persist.spec.ts` | AC-3 (selecting suggestion → structured fields saved). |
| `e2e/src/tests/jobs/google-jobs-jsonld.spec.ts` | AC-15 (JSON-LD JobPosting block present + valid). |
| `e2e/src/tests/seo/sitemap.spec.ts` | AC-10 (sitemap.xml contains canonical URLs). |

E2E URL rule from `interview-me-test-prj/CLAUDE.md` Constitution: all paths relative (`page.goto('jobs/sigma/senior-fullstack')` not `/jobs/...`).

### 7.4 Fresh-DB rebuild test (manual gate before merge)

```bash
cd src/others/docker
docker compose down -v          # nukes the volume
docker compose up -d postgres
cd ../../
./gradlew :sboot:bootRun        # runs all migrations including geo-loadData
# Verify: psql -h localhost -p 5432 -U interviewme -d interviewme -c "SELECT count(*) FROM geo_city;"
# Expect: count ≈ 25000
```

---

## 8. Rollout

### 8.1 DEV deploy
1. Confirm Wave 29 status (Scenario A or B from spec §10).
2. Bump `gradle.properties` `appVersion` + `frontend/package.json` `version` (PATCH or MINOR — see Open Q in spec §7). Lean: **MINOR** (`v1.44.x → v1.45.0`) — adds new endpoints + new tables + URL hierarchy is user-visible. SEO transition is a real product change.
3. `cd interview-me-prj && bash buildImage.sh` — builds Docker image with new geo CSVs in resources.
4. `cd interview-me-prj/others/docker && docker compose up -d` — DEV.
5. **Drop+rebuild DEV DB** to test fresh import (geo seed + slug-history + new index).
6. Smoke E2E: `cd e2e && npm run test:smoke`.
7. New E2E suites: `npm run test:jobs && npm run test:locations` (or whatever the test scripts get named).

### 8.2 PROD deploy
1. Wait for DEV smoke green ≥ 24h.
2. **Pre-deploy snapshot** of `job_posting` table (rollback path if anything goes sideways).
3. `cd interview-me-prj && docker compose up -d` (PROD compose).
4. Liquibase auto-runs on container start — geo seed import takes ~10-30s on first boot.
5. Verify `\d job_posting` shows the new partial-unique index `uq_job_posting_company_slug_active`.
6. Verify `SELECT count(*) FROM geo_city;` returns ~25000.
7. Hit `https://apps.fhgomes.com/interviewme-app/sitemap.xml` — should return XML with all PUBLIC jobs.
8. Hit `https://apps.fhgomes.com/interviewme-app/jobs/senior-fullstack-typescript-sigma` — should 301 → `/jobs/sigma-software-group/senior-fullstack-typescript-sigma`.
9. Open Google Search Console → Coverage → expect 0 broken redirects after 24-48h crawl.

### 8.3 Rollback plan
- All Liquibase changesets have `<rollback>`. `liquibase rollbackCount 5` reverts the 5 new changesets.
- Frontend: `git revert` + redeploy previous Docker image. Routing changes are additive; reverting drops `/jobs/:companySlug/:jobSlug` route but the legacy `/jobs/:slug` keeps working because Wave 30 doesn't delete it.

### 8.4 Post-deploy monitoring (4 weeks)
- Sentry: zero `duplicate key value violates unique constraint` on `job_posting`.
- Google Search Console: monitor "Coverage > Excluded > Page with redirect" for the legacy URLs (expected migration spike for ~1 week).
- Logging: `GET /api/v1/locations/autocomplete` p95 latency < 50ms.
- E2E flake rate: <2% on the 6 new specs.

---

## 9. Attribution (CC BY 4.0 — REQUIRED)

GeoNames data is licensed under **Creative Commons Attribution 4.0**. Two attribution surfaces:

1. **Runtime UI:** `LocationAttribution.tsx` mounted in `PublicLayout` footer, on every public page. Text: "Location data © GeoNames" with hyperlink to https://www.geonames.org/.
2. **Repo:** `tooling/GEONAMES-LICENSE.txt` — full CC BY 4.0 license + GeoNames-specific attribution paragraph + link.

Both ship in Wave 30. AC-11 enforces the runtime check.

---

## 10. Constitution Compliance Recap

| Principle | How Wave 30 honors it |
|---|---|
| 1 — Simplicity | Local DB seed, 1 reusable React component, no new infra. |
| 4 — Multi-tenant | `geo_*` is global reference data; `slug_history` joined to tenant via `job_posting`. PATCH slug enforces tenant gate. |
| 7 / 11 — DB Evolution | Liquibase timestamp-based migrations, all with `<rollback>`. |
| 9 / 10 — Modularity | New `com.interviewme.geo` package mirrors existing patterns. Component-per-surface reuse, no duplication. |
| AGENTS.md (multi-tenancy gate) | Every authenticated endpoint does `@PreAuthorize` + service-layer tenant check. |
| AGENTS.md (subpath) | All canonical URLs use `${import.meta.env.BASE_URL}` prefix; sitemap absolute URL includes deployment base. |
| AGENTS.md (`@Transactional`) | Service layer only; controller methods are thin. |
| AGENTS.md (data-testid) | Every new interactive element (`LocationAutocompleteInput`, slug field, URL preview) carries `data-testid`. |

---

**Plan Status:** Draft — ready for `tasks.md` decomposition.
