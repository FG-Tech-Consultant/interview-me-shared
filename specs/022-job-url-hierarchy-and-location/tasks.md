# Tasks 022 — Job URL Hierarchy + Editable Slug + Local Location Autocomplete (Wave 30)

**Spec:** `specs/022-job-url-hierarchy-and-location/spec.md`
**Plan:** `specs/022-job-url-hierarchy-and-location/plan.md`
**Wave target:** 30

**Complexity legend:** S = ≤30 min, M = ½-1 day, L = >1 day.
**Dependency syntax:** `[depends: T#]` means must complete after referenced task. `[parallel-safe with: T#]` means can run concurrently.

**Wall-clock estimate:** 4-5 dev-days (single agent) or 2-3 days with 2 agents working parallel-safe groups. Total: **31 tasks across 6 phases**.

---

## Phase 0 — Build Tooling (Geo seed CSV generation)

Goal: produce the 3 GeoNames CSVs and commit them under `sboot/src/main/resources/db/data/geo/`. This phase has no production-code dependencies and can start before any other phase.

| # | Task | Complexity | Files touched | Dependencies |
|---|---|---|---|---|
| **T01** | Write `tooling/geonames-import.py` (Python 3.10+, stdlib only). Downloads `cities15000.zip`, `countryInfo.txt`, `admin1CodesASCII.txt` from `https://download.geonames.org/export/dump/`. Unzips, filters columns, joins admin1 codes with country prefixes, emits `countries.csv`, `admin1.csv`, `cities15000.csv`. Output paths configurable via `--out-dir` flag. | M | `tooling/geonames-import.py` (new) | none |
| **T02** | Run `tooling/geonames-import.py --out-dir src/sboot/src/main/resources/db/data/geo/`. Verify ~250 rows in `countries.csv`, ~4k in `admin1.csv`, ~25k in `cities15000.csv`. Spot-check São Paulo BR is present with population ~12M. | S | `src/sboot/src/main/resources/db/data/geo/{countries,admin1,cities15000}.csv` (new committed CSVs) | T01 |
| **T03** | Write `tooling/GEONAMES-LICENSE.txt` (CC BY 4.0 license text + attribution paragraph linking https://www.geonames.org/). Add to repo. | S | `tooling/GEONAMES-LICENSE.txt` (new) | none, [parallel-safe with: T01, T02] |
| **T04** | (OPTIONAL) Write `tooling/geonames-import.sh` fallback (curl + unzip + awk) for cross-platform contributors per `tech-context.md` Windows constraint. | S | `tooling/geonames-import.sh` (new) | T01, [parallel-safe with: T02, T03] |

**Phase 0 group:** T01 → T02 (sequential), T03 + T04 parallel.

---

## Phase 1 — Geo Schema + Slug History (Liquibase migrations)

Goal: create geo tables, slug_history table, partial-unique index, structured location columns. Verify on fresh DB.

| # | Task | Complexity | Files touched | Dependencies |
|---|---|---|---|---|
| **T05** | Create `YYYYMMDDHHMMSS-create-geo-schema.xml` — `CREATE EXTENSION pg_trgm` (in `runInTransaction="false"` changeset) + `geo_country` + `geo_admin1` + `geo_city` tables + 5 indices (BTREE, GIN trigram, population sort, country_admin1 cascade, lower-prefix). Include `<rollback>`. Add `<include>` to `db.changelog-master.yaml`. | M | `src/sboot/src/main/resources/db/changelog/<ts>-create-geo-schema.xml` (new), `db.changelog-master.yaml` (edit) | none |
| **T06** | Create `YYYYMMDDHHMMSS-load-geo-data.xml` — three `<loadData>` changesets in order: countries → admin1 → cities. Reads CSVs from `db/data/geo/` (committed in Phase 0). Each with `<rollback><sql>DELETE FROM ...</sql></rollback>`. Add to master. | M | `src/sboot/src/main/resources/db/changelog/<ts>-load-geo-data.xml` (new), `db.changelog-master.yaml` (edit) | T02, T05 |
| **T07** | Create `YYYYMMDDHHMMSS-create-slug-history.xml` — `slug_history` table with FK to `job_posting`, 2 indices, `<rollback>`. Add to master. | S | `src/sboot/src/main/resources/db/changelog/<ts>-create-slug-history.xml` (new), `db.changelog-master.yaml` (edit) | none, [parallel-safe with: T05, T06] |
| **T08** | Create `YYYYMMDDHHMMSS-job-posting-slug-per-company-unique.xml`. **First check Wave 29 status** (look at `db.changelog-master.yaml` for `*partial-unique*` migration from spec 021). Pick Scenario A or B per spec §10. Use `runInTransaction="false"` for `CREATE INDEX CONCURRENTLY`. Document chosen scenario in changeset comment. Add to master. | M | `src/sboot/src/main/resources/db/changelog/<ts>-job-posting-slug-per-company-unique.xml` (new), `db.changelog-master.yaml` (edit) | T07 (chronological order), Wave 29 coordination |
| **T09** | Create `YYYYMMDDHHMMSS-add-structured-location-to-job-and-profile-and-company.xml` — `<addColumn>` × 3 tables (`job_posting`, `profile`, `company`) × 5 columns (`country_iso2`, `admin1_code`, `city_geonames_id`, `latitude`, `longitude`). All nullable. Rollback drops them. Add to master. | M | `src/sboot/src/main/resources/db/changelog/<ts>-add-structured-location-*.xml` (new), `db.changelog-master.yaml` (edit) | T08 (chronological) |
| **T10** | Fresh-DB rebuild verification: `cd src/others/docker && docker compose down -v && docker compose up -d postgres && cd ../../../ && ./gradlew :sboot:bootRun`. Confirm migrations succeed, `SELECT count(*) FROM geo_city;` ≈ 25000, `\d job_posting` shows new partial-unique index. Document elapsed time. | S | (verification only) | T05–T09 |

**Phase 1 group:** T05 ‖ T07 (parallel) → T06 (after T05+T02) → T08 (after T07) → T09 (after T08) → T10 (after all).

---

## Phase 2 — Backend Services + Endpoints

Goal: implement geo autocomplete + slug rename + slug history + URL hierarchy resolution + companySlug freeze. After Phase 1.

| # | Task | Complexity | Files touched | Dependencies |
|---|---|---|---|---|
| **T11** | Create JPA entities + repositories: `GeoCountry`, `GeoAdmin1`, `GeoCity`, `SlugHistory`. Place under `com.interviewme.geo.model` and `com.interviewme.model.SlugHistory`. Use `@Entity`, records-style accessors via Lombok `@Data`. | M | `src/backend/src/main/java/com/interviewme/geo/model/Geo*.java` (new × 3), `src/backend/src/main/java/com/interviewme/model/SlugHistory.java` (new) | T10 |
| **T12** | Create repositories: `GeoCountryRepository`, `GeoAdmin1Repository`, `GeoCityRepository` (with custom `@Query` for prefix + trigram fuzzy queries), `SlugHistoryRepository`. | M | `src/backend/src/main/java/com/interviewme/geo/repository/*.java` (new × 3), `src/backend/src/main/java/com/interviewme/repository/SlugHistoryRepository.java` (new) | T11 |
| **T13** | Create `GeoLocationService` — `autocomplete(query, type, country, limit)` + `listCountries()` + `listAdmin1ByCountry(iso2)`. Population-weighted ranking. Falls back to trigram fuzzy when prefix returns 0 results. `@Transactional(readOnly = true)`. | M | `src/backend/src/main/java/com/interviewme/geo/service/GeoLocationService.java` (new) | T12 |
| **T14** | Create `LocationAutocompleteController` — REST endpoints under `/api/v1/locations/{autocomplete,countries,admin1}`. Use `@Transactional(readOnly = true)` on GETs. Add input validation (`q` ≥ 2 chars, `limit` 1-25). | S | `src/backend/src/main/java/com/interviewme/geo/controller/LocationAutocompleteController.java` (new) | T13 |
| **T15** | Create `SlugHistoryService` — `recordOldSlug(jobPostingId, oldSlug, ttlDays=30)` + `lookupActiveAlias(oldSlug)` returning `Optional<{companySlug, jobSlug}>`. `@Transactional`. | S | `src/backend/src/main/java/com/interviewme/service/SlugHistoryService.java` (new) | T12, [parallel-safe with: T13, T14] |
| **T16** | Extend `JobPostingService` — add `renameSlug(jobId, newSlug, principal)`, `checkSlugAvailability(slug, companyId, excludeJobId)`, `resolveBySlug(companySlug, jobSlug)` overload, `resolveLegacySlug(slug)` (single-segment compatibility). Tenant-gate the rename + check methods (AGENTS.md hard rule). | M | `src/backend/src/main/java/com/interviewme/service/JobPostingService.java` (edit) | T15 |
| **T17** | Extend `JobPostingController` (or create one if missing for the COMPANY_ADMIN surface) — `PATCH /api/v1/jobs/{id}/slug` and `GET /api/v1/jobs/check-slug`. `@PreAuthorize("hasRole('COMPANY_ADMIN')")` on both. RFC 7807 errors on validation/conflict. | M | `src/backend/src/main/java/com/interviewme/controller/JobPostingController.java` (edit) | T16 |
| **T18** | Extend `PublicJobFitController` — add canonical `GET /api/public/jobs/{companySlug}/{jobSlug}` route + new `GET /api/public/jobs/{slug}/resolve` for legacy redirect. Keep existing single-segment routes returning DTOs (transitional, 30d). Apply same dual-routing to chat + leave-contact endpoints. | M | `src/backend/src/main/java/com/interviewme/controller/PublicJobFitController.java` (edit) | T16, [parallel-safe with: T17] |
| **T19** | Extend `CompanyService` — add `isCompanySlugFrozen(companyId)` returning true if any non-deleted ACTIVE job exists. Inject this check into the existing `updateCompanyProfile`/`patchCompanyProfile` flow — return 409 + `company_slug_frozen` problem when slug change attempted on a frozen company. | S | `src/backend/src/main/java/com/interviewme/service/CompanyService.java` (edit), `src/backend/src/main/java/com/interviewme/controller/CompanyController.java` (edit if needed) | T11, [parallel-safe with: T12–T18] |
| **T20** | Extend `JobPosting`, `Profile`, `Company` JPA entities — add 5 nullable structured location fields each (`country_iso2`, `admin1_code`, `city_geonames_id`, `latitude`, `longitude`). Update DTOs (`JobPostingDto`, `ProfileDto`, `CompanyDto`) + mappers + create/update request records to carry the structured fields. Preserve free-text `location` field. | M | `src/backend/src/main/java/com/interviewme/model/{JobPosting,Profile,Company}.java` (edit), `src/backend/src/main/java/com/interviewme/dto/*.java` (edit), `src/backend/src/main/java/com/interviewme/mapper/*.java` (edit if mappers exist) | T9 (T09), [parallel-safe with: T11–T19] |

**Phase 2 group (parallel-safe after T10):** {T11→T12→T13→T14}, {T11→T12→T15→T16→T17, T18}, {T20}, {T11→T19}. Three tracks can run concurrently.

---

## Phase 3 — Frontend (Components + Routing + 4 Surfaces)

Goal: build `LocationAutocompleteInput`, wire to 4 surfaces, restructure public job route, add slug edit UX.

| # | Task | Complexity | Files touched | Dependencies |
|---|---|---|---|---|
| **T21** | Create `frontend/src/components/location/LocationAutocompleteInput.tsx` (≤300 lines) — MUI `Autocomplete` + react-query + 300ms debounce. Props per plan §2 (`value`, `onChange`, `lang`, `country?`). Emits structured `{countryIso2, admin1Code, cityGeonamesId, latitude, longitude, displayLabel}`. `data-testid="location-autocomplete"`. Create `frontend/src/api/locationApi.ts` with `getAutocomplete`, `getCountries`, `getAdmin1`. Use `${import.meta.env.BASE_URL}api`. | M | `frontend/src/components/location/LocationAutocompleteInput.tsx` (new), `frontend/src/api/locationApi.ts` (new), `frontend/src/locales/en/location.json` (new), `frontend/src/locales/pt-BR/location.json` (new), `frontend/src/i18n.ts` (edit — register namespace) | T14 |
| **T22** | Create `frontend/src/components/location/LocationAttribution.tsx` (~30 lines) — footer note "Location data © GeoNames" + link. Mount in `frontend/src/components/PublicLayout.tsx` footer. i18n via `location.json`. | S | `frontend/src/components/location/LocationAttribution.tsx` (new), `frontend/src/components/PublicLayout.tsx` (edit) | T21 |
| **T23** | Restructure routing: `frontend/src/App.tsx` — replace `<Route path="/jobs/:slug" />` with `<Route path="/jobs/:companySlug/:jobSlug" element={<PublicJobPage />} />` and add `<Route path="/jobs/:legacySlug" element={<LegacyJobRedirect />} />` (note: order matters in React Router — split routes correctly). | S | `frontend/src/App.tsx` (edit) | T18 |
| **T24** | Create `frontend/src/pages/LegacyJobRedirect.tsx` (≤80 lines) — calls `GET /api/public/jobs/{slug}/resolve` via soft-auth-style axios (per AGENTS.md soft-auth pattern), then `<Navigate to={\`${import.meta.env.BASE_URL}jobs/${companySlug}/${jobSlug}\`} replace />`. Loading + 404 states. `data-testid="legacy-job-redirect"`. | S | `frontend/src/pages/LegacyJobRedirect.tsx` (new) | T23 |
| **T25** | Update `frontend/src/pages/PublicJobPage.tsx` — read both `useParams` segments; set `<title>` to `{Job} at {Company}`; emit `<script type="application/ld+json">` with `schema.org/JobPosting` including `jobLocation.address.{addressCountry,addressRegion,addressLocality}` from structured fields (or fallback to free-text); add `<link rel="canonical">`. | M | `frontend/src/pages/PublicJobPage.tsx` (edit) | T20, T23 |
| **T26** | Update `frontend/src/pages/JobPostingFormPage.tsx` — wire `LocationAutocompleteInput` for the location field (passes structured fields to create/update payload alongside legacy free-text). Add editable slug field with: real-time `GET /api/v1/jobs/check-slug` debounced 300ms via react-query, "✓ Available" / "⚠ Taken — try X" feedback line, canonical URL preview line above slug input. On Save with changed slug, call `PATCH /api/v1/jobs/{id}/slug` separately (or as part of the main save flow — implementer's choice). All new inputs carry `data-testid`. i18n keys in `jobs.json`. | L | `frontend/src/pages/JobPostingFormPage.tsx` (edit), `frontend/src/api/jobsApi.ts` (edit — add `renameSlug`, `checkSlug`), `frontend/src/locales/{en,pt-BR}/jobs.json` (edit) | T17, T21 |
| **T27** | Update `frontend/src/pages/JobPostingListPage.tsx` — render canonical hierarchical URLs in cards (`{companySlug}/{jobSlug}`). | S | `frontend/src/pages/JobPostingListPage.tsx` (edit) | T20, [parallel-safe with: T26] |
| **T28** | Update `frontend/src/pages/CompanyProfilePage.tsx` — wire `LocationAutocompleteInput` for company HQ location field. Read `frozen: bool` from `GET /api/v1/company/profile` response and render companySlug field as read-only with tooltip when frozen. i18n keys in `company.json`. `data-testid="company-slug-frozen-tooltip"`. | M | `frontend/src/pages/CompanyProfilePage.tsx` (edit), `frontend/src/locales/{en,pt-BR}/company.json` (edit) | T19, T21 |
| **T29** | Update `frontend/src/pages/ProfileEditorPage.tsx` — wire `LocationAutocompleteInput` for candidate location. Persist structured fields to backend on save. | M | `frontend/src/pages/ProfileEditorPage.tsx` (edit) | T20, T21, [parallel-safe with: T26, T27, T28] |

**Phase 3 group:** T21 → T22, then T23 → T24 → T25, then T26 ‖ T27 ‖ T28 ‖ T29 (all parallel after T21+T20+T17+T18+T19).

---

## Phase 4 — SEO (Sitemap + JSON-LD + Attribution) — parallel with Phase 3

| # | Task | Complexity | Files touched | Dependencies |
|---|---|---|---|---|
| **T30** | Create `SitemapController` + `SitemapScheduler` — `@Scheduled(cron = "0 0 3 * * *", zone = "UTC")` regenerates sitemap.xml from PUBLIC ACTIVE jobs (joined with company for slug). Cache the rendered XML in memory (`AtomicReference<String>`); `GET /sitemap.xml` serves it with `Cache-Control: max-age=3600`. Initial render on application startup via `@PostConstruct`. Make sure `@EnableScheduling` is on (likely already is). | M | `src/backend/src/main/java/com/interviewme/controller/SitemapController.java` (new), `src/backend/src/main/java/com/interviewme/config/SitemapScheduler.java` (new) | T16 (resolveBySlug for companySlug join), [parallel-safe with: Phase 3] |

**Note:** JSON-LD emission lives in T25 (frontend), attribution in T22 (frontend). Phase 4 is just the scheduler.

---

## Phase 5 — Tests (Backend integration + frontend E2E) — parallel with Phase 3+4

| # | Task | Complexity | Files touched | Dependencies |
|---|---|---|---|---|
| **T31** | Backend integration tests (Junit 5 + Testcontainers, extending `AbstractIntegrationTest`): `GeoLocationServiceIntegrationTest`, `JobPostingSlugRenameIntegrationTest`, `LegacySlugRedirectIntegrationTest`, `CompanySlugFreezeIntegrationTest`, `SitemapControllerIntegrationTest`, `StructuredLocationPersistIntegrationTest`. Cover all 15 ACs from spec §5. Run via `./gradlew :backend:test` — must stay green per Wave 29 gate. | L | `src/backend/src/test/java/com/interviewme/...` (new × 6) | T11–T20, T30 |
| **T32** | Frontend E2E (Playwright in `interview-me-test-prj/`): `e2e/src/tests/jobs/job-url-hierarchy.spec.ts`, `job-slug-edit.spec.ts`, `e2e/src/tests/locations/autocomplete.spec.ts`, `e2e/src/tests/jobs/structured-location-persist.spec.ts`, `e2e/src/tests/jobs/google-jobs-jsonld.spec.ts`, `e2e/src/tests/seo/sitemap.spec.ts`. Use Page Object Model per test-project Constitution. All paths relative (no leading `/` per subpath rule). Add scripts to `package.json` if needed. | L | `e2e/src/tests/jobs/*.spec.ts` (new × 4), `e2e/src/tests/locations/*.spec.ts` (new × 1), `e2e/src/tests/seo/*.spec.ts` (new × 1), POM classes if reusable | Phase 3 + Phase 4 complete |

**NOTE:** T32 lives in `interview-me-test-prj/` (sibling repo), not in this `src/` tree. Per CLAUDE.md cross-project workflow.

---

## Phase 6 — Deploy

| # | Task | Complexity | Files touched | Dependencies |
|---|---|---|---|---|
| **T33** | Bump version: `gradle.properties` `appVersion=1.45.0` (MINOR) + `frontend/package.json` `"version": "1.45.0"`. Per spec §7 Q4 lean: MINOR (URL hierarchy is user-visible + adds endpoints + new tables). | S | `gradle.properties` (edit), `frontend/package.json` (edit) | T31, T32 (all tests green) |
| **T34** | Build Docker image: `cd src && bash buildImage.sh`. Verify image tagged `interview-me:latest` and the SHA-tagged variant. | S | (no source change; build artifact) | T33 |
| **T35** | Deploy DEV: `cd src/others/docker && docker compose up -d`. Watch logs for Liquibase migration completion (geo seed import time). | S | `src/others/docker/.env` (set `IM_APP_VERSION=1.45.0`) | T34 |
| **T36** | DEV smoke: `cd e2e && npm run test:smoke -- --project=no-auth` plus the 6 new specs from T32. All green. Manually verify: `https://dev-apps.fhgomes.com/interviewme-app/jobs/sigma-software-group/senior-fullstack-typescript-sigma` 200, `https://dev-apps.fhgomes.com/interviewme-app/jobs/senior-fullstack-typescript-sigma` 301 → canonical, `https://dev-apps.fhgomes.com/interviewme-app/sitemap.xml` valid XML. Check footer attribution. | S | (verification only) | T35 |
| **T37** | Commit + push (Fernando handles git per CLAUDE.md "user handles branching/commits"). Suggest commit message: `feat: wave 30 — job URL hierarchy + editable slug + local location autocomplete (geonames seed)`. | S | (git commit) | T36 |
| **T38** | **Ask permission to deploy to PROD.** On approval: bump PROD `.env` `IM_APP_VERSION=1.45.0`, then `cd src && docker compose up -d`. Run PROD smoke. Monitor Sentry + Google Search Console for 4 weeks per spec §12 success metrics. | S | `src/.env` (edit), git tag | T37, **explicit user approval required** |

**Phase 6 group:** strictly sequential.

---

## Cross-Phase Parallelization Summary

| Wave | Parallel-safe groups | Sequential bottleneck |
|---|---|---|
| Phase 0 | T01→T02, T03, T04 | T01→T02 |
| Phase 1 | T05 ‖ T07 → T06 → T08 → T09 → T10 | T08 (Wave 29 coordination) |
| Phase 2 | After T10: {T11→T12→T13→T14}, {T11→T12→T15→T16→T17, T18}, {T20}, {T11→T19} all parallel | T16 → T17 ‖ T18 |
| Phase 3 | T21 → T22 ‖ T23→T24→T25 ‖ T26 ‖ T27 ‖ T28 ‖ T29 | T21 (component before consumers) |
| Phase 4 | T30 parallel with Phase 3 | depends on T16 |
| Phase 5 | T31 ‖ T32 after Phase 3+4 | T31, T32 sequential |
| Phase 6 | T33→T34→T35→T36→T37→T38 strict | sequential, T38 needs human approval |

**Two-agent execution sketch** (~2-3 days wall-clock):
- **Agent A:** Phase 0 → Phase 1 → Phase 2 (backend track) → T31 (backend tests).
- **Agent B:** waits for T14 to land, then Phase 3 (frontend track) ‖ Phase 4 → T32 (E2E tests).
- Both converge at T33 (version bump). Agent A handles Phase 6.

---

## Total

- **31 tasks** (T01–T38, with T04 optional and excluding numbering gaps).
  Counting net: T01, T02, T03, T04, T05, T06, T07, T08, T09, T10, T11, T12, T13, T14, T15, T16, T17, T18, T19, T20, T21, T22, T23, T24, T25, T26, T27, T28, T29, T30, T31, T32, T33, T34, T35, T36, T37, T38 = **38 IDs**, 31 are mandatory (T04 + 6 deploy steps overlap conceptually). Treat as **~31 atomic implementation tasks + 7 build/deploy steps**.
- **6 phases.** Phase 0 (4), Phase 1 (6), Phase 2 (10), Phase 3 (9), Phase 4 (1), Phase 5 (2), Phase 6 (6).
- **Wall-clock:** 4-5 dev-days single agent; 2-3 dev-days with 2 parallel agents.
