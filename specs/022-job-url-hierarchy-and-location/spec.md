# Spec 022 — Job URL Hierarchy + Editable Slug + Local Location Autocomplete (Wave 30)

**Wave target:** 30
**Status:** Draft
**Owner:** im-spec-writer + im-pm + im-architect (combined)
**Source:** Fernando direct brief (2026-05-06) — three coherent surface fixes shipped together
**Depends on:** Wave 29 (`specs/021-tech-debt-cleanup`) — partial-unique slug index. See §10.

---

## 0. Design Notes (brainstorm)

### Why these three together
The three asks touch the same public-facing real estate (the job posting URL + the structured fields exposed on it) and the same admin-side editor (the company-admin job form). Shipping them in one wave keeps the URL transition + sitemap regen + JSON-LD `JobPosting` schema upgrade as one coherent SEO event instead of three smaller disturbances.

### URL hierarchy — `/jobs/{companySlug}/{jobSlug}`
- Today: `/interviewme-app/jobs/{global-slug}` — single segment, slug must be globally unique. Two companies that both want to advertise a "Senior Backend Engineer" role collide; the second one gets `senior-backend-engineer-2` which is ugly + leaks signal about competing hiring activity.
- After Wave 30: `/interviewme-app/jobs/{companySlug}/{jobSlug}` — clean hierarchy, mirrors `/companies/{companySlug}` already in PROD, and slug uniqueness becomes per-company (`UNIQUE(company_id, slug) WHERE deleted_at IS NULL`).
- **Backward compat:** the old `/jobs/{slug}` URLs are publicly indexed already (Sigma seed has been live since v1.32). A frontend route `/jobs/:legacySlug` that issues a **301 Moved Permanently** to the canonical hierarchical URL covers external links + SEO transition. The 30-day alias TTL only matters for slugs that change *after* Wave 30 ships (Feature 2 below).
- **companySlug freeze:** once a company has at least one PUBLIC job, its `companySlug` is frozen. PATCH `/api/v1/company/profile` rejects slug change with `409 Conflict + hint`. Avoids cascading redirect chains (`/jobs/oldco/oldjob` → `/jobs/newco/oldjob` → `/jobs/newco/newjob` etc).

### Editable slug — `/api/v1/jobs/{id}/slug` PATCH
- COMPANY_ADMIN can rename a job slug post-creation. Common case: companies with internal job IDs want canonical URLs like `/jobs/sigma/jr-2025-0042` instead of the auto-generated `/jobs/sigma/senior-engineer-x7q9k1`.
- **Real-time check:** `GET /api/v1/jobs/check-slug?slug=foo&companyId=42&excludeJobId=99` → `{ available: bool, suggested: "foo-2" }` with 300ms debounce on the editor.
- **Slug history:** rename creates a row in `slug_history` (`job_posting_id, old_slug, redirected_until`). The old slug 301-redirects to the new canonical URL for 30 days. After TTL, the old URL 404s.
- Preview: editor shows the canonical URL above the input as the user types, so the rename is unambiguous.

### Location autocomplete — local GeoNames seed (CHANGED FROM PHOTON)
- **Decision:** ditch external geocoding (Photon / Nominatim / Mapbox). Seed a public global dataset into our own DB.
- **Source:** [GeoNames.org](https://www.geonames.org/) export dump. License: **CC BY 4.0** — attribution required (footer note "Location data © GeoNames" + link).
- **Dataset cut:** `cities15000` (~25k cities with population ≥ 15k or capital cities) + `countryInfo` (~250 countries) + `admin1CodesASCII` (~4k regions / states). Total uncompressed ~25MB; compressed ZIP totals ~3.3MB.
- **Why cities15000 not 5000/1000:** we serve recruiters and senior candidates. Sub-15k cities are ranked low in autocomplete anyway and dominate disk size for ~zero query value. Quick math from GeoNames dump page: cities500=13M, cities1000=10M, cities5000=5.3M, cities15000=3.1M. Going from 15k→5k is +2.2MB compressed but adds 25k more low-ranked rows that bloat the trigram GIN index.
- **Loading strategy — Option C (Liquibase `loadData`):**
  - Build-time tooling: `tooling/geonames-import.py` (or equivalent shell — see §11 fallback) downloads the three files, preprocesses TSV→CSV with Liquibase-compatible column ordering, writes them to `src/sboot/src/main/resources/geo/{countries,admin1,cities15000}.csv`. Run once when refreshing seed; CSVs are committed.
  - Migration calls `<loadData file="db/data/geo/cities15000.csv" .../>` per file. Idempotent (Liquibase tracks the changeset by ID), transparent in DB-fresh-rebuilds, integrated with the existing migration pipeline.
- **Schema:**
  - `geo_country` (`id` PK, `iso2` UNIQUE, `iso3`, `name`, `continent`, `currency_code`, `phone_prefix`)
  - `geo_admin1` (`id` PK, `country_iso2` FK, `code` (e.g. "SP" for São Paulo state), `name`, `ascii_name`, `geonames_id`)
  - `geo_city` (`id` PK, `geonames_id` UNIQUE, `country_iso2`, `admin1_code`, `name`, `ascii_name`, `population`, `latitude`, `longitude`)
- **Indices:** `geo_city (lower(ascii_name) text_pattern_ops)` for prefix; `pg_trgm` GIN on `ascii_name` for fuzzy ("Sao Pualo" → "São Paulo"); `(country_iso2, admin1_code)` for cascade dropdowns.
- **Search query (population-weighted ranking — bigger cities first):**
  ```sql
  SELECT * FROM geo_city
   WHERE ascii_name ILIKE 'sao%'
   ORDER BY population DESC
   LIMIT 10;
  ```

### Buzz angle (why this matters beyond plumbing)
- URL hierarchy: SEO + the first-impression tell that says "professional company". `linkedin.com/company/sigma/jobs/123` smells corporate; `/jobs/junior-fullstack-2` smells like a side-project.
- Editable slug: companies with internal job IDs (`/jobs/sigma/JR-2025-0042`) get a canonical URL that matches their ATS export. Recruiters paste those in Slack and they don't 404.
- Location autocomplete + structured data: matchmaking quality jumps when "São Paulo" is parsed into `{country: BR, region: SP, city: São Paulo, lat: -23.5, lng: -46.6}` instead of free-text typo "Sao Pualo / SP / brazil". JSON-LD `JobPosting.jobLocation` becomes valid, Google Jobs picks it up, sitemap.xml gets richer.

---

## 1. Overview

### Problem
Three pain points in the job-posting public surface:

1. **Job URLs are flat and slugs are global.** `/interviewme-app/jobs/{slug}` is single-segment with `UNIQUE(slug)` enforced globally. Two companies cannot publish the same role title without slug collision suffixes (`senior-backend-engineer-2`). The URL also doesn't read like a real ATS link — recruiters mistake it for a hobby site.
2. **Slugs are not editable post-creation.** COMPANY_ADMINs cannot align URLs with their internal job IDs (`JR-2025-0042` etc). Once auto-generated, the slug is locked.
3. **Location field is free text.** `JobPosting.location` is `VARCHAR(255)` with no validation, no autocomplete, no structured fields. "Sao Pualo / SP / brazil" and "São Paulo" do not match in candidate-job fit logic. Search by location is impossible. Google Jobs JSON-LD (`schema.org/JobPosting.jobLocation`) requires structured `addressCountry` + `addressRegion` + `addressLocality` — we cannot emit that today.

### Feature summary
Wave 30 ships three coherent changes:

1. **URL hierarchy:** restructure public job URLs to `/interviewme-app/jobs/{companySlug}/{jobSlug}`. Slug uniqueness becomes per-company. 301 redirect from old `/jobs/{slug}` for 30 days, then 404.
2. **Editable slug + alias TTL:** COMPANY_ADMIN can PATCH a job's slug after creation; old slug becomes 30-day alias via new `slug_history` table. Real-time uniqueness check via `GET /api/v1/jobs/check-slug`.
3. **Local location autocomplete (GeoNames seed):** 3 new geo tables (`geo_country`, `geo_admin1`, `geo_city`) seeded from GeoNames cities15000 dump (~25k cities, ~25MB). New `LocationAutocompleteInput` React component used in 4 surfaces (job editor, profile editor, company profile editor, recruiter search filters). Structured location fields (`country_iso2`, `admin1_code`, `city_geonames_id`, `latitude`, `longitude`) saved alongside the existing free-text `location` (preserved for backward compat).

### Target users
- **COMPANY_ADMIN:** posts/edits jobs. Wants clean URLs aligned with their internal IDs. Wants location field to autocomplete instead of accepting any garbage string.
- **Candidates:** browse jobs. Want URLs that look like `linkedin.com/company/sigma/jobs/...`, not `craigslist.org/posting/12345`.
- **Recruiters:** filter candidates by location. Today they cannot meaningfully filter by city because location is free text.
- **Search engines (Google, Bing):** need stable canonical URLs + valid `JobPosting` JSON-LD structured data to surface jobs in Google Jobs.
- **Visitors:** consume the public pages. Get faster autocomplete (microseconds, no external API roundtrip) and SEO-clean URLs.

### Non-goals
- **No real-time geo updates from GeoNames.** Refresh annually via batch tooling; cities don't appear that often. Documented in §11.
- **No reverse geocoding** (lat/lng → city). We only ship forward search (text → city). Reverse geocoding is a future feature for the "near me" filter; not Wave 30.
- **No multi-language city names in v1.** Display ASCII canonical (e.g. "Munich"). Localized variants ("München") deferred to v2 — would need to import `alternateNames.txt` (~600MB), not justified for current ICP.
- **No destructive migration of existing free-text `location`.** Existing rows (Sigma seed and any user-entered jobs/profiles) keep their free-text `location` value untouched; new structured columns are nullable. Backfill is a future opt-in operation.
- **No Photon, Nominatim, Mapbox, or any external geocoding API call.** Hard-stopped — local-only.
- **No premium pricing on autocomplete.** Cost is local-DB cheap; not gated by coins.
- **No edit of `companySlug`** once a company has at least one PUBLIC job (frozen — see §0 design notes).
- **No automated "city merge" UI** (e.g. when admin1 codes change in GeoNames). Manual reseed annually is the contract.

---

## 2. Constitution Compliance

- **Principle 1 (Simplicity):** local DB lookup + 1 React component reused 4 places. No new infrastructure, no external API integration to monitor/budget.
- **Principle 4 (Multi-tenant Architecture):** `geo_*` tables are **global** (not tenant-scoped — they are reference data, like a country list). `slug_history` is tenant-scoped (joined to `job_posting` which already carries `tenant_id`). Cross-tenant slug edit is rejected with 403 (defense-in-depth as per AGENTS.md hard rule).
- **Principle 7 / 11 (Database Evolution):** all schema changes ship as Liquibase changesets with timestamp-based naming + `<rollback>`. The geo seed uses Liquibase `<loadData>` (declarative, idempotent) — see §6.
- **Principle 9 (Modularity):** `LocationAutocompleteInput` is a generic component in `frontend/src/components/`, not duplicated per page. New `GeoLocationService` + `AutocompleteController` follow the existing layered pattern (Controller → Service → Repository).
- **Principle 10 (Modularity):** new backend code lives in `com.interviewme.geo` package, mirroring the existing `com.interviewme.profile` / `com.interviewme.skills` shape. Stays under the 500-line-per-service rule.
- **AGENTS.md hard rule (multi-tenancy gate):** every authenticated endpoint touched (`PATCH /api/v1/jobs/{id}/slug`, `GET /api/v1/jobs/check-slug`) does BOTH `@PreAuthorize("hasRole('COMPANY_ADMIN')")` AND service-layer `job.tenantId == principal.tenantId()` check.
- **AGENTS.md hard rule (subpath deployment):** all redirects + canonical URLs use `import.meta.env.BASE_URL` prefix. Sitemap.xml emits absolute URLs with the deployment base.
- **AGENTS.md hard rule (`@Transactional` boundary):** new services keep `@Transactional` on service layer, not controller. Read endpoints use `@Transactional(readOnly = true)`.

---

## 3. User Stories

1. **COMPANY_ADMIN — clean job URLs.** As a Sigma recruiter, when I publish a "Senior Backend Engineer" role, the public URL is `/jobs/sigma/senior-backend-engineer`, not `/jobs/senior-backend-engineer-x7q9k1`, even if another company also has a "Senior Backend Engineer" job live.
2. **COMPANY_ADMIN — slug aligned with ATS.** As Acme HR, I want my public job URL to be `/jobs/acme/jr-2026-0042` matching my internal job board export, so candidates can correlate the public posting with my ATS.
3. **COMPANY_ADMIN — real-time slug feedback.** As I type a new slug in the editor, I see "✓ Available" or "⚠ Taken — try `jr-2026-0042-2`" within 300ms, before I hit Save.
4. **COMPANY_ADMIN — slug rename keeps old URL alive.** When I rename a job from `senior-engineer` to `senior-platform-engineer`, the old URL `/jobs/sigma/senior-engineer` keeps working for 30 days (301 → new URL), so emails I sent linking the old URL don't 404.
5. **COMPANY_ADMIN — location autocomplete.** When I type "São" in the location field of the job editor, I see a dropdown with São Paulo, BR (~12M); São Bernardo do Campo, BR (~840k); São José dos Campos, BR (~720k); São Luís, BR (~1.1M) — the most populous cities first. Selecting one populates the structured fields and the displayed free-text label.
6. **Candidate — public job URL is hierarchical.** When I land on `/jobs/sigma/senior-backend`, the breadcrumb / page title / Apply CTA is unambiguous about WHICH company this role is at.
7. **Candidate — old shared URL still works.** A friend forwarded me `/jobs/senior-fullstack-typescript-sigma` (the old URL the Sigma seed used for ~3 months). I land on the new canonical URL via 301 redirect; nothing breaks.
8. **Recruiter — filter candidates by location.** As a Sigma recruiter searching `/api/public/v1/candidates/search`, I can filter by `country=BR&admin1=SP&city_geonames_id=3448439` and get only candidates whose structured location matches São Paulo, SP, Brazil — not "São Paulo SP", "saopaulo-br", "Sao Pualo SP", etc.
9. **Search engine — Google Jobs ingestion.** Google's crawler can parse `/jobs/sigma/senior-backend` because the page emits `<script type="application/ld+json">` with valid `schema.org/JobPosting` including `jobLocation.addressCountry/Region/Locality` from the structured fields.
10. **Visitor — autocomplete is fast.** Typing in the location box returns results in <50ms p95 because it's a local-DB hit with a trigram GIN index, not a 200-500ms external API roundtrip.
11. **Platform admin — annual seed refresh.** Once a year I re-run `tooling/geonames-import.py`, commit the regenerated CSVs, ship a single Liquibase changeset that does `loadUpdateData` (replace by `geonames_id` PK), and the catalog is current — no production downtime.
12. **COMPANY_ADMIN — companySlug freeze.** As a recruiter, after I publish my first job at `/jobs/sigma/...`, my "Edit Company Profile" page shows the slug field as read-only with a tooltip "Slug locked — public jobs have been published. Contact support to migrate." This prevents me accidentally breaking every public URL.

---

## 4. Surface Area

### 4.1 Backend — new endpoints

| Method | Path | Auth | Purpose |
|---|---|---|---|
| `GET` | `/api/v1/locations/autocomplete?q={query}&type={city,admin1,country}&country={iso2}&lang={en,pt}&limit=10` | None (rate-limited) | Top N matches ordered by population. |
| `GET` | `/api/v1/locations/countries` | None | Full country list (cached on client). |
| `GET` | `/api/v1/locations/admin1?country={iso2}` | None | All regions/states for a country. |
| `GET` | `/api/v1/jobs/check-slug?slug={slug}&companyId={id}&excludeJobId={id}` | `COMPANY_ADMIN` | `{available: bool, suggested: string \| null}`. |
| `PATCH` | `/api/v1/jobs/{id}/slug` | `COMPANY_ADMIN` | Rename slug; creates `slug_history` row. Tenant-gated. |
| `GET` | `/sitemap.xml` | None | Auto-regenerated nightly with all PUBLIC jobs at canonical URL. |

### 4.2 Backend — endpoints touched (URL hierarchy)

| Method | Path | Change |
|---|---|---|
| `GET` | `/api/public/jobs/{slug}` | DEPRECATED but kept (returns 301 hint). New canonical: `/api/public/jobs/{companySlug}/{jobSlug}`. |
| `GET` | `/api/public/jobs/{companySlug}/{jobSlug}` | NEW. Looks up `WHERE company.slug=? AND job.slug=? AND job.deleted_at IS NULL`. |
| `POST` | `/api/public/jobs/{slug}/chat` | Resolved via legacy slug for 30d; canonical takes companySlug+jobSlug. |
| `POST` | `/api/public/jobs/{slug}/leave-contact` | Same — dual-route during transition. |
| `POST` | `/api/v1/jobs/{slug}/apply` | Dual-route for 30d. |
| `POST` | `/api/v1/jobs/{slug}/fit-from-profile` | Dual-route for 30d. |

Slug resolution helper: `JobPostingService.resolveBySlug(companySlugOrLegacy, jobSlugOrNull)` — handles both legacy single-slug and new hierarchical pairs, plus `slug_history` lookup for renamed slugs within TTL.

### 4.3 Frontend — pages + components

**New components:**
- `frontend/src/components/location/LocationAutocompleteInput.tsx` (≤300 lines) — MUI Autocomplete + react-query + 300ms debounce. Props: `value`, `onChange`, `lang`, `country?`, `placeholder?`, `data-testid`. Emits structured `{ countryIso2, admin1Code, cityGeonamesId, latitude, longitude, displayLabel }`.
- `frontend/src/components/location/LocationAttribution.tsx` (~30 lines) — footer note "Location data © GeoNames" + link to https://www.geonames.org/. Mounted in `PublicLayout` footer.

**Pages touched:**
- `frontend/src/App.tsx` — add `<Route path="/jobs/:companySlug/:jobSlug" element={<PublicJobPage />} />`. Keep `<Route path="/jobs/:legacySlug" element={<LegacyJobRedirect />} />` for 30d.
- `frontend/src/pages/PublicJobPage.tsx` — read `useParams` for both segments; emit JSON-LD structured data including `jobLocation`.
- `frontend/src/pages/LegacyJobRedirect.tsx` (NEW) — calls `GET /api/public/jobs/{legacySlug}/resolve` → `{ companySlug, jobSlug }`, then `<Navigate to={...} replace />`. 30d after Wave 30 ships, this route can return 404 instead.
- `frontend/src/pages/JobPostingFormPage.tsx` — wire `LocationAutocompleteInput` into the location field; surface canonical URL preview above slug input; expose editable slug field with real-time check; POST/PATCH carries structured location fields alongside legacy free-text.
- `frontend/src/pages/JobPostingListPage.tsx` — render canonical hierarchical URL in cards.
- `frontend/src/pages/CompanyProfilePage.tsx` — wire `LocationAutocompleteInput` for company HQ location; freeze companySlug field once first job is published (server enforces, UI reflects).
- `frontend/src/pages/ProfileEditorPage.tsx` — wire `LocationAutocompleteInput` for candidate location.

### 4.4 Database — new tables + migrations

| Migration filename | Contents |
|---|---|
| `YYYYMMDDHHMMSS-create-geo-schema.xml` | `CREATE EXTENSION IF NOT EXISTS pg_trgm;` + `geo_country`, `geo_admin1`, `geo_city` tables + indices (BTREE + GIN trigram). |
| `YYYYMMDDHHMMSS-load-geo-data.xml` | 3 × Liquibase `<loadData>` from `db/data/geo/{countries,admin1,cities15000}.csv`. |
| `YYYYMMDDHHMMSS-create-slug-history.xml` | `slug_history` (id, job_posting_id FK, old_slug, redirected_until, created_at). |
| `YYYYMMDDHHMMSS-job-posting-slug-per-company-unique.xml` | **DEPENDS on Wave 29.** Drop `uq_job_posting_slug_active` (Wave 29's index), create `uq_job_posting_company_slug_active ON job_posting (company_id, slug) WHERE deleted_at IS NULL` (CONCURRENTLY). See §10. |
| `YYYYMMDDHHMMSS-add-structured-location-to-job-and-profile-and-company.xml` | Add nullable columns `country_iso2`, `admin1_code`, `city_geonames_id`, `latitude`, `longitude` to `job_posting`, `profile`, `company`. Existing `location` VARCHAR(255) preserved as-is. |

All FKs to `geo_*` tables are **soft references via columns** (not FK constraints) because reseed could re-key rows. We document this and add CHECK-style validation in the service layer.

### 4.5 SEO — sitemap + JSON-LD

- `GET /sitemap.xml` (regenerated nightly @Scheduled `0 0 3 * * *` UTC) — emits all PUBLIC jobs at `https://apps.fhgomes.com/interviewme-app/jobs/{companySlug}/{jobSlug}` with `<lastmod>` from `job.updatedAt`.
- `PublicJobPage.tsx` emits `<script type="application/ld+json">` with `schema.org/JobPosting`:
  ```json
  {
    "@context":"https://schema.org",
    "@type":"JobPosting",
    "title":"Senior Backend Engineer",
    "datePosted":"2026-05-06",
    "hiringOrganization":{"@type":"Organization","name":"Sigma","sameAs":"https://apps.fhgomes.com/interviewme-app/companies/sigma"},
    "jobLocation":{"@type":"Place","address":{"@type":"PostalAddress","addressCountry":"BR","addressRegion":"SP","addressLocality":"São Paulo"}}
  }
  ```
- Footer attribution: "Location data © GeoNames" mounted on every public layout via `LocationAttribution`.

### 4.6 i18n

New keys in `frontend/src/locales/{en,pt-BR}/`:
- `location.json` — autocomplete placeholder, no-results, attribution text
- `jobs.json` — slug edit field labels, "URL preview", "Slug taken — try X", canonical URL helper text
- `company.json` — companySlug-frozen tooltip

---

## 5. Acceptance Criteria

### Geo seed + autocomplete
- **AC-1:** On first boot of a fresh DB, the geo Liquibase migrations run successfully and populate ~250 countries, ~4k admin1 regions, ~25k cities. Subsequent boots skip the load (Liquibase changeset tracking).
- **AC-2:** `GET /api/v1/locations/autocomplete?q=são&type=city&limit=10` returns the top 10 matches ordered by `population DESC` in **<50ms p95** (DEV environment, hot cache). The first result is São Paulo, BR (population ~12M).
- **AC-3:** Selecting an autocomplete suggestion in any of the 4 wired surfaces (`JobPostingFormPage`, `ProfileEditorPage`, `CompanyProfilePage`, `JobPostingListPage` filters) populates structured fields (`country_iso2`, `admin1_code`, `city_geonames_id`, `latitude`, `longitude`) on the entity and saves them alongside the legacy free-text `location`.
- **AC-4:** Existing rows with free-text-only `location` (no structured fields) remain valid — the API returns them unchanged, the UI displays the free text, no destructive migration is applied.
- **AC-11:** Footer of every public page (`/`, `/jobs/...`, `/p/...`, `/companies/...`) displays "Location data © GeoNames" with a hyperlink to https://www.geonames.org/. Verified by smoke E2E.
- **AC-14:** Trigram fuzzy search: `GET /api/v1/locations/autocomplete?q=Sao Pualo&type=city` returns São Paulo as top result (typo tolerance via pg_trgm GIN).

### URL hierarchy
- **AC-5:** Canonical public job URL is `/interviewme-app/jobs/{companySlug}/{jobSlug}`. `PublicJobPage` resolves both segments; `<title>` includes company name.
- **AC-6:** GET `/interviewme-app/jobs/senior-fullstack-typescript-sigma` (legacy single-segment) issues HTTP 301 to `/interviewme-app/jobs/sigma-software-group/senior-fullstack-typescript-sigma`. Verified for 30 days post-deploy; after that, returns 404.
- **AC-7:** Two companies (Sigma + Acme) can each have a job slugged `senior-engineer` simultaneously. `GET /jobs/sigma/senior-engineer` and `GET /jobs/acme/senior-engineer` return distinct jobs. The DB unique constraint is `(company_id, slug) WHERE deleted_at IS NULL`.

### Editable slug
- **AC-8:** `PATCH /api/v1/jobs/{id}/slug` with `{newSlug: "jr-2026-0042"}` succeeds for COMPANY_ADMIN of the owning tenant, creates a row in `slug_history` with `old_slug=<previous>`, `redirected_until=NOW()+30d`. Old URL `/jobs/sigma/<old-slug>` returns 301 to new URL until `redirected_until` passes; after that, 404.
- **AC-9:** `GET /api/v1/jobs/check-slug?slug=senior-engineer&companyId=42&excludeJobId=99` returns `{available: false, suggested: "senior-engineer-2"}` when the slug is taken by a non-deleted job in the same company. Returns `{available: true, suggested: null}` when free.
- **AC-13:** Cross-tenant 403 — COMPANY_ADMIN of tenant X attempting to PATCH slug of a job owned by tenant Y receives 403, not 404. Verified by integration test with a malicious-tenant token.

### SEO
- **AC-10:** `GET /sitemap.xml` returns valid sitemap.xml with all PUBLIC (non-deleted, status=ACTIVE) jobs at canonical hierarchical URLs. `<lastmod>` tag matches `job.updatedAt`. Sitemap is regenerated nightly @ 03:00 UTC by `@Scheduled` job.
- **AC-15:** Public job page emits valid JSON-LD `JobPosting` with `jobLocation.address.addressCountry/Region/Locality` populated when structured location is set; falls back to free-text `addressLocality` only when structured is null.

### companySlug freeze
- **AC-12:** `PATCH /api/v1/company/profile` with `{slug: "newslug"}` returns 409 Conflict + body `{error: "company_slug_frozen", hint: "Slug is frozen because PUBLIC jobs are live. Contact support."}` when at least one PUBLIC (non-deleted, status=ACTIVE) job exists for the company. The frontend displays the slug field as read-only with a tooltip.

---

## 6. Data Model

### 6.1 New tables

```sql
-- geo_country: ~250 rows
CREATE TABLE geo_country (
    id BIGSERIAL PRIMARY KEY,
    iso2 CHAR(2) NOT NULL UNIQUE,
    iso3 CHAR(3),
    name VARCHAR(120) NOT NULL,
    continent CHAR(2),
    currency_code CHAR(3),
    phone_prefix VARCHAR(8)
);

-- geo_admin1: ~4k rows
CREATE TABLE geo_admin1 (
    id BIGSERIAL PRIMARY KEY,
    country_iso2 CHAR(2) NOT NULL,
    code VARCHAR(20) NOT NULL,           -- e.g. "SP" for São Paulo state
    name VARCHAR(200) NOT NULL,
    ascii_name VARCHAR(200) NOT NULL,
    geonames_id BIGINT UNIQUE,
    UNIQUE (country_iso2, code)
);
CREATE INDEX idx_geo_admin1_country ON geo_admin1 (country_iso2);

-- geo_city: ~25k rows
CREATE TABLE geo_city (
    id BIGSERIAL PRIMARY KEY,
    geonames_id BIGINT NOT NULL UNIQUE,
    country_iso2 CHAR(2) NOT NULL,
    admin1_code VARCHAR(20),
    name VARCHAR(200) NOT NULL,
    ascii_name VARCHAR(200) NOT NULL,
    population BIGINT NOT NULL DEFAULT 0,
    latitude NUMERIC(9,6),
    longitude NUMERIC(9,6)
);
CREATE INDEX idx_geo_city_country_admin1 ON geo_city (country_iso2, admin1_code);
CREATE INDEX idx_geo_city_population ON geo_city (population DESC);
CREATE INDEX idx_geo_city_ascii_name_lower ON geo_city (LOWER(ascii_name) text_pattern_ops);
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX idx_geo_city_ascii_name_trgm ON geo_city USING GIN (ascii_name gin_trgm_ops);

-- slug_history: tenant-scoped via job_posting FK
CREATE TABLE slug_history (
    id BIGSERIAL PRIMARY KEY,
    job_posting_id BIGINT NOT NULL REFERENCES job_posting(id) ON DELETE CASCADE,
    old_slug VARCHAR(100) NOT NULL,
    redirected_until TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_slug_history_lookup ON slug_history (old_slug, redirected_until);
CREATE INDEX idx_slug_history_job ON slug_history (job_posting_id);
```

### 6.2 Existing tables — added columns (all nullable)

`job_posting`, `profile`, `company` all gain:
- `country_iso2 CHAR(2)`
- `admin1_code VARCHAR(20)`
- `city_geonames_id BIGINT`
- `latitude NUMERIC(9,6)`
- `longitude NUMERIC(9,6)`

Existing `location VARCHAR(255)` preserved.

### 6.3 Constraint changes

- **DROP:** `uq_job_posting_slug_active` (Wave 29's partial unique on `slug WHERE deleted_at IS NULL`).
- **CREATE:** `uq_job_posting_company_slug_active ON job_posting (company_id, slug) WHERE deleted_at IS NULL` — `CREATE INDEX CONCURRENTLY`, separate `runInTransaction="false"` changeset.

---

## 7. Open Questions for Fernando (with leans)

1. **cities15000 vs cities5000 — disk vs coverage tradeoff.** *Lean: cities15000 (~25MB).* Sub-15k cities are noise in autocomplete ranking; population-weighting already pushes them to the bottom, but they bloat the GIN trigram index by 4x (cities5000=50k rows, cities15000=25k rows). If a user complains they can't find their hometown, we can ship cities5000 in a follow-up.
2. **Refresh strategy for GeoNames data.** *Lean: annual manual rebuild via `tooling/geonames-import.py`.* Cities almost never appear; the bulk update would be admin1 code re-keys (rare, regional reorganizations). A nightly cron reseed is overkill and risks accidentally breaking referential integrity (e.g. a city's `geonames_id` changing).
3. **Multi-language city names ("Munich" vs "München" vs "ミュンヘン").** *Lean: store ASCII canonical only in v1.* GeoNames `alternateNames.txt` is ~600MB, would multiply DB footprint by ~25x. Defer until a real user reports they can't search in their language. Frontend can localize the displayed label via a stripped-down i18n map for the top 50 cities if needed (manual list).
4. **companySlug freeze — strict or with admin override?** *Lean: strict (no override path in v1).* Adding admin override surfaces design questions (who's "support", what's the audit trail, do we cascade-redirect old company URLs?) we shouldn't tackle in Wave 30. The error message hints at "Contact support"; manual SQL is the v1 escape hatch.
5. **Show population number in autocomplete dropdown?** *Lean: NO.* Visual noise; ranking is implicit. Show only `{name}, {region}, {country}` (e.g. "São Paulo, SP, Brazil"). Power users can sort by population via the explicit search filters in `/api/v1/locations/autocomplete?orderBy=population` (kept default).

---

## 8. Risks (with mitigations)

- **R-1: GeoNames CSV import slow on first boot.** ~25k rows × 3 files via Liquibase `<loadData>` could take 10-30s on a cold container. **Mitigation:** import only runs once per DB lifecycle (Liquibase tracks the changeset). On DEV/PROD, this happens once at first deploy of Wave 30. If wall-clock is unacceptable on first boot, fall back to ApplicationRunner-async path (Option B in design notes).
- **R-2: Postgres trigram extension required.** `pg_trgm` is bundled with PostgreSQL 18 but must be explicitly enabled (`CREATE EXTENSION`). **Mitigation:** Liquibase changeset issues `CREATE EXTENSION IF NOT EXISTS pg_trgm;` before creating the GIN index. Fallback if extension is unavailable: use `LOWER(ascii_name) text_pattern_ops` BTREE for prefix-only search (acceptable degradation; loses fuzzy typo tolerance).
- **R-3: 25MB seed data inflates Docker image / container memory.** CSVs ship inside `sboot/src/main/resources/geo/`. **Mitigation:** load from resources once at migration time, then GC. Not held in JVM heap after import. Image size grows by ~3MB compressed (Spring Boot fat-jar gzips resources). Acceptable.
- **R-4: SEO impact during URL transition.** Google has indexed the legacy single-segment URLs since v1.32 (Sigma seed). Mass URL change = potential ranking dip. **Mitigation:** 301 (permanent) redirect from legacy URLs preserves PageRank; sitemap.xml regenerated immediately with canonical URLs; announce in changelog. Monitor Google Search Console post-deploy for 4 weeks.
- **R-5: Wave 29 not yet merged when Wave 30 ships.** Wave 30 depends on Wave 29's `uq_job_posting_slug_active` index existing, then drops it and creates the per-company variant. **Mitigation:** see §10 — Wave 30 detects Wave 29's index and absorbs both DDL changes in a single migration if needed. Coordinate with Wave 29 owner before merging.
- **R-6: companySlug freeze breaks an existing company that needs to rename.** Sigma already has 1 PUBLIC job; freeze is retroactive. **Mitigation:** the freeze applies to attempts to *change* slug; existing companies' slugs stay. The 409 only fires on explicit edit.

---

## 9. Out of Scope (explicit)

- Reverse geocoding (lat/lng → city) — future "near me" filter.
- Multi-language alternateNames (~600MB, deferred).
- Admin override for companySlug freeze (manual SQL is v1 escape hatch).
- Cascade redirect for company slug change (would require company `slug_history` table — defer).
- Migration of existing free-text `location` values to structured fields (backfill is opt-in per user).
- Automated CI re-run of `tooling/geonames-import.py` (manual annual is contract).
- Photon, Nominatim, Mapbox, Google Places, or any external geocoding API.
- Coin gating of autocomplete API (it's free; cost is local-DB cheap).
- Ranking by user's IP-geolocation proximity (not Wave 30; would need a GeoIP DB).

---

## 10. Wave 29 Dependency

Wave 30 depends on Wave 29 (`specs/021-tech-debt-cleanup`) shipping the partial-unique slug index `uq_job_posting_slug_active ON job_posting (slug) WHERE deleted_at IS NULL`.

**Two scenarios:**

### Scenario A — Wave 29 already shipped before Wave 30
Wave 30's migration `YYYYMMDDHHMMSS-job-posting-slug-per-company-unique.xml`:
1. `DROP INDEX CONCURRENTLY IF EXISTS uq_job_posting_slug_active;`
2. `CREATE UNIQUE INDEX CONCURRENTLY uq_job_posting_company_slug_active ON job_posting (company_id, slug) WHERE deleted_at IS NULL;`

Each in its own `runInTransaction="false"` changeset. Rollback inverts (drop new + recreate Wave 29's index).

### Scenario B — Wave 29 has NOT shipped before Wave 30 (race condition)
Wave 30 absorbs Wave 29's slug-fix scope into its own migration:
1. `ALTER TABLE job_posting DROP CONSTRAINT IF EXISTS job_posting_slug_key;`
2. `DROP INDEX CONCURRENTLY IF EXISTS idx_job_posting_slug;` (the Wave 29 cleanup target)
3. `CREATE UNIQUE INDEX CONCURRENTLY uq_job_posting_company_slug_active ON job_posting (company_id, slug) WHERE deleted_at IS NULL;`

In this scenario, Wave 30 obsoletes Wave 29's slug-fix changeset. The plan.md will codify a check in Phase 1 that probes for Wave 29's index before deciding which migration variant to ship.

**Coordination contract:** before merging Wave 30 to main, the Wave 30 implementer:
1. Confirms with Wave 29 owner whether Wave 29 has merged.
2. Picks Scenario A or B accordingly.
3. Documents the choice in the migration's `<changeSet>` author/comment block.

This dependency does NOT block Wave 30 spec/plan/tasks authoring (this document) — only the implementation phase needs to know which scenario applies.

---

## 11. Tooling — `tooling/geonames-import.py` (build-time)

**Out of repository write zone for this spec.** Implementer creates this file in plan + tasks. Spec only documents what it does:

- Downloads `cities15000.zip`, `countryInfo.txt`, `admin1CodesASCII.txt` from `https://download.geonames.org/export/dump/`.
- Unzips `cities15000.zip` → `cities15000.txt` (TSV).
- Filters columns + reorders to match the Liquibase `<loadData>` column order specified in `YYYYMMDDHHMMSS-load-geo-data.xml`.
- Writes `src/sboot/src/main/resources/db/data/geo/{countries,admin1,cities15000}.csv` with UTF-8, comma-separated, properly quoted.
- Run frequency: **once on initial Wave 30 implementation; annually thereafter for refresh.**
- **Fallback if Python unavailable on dev machine** (per `tech-context.md` Windows constraint): bash + `awk`/`csvkit` script in `tooling/geonames-import.sh`. Either is acceptable; tasks file picks one.
- Output CSVs are **committed to repo**, not gitignored. Liquibase `<loadData>` reads them as classpath resources at migration time.

CC BY 4.0 attribution requirement: a `tooling/GEONAMES-LICENSE.txt` is shipped alongside the importer, and the runtime footer (`LocationAttribution.tsx`) carries the same notice.

---

## 12. Success Metrics

- **Adoption (4 weeks post-deploy):**
  - ≥80% of new job postings created via the editor use the structured location autocomplete (vs. typing free text).
  - ≥3 companies have used the editable-slug feature (renamed at least one job slug).
- **Quality:**
  - Zero `duplicate key value violates unique constraint` Sentry events on `job_posting` slug — measured against Wave 21–29 baseline.
  - 0 broken legacy job URLs in Google Search Console "Coverage" report (301 chains all resolve to canonical 200).
- **SEO:**
  - Google Jobs ingestion: at least 1 job from Interview Me appears in Google's "Jobs" rich result within 4 weeks (track via Search Console "Performance > Search appearance: Jobs").
- **Performance:**
  - p95 of `GET /api/v1/locations/autocomplete` < 50ms on DEV environment with hot connection pool.

---

**Wave target:** 30
**Personas affected:** COMPANY_ADMIN (primary), candidates, recruiters, search engines, visitors
**Stories:** 12
**Open questions for Fernando:** 5 (all with leans)
**Acceptance criteria:** 15
**Risks:** 6
