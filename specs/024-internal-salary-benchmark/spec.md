# Spec 024 — Internal Salary Benchmark + Permissive Public Sources (Wave 32)

**Wave target:** 32
**Status:** Draft
**Owner:** im-spec-writer + im-pm + im-architect (combined)
**Source:** Fernando direct brief (2026-05-06, PT-BR) — *"poderia ter um cadastro talvez, de sugestção de valores médios pra vagas de acordo com país/região e vaga/senioridade ? sla sabe com base numa base de referencias?"*
**Depends on:**
- **Wave 31** (`specs/023-job-wizard-and-salary`) — REQUIRED. Wave 31's salary-suggest endpoint becomes Wave 32's public surface; Wave 31 ships the structured salary columns we now aggregate into the benchmark.
- **Wave 30** (`specs/022-job-url-hierarchy-and-location`) — REQUIRED for `country_iso2` + `admin1_code` benchmark filtering.
- **Wave 28** (`specs/020-audit-rate-limit`) — SOFT. Benchmark queries route through the existing public-API filter chain so they appear in `oauth2_audit_log`.
- **Wave 24** (`specs/016-byok-llm-provider`) — SOFT. LLM fallback path still respects BYOK.

---

## 0. Design Notes (brainstorm)

### Why Wave 32 exists — the v2 of salary suggestion

Wave 31 shipped the salary-suggest UX and one synchronous LLM-only path. That works for cold-start but has three structural weaknesses that the v2 must fix:

1. **No provenance.** Recruiter sees "AI estimate"; no way to say *why* the band is what it is. Trust ceiling is low.
2. **LLM variance > useful signal.** Same tuple queried Tuesday vs. Friday returns 13-19k vs 16-24k BRL — the variance dwarfs the inter-tuple difference we care about. Caffeine cache only papers over this for 24h.
3. **Cost grows linearly with traffic.** Every wizard render that doesn't cache-hit is an LLM call. Once we have N publish-events with structured salary columns (Wave 31 ships those), our internal data is a better predictor than any LLM guess AND it costs zero per query.

Wave 32 ships the data-driven replacement: an internal benchmark fed by every published-with-salary-public job, augmented by three permissive-license public datasets, blended via a deterministic 5-step strategy, with explicit source/confidence labels everywhere.

### Internal benchmark population — anonymization scheme

Every job published with `status=PUBLIC` AND `salary_publish=true` AND structured `salary_currency`+`salary_min`+`salary_max` (all introduced in Wave 31) triggers an async write to a new `salary_benchmark_internal` row. The hook lives on `JobPostingService.publish()`, runs after the status flip via `ApplicationEventPublisher` → `@EventListener @Async`.

**Stripped from the row:** `tenant_id`, `company_id`, `company_name`, `job_id`, `created_by_user_id`, `slug`, `description`, any free-text. **Preserved (anonymous):** `role_family`, `seniority`, `country_iso2`, `admin1_code` (nullable), `work_model`, `currency`, `min`, `max`, `posted_at`. **Derived (broad bucket):** `company_size_band` ∈ {`1-10`, `11-50`, `51-200`, `201-1000`, `1000+`} — looked up from `Company.size` at publish-time and frozen onto the benchmark row (so a company that grows from 50→500 doesn't retroactively shift old rows).

**Privacy model.** All rows are aggregate-only at query time (median / p25 / p75). The minimum sample size guard (`n_samples >= 30` for `INTERNAL_BENCHMARK` source, `>= 5` for `BLENDED`) prevents reverse-correlation: even if an attacker knows that *some* company with `size_band=11-50` posted a Senior Backend Remote BR role last month, they cannot single it out among ≥30 anonymized rows. Below 30 we don't return internal-only — we fall through to BLENDED or external. The `salary_publish=false` jobs are NEVER ingested even if they have salary data — the company chose privacy; we respect.

LGPD: the benchmark contains no personal data (Art. 5, I — "any information related to an identified or identifiable natural person"); company identifiers and individual job IDs are stripped, and the size band bucket is broad enough not to identify a specific company. Aggregated statistical data with `n>=30` falls outside LGPD's personal-data regime per Art. 12 (anonymized data, when not subject to reasonable means of re-identification, is not personal data).

### Permissive public sources — three only

Every external source we ingest must be (a) publicly downloadable, (b) licensed for derivative use, (c) free of ToS-prohibition on aggregation. Three pass:

**1. Stack Overflow Developer Survey** — 90k+ respondents/year, includes self-reported `ConvertedCompYearly` + `DevType` + `Country` + `YearsCodePro` + `RemoteWork`. License: **CC BY-SA 4.0** — attribution required + share-alike. Mapping: `DevType="Developer, back-end"` → `role_family="backend"`, `YearsCodePro=0-2` → `Junior`, `3-5` → `Mid`, `6-10` → `Senior`, `11+` → `Lead`. The annual ConvertedCompYearly is divided by 12 (× currency-rate at survey date if we ever normalize, but v1 stores native).

> **License obligation — CC BY-SA 4.0 (Stack Overflow):** Attribution string MUST appear in the UI footer when SO data is contributed to a returned suggestion: `"Salary benchmarks include data from Stack Overflow Developer Survey (CC BY-SA 4.0)"` linking to https://survey.stackoverflow.co/. Share-alike obligation is solved by NOT exposing the underlying SO rows publicly — we publish *aggregated suggestions* (median/p25/p75), not the individual rows. If a future wave exposes a public benchmarks API that returns row-level SO data, the API itself must be licensed CC BY-SA. Documented as forever-decision.

**2. BLS — U.S. Bureau of Labor Statistics (OEWS)** — Occupational Employment and Wage Statistics, annual release. Granularity: occupation × area (national / state / metro). License: **public domain** (works of the U.S. government per 17 U.S.C. § 105). Attribution still polite. Mapping: SOC code `15-1252` ("Software Developers") → `role_family="backend|frontend|fullstack"` (we mark the row with multiple role-families since BLS is broader); SOC `15-1253` ("Software Quality Assurance Analysts") → `role_family="qa"`; SOC `15-1245` ("Database Administrators") → `role_family="dba"`. BLS provides mean + median + 10/25/75/90 percentiles — we store p25/median/p75 directly.

> **License obligation — Public Domain (BLS):** Attribution recommended (not required): `"U.S. salary data: U.S. Bureau of Labor Statistics, OEWS"`. No share-alike. Safe to use freely.

**3. CAGED — Cadastro Geral de Empregados e Desempregados (Brazil)** — Ministry of Labor monthly admission/dismissal records with declared salary. License: **open data** under Lei nº 12.527/2011 (Acesso à Informação) + Open Data Portal (dados.gov.br) ODbL-compatible terms. Granularity: CBO occupation code × UF (state) × month. Mapping: CBO `2124-05` (Analista de sistemas) → `backend|frontend|fullstack`; CBO `2123-05` (Engenheiro de software) → `backend`; CBO `2122-05` (Analista de TI) → `devops|sre`. Median monthly salary in BRL is computed from declared admission salaries.

> **License obligation — Open Data (CAGED/MTE):** Attribution required: `"Dados de salário Brasil: CAGED/Ministério do Trabalho e Emprego"`. No share-alike. Compatible with derivative aggregation.

### Explicitly OUT — proprietary/scraped sources

- **Levels.fyi** — Terms of Service §3 prohibits "scraping, indexing, surveying, data mining... by manual or automated means". Data sharing requires paid API tier. **Excluded.**
- **Glassdoor** — ToS §11 explicitly prohibits "use of any automated means to access or collect data". Cease-and-desist precedent (LinkedIn v. hiQ Labs aside, Glassdoor has actively pursued violators). **Excluded.**
- **LinkedIn Salary Insights** — covered by LinkedIn ToS already constraining us via Constitution Principle 13. Scrape-prohibited; salary-data aggregation is paid-tier-only. **Excluded.**

These three sources are flagged in the spec, the plan, and the import-tooling READMEs as **DO NOT INTEGRATE — legal/ToS risk**.

### Hybrid 5-step response strategy

`SalaryBenchmarkService.suggest(roleFamily, seniority, countryIso2, workModel, currency?)` walks five steps in order. First match wins.

1. **Internal high-confidence:** `SELECT count(*), percentile_cont(0.5/0.25/0.75) FROM salary_benchmark_internal WHERE tuple matches`. If `n >= 30`: return `{source: INTERNAL_BENCHMARK, median, p25, p75, n_samples: n, confidence: HIGH, attribution: null}`.
2. **Blended (5-29 internal samples + external):** look up matching external row(s). Compute weighted mean: `internal_weight = n_internal / (n_internal + 30)`, `external_weight = 1 - internal_weight`. So at `n=5` internal carries ~14% weight; at `n=29`, ~49%. Return `{source: BLENDED, median, p25, p75, n_samples: n, confidence: MEDIUM, attribution: [external sources used]}`.
3. **External-only (n<5 internal, ≥1 external row):** return external row directly `{source: <STACK_OVERFLOW|BLS|CAGED>, median, p25, p75, n_samples: external.sample_size, confidence: MEDIUM, attribution: [source]}`. If multiple external sources match, prefer in order: country-specific source for the country (CAGED for BR, BLS for US) > Stack Overflow > others.
4. **LLM fallback (no internal, no external):** call existing Wave 31 path (`SalarySuggestionService.suggest(...)`). Return its response with `source: LLM, confidence: LOW`. This preserves Wave 31 behavior for low-data tuples and small countries.
5. **No-data fallback:** if even LLM returns FALLBACK (bound rejection / BYOK fail), return `{source: NONE, confidence: NONE, reasoning: "Insufficient data — manual entry required"}`.

The frontend renders source + confidence as a chip on the salary suggestion. INTERNAL_BENCHMARK/HIGH = green; BLENDED/MEDIUM = blue; external/MEDIUM = blue with attribution link; LLM/LOW = grey; NONE = red with manual-entry hint.

### Buzz angle — why this is a moat

Three distinct narrative wins:

1. **"We benchmark with our own data + open sources — never with proprietary scraped numbers."** Trust signal for both candidates (we don't sell their data) and recruiters (no Glassdoor-style litigation risk inheriting through the platform). Differentiates from Levels.fyi-style products that depend on EULA-violating scraping.
2. **Transparent confidence + provenance on every suggestion.** Recruiters self-calibrate when source is "12 internal samples + Stack Overflow Survey" vs. "245 internal samples". They publish more confident bands; less back-and-forth with finance.
3. **Network effect.** Publishing salary becomes attractive (data network effect) → more recruiters opt-in → benchmark improves recursively → suggestions get tighter → publishing salary becomes even more attractive. Compounds. After 12 months at 200+ jobs/month, the internal benchmark beats any LLM and any non-Brazil-specific public dataset for the BR tuples that dominate our traffic.

### Refresh cadence — annual, manual

External sources update annually (SO Survey is annual; BLS OEWS is annual; CAGED is monthly but we batch annually). A quarterly cron is overkill — adds infra burden for marginal data freshness gain. v1 ships three Python tooling scripts that an admin runs once per year (`tooling/import-stackoverflow-survey.py`, `tooling/import-bls-oews.py`, `tooling/import-caged.py`), each idempotent on `(source, year)` UNIQUE constraint. The scripts download CSVs, normalize to our schema, and emit a Liquibase `loadData` CSV OR insert directly via `psql`. Year-stamped so re-running for the same year is a no-op (or an UPDATE if the source data was revised).

---

## 1. Overview

### Problem
Wave 31 ships a working v1 salary-suggest UX with a single LLM-only data path. That ships value on day one but is a temporary scaffold:

1. **No provenance.** Users see "AI estimate" with no way to inspect why a band is what it is.
2. **LLM variance > inter-tuple signal.** Caffeine 24h cache stabilizes within a day; across days, the same tuple drifts by 20-40% just on temperature variance.
3. **Cost scales linearly.** Every cache miss is an LLM call.
4. **Cold-start data is wasted.** Wave 31 captures structured `salary_currency/min/max/role_family/seniority/country_iso2/work_model` per published job — but nothing reads them back.

### Goal
Replace the LLM-only path with a deterministic, data-driven hybrid: internal benchmark from published-with-public-salary jobs (anonymized aggregate) + three permissive public sources (Stack Overflow Survey, BLS OEWS, CAGED) + LLM fallback when neither has data. Every suggestion carries explicit `source` + `confidence` + `attribution` fields; UI renders the provenance transparently.

### Feature summary

Five coherent pieces ship together as Wave 32:

1. **`salary_benchmark_internal` table** + post-publish hook on `JobPostingService.publish()` that anonymously contributes a row when `salary_publish=true`. Stripped of all tenant/company/job IDs; preserves only the structured fields needed for tuple aggregation.
2. **`salary_benchmark_external` table** + three Python import scripts under `tooling/` (one per source) that admin runs annually. Idempotent on `(source, role_family, seniority, country_iso2, year)`.
3. **`SalaryBenchmarkService.suggest(...)`** — implements the 5-step hybrid logic. Replaces Wave 31's `SalarySuggestionService` as the primary entry point; the Wave 31 LLM path becomes step 4 (fallback).
4. **`GET /api/v1/salary/benchmark`** — new endpoint returning unified `{source, confidence, median, p25, p75, n_samples, attribution[], generatedAt}`. Cache-friendly (Caffeine, 24h, key by tuple). Falls back to step 4 (LLM) which is BYOK-aware.
5. **Frontend integration** — Wave 31's `SalaryRangeInput.tsx` component swaps its single endpoint call for the new benchmark endpoint and renders the new source/confidence chip + attribution links. Salary publish toggle in the wizard gets a gentle nudge: *"Make salary public — your data helps everyone benchmark fairly"*.

### Target users

- **COMPANY_ADMIN (primary):** sees provenance + confidence on every salary suggestion. Trusts the platform more when source is `INTERNAL_BENCHMARK (245 samples)` than when it's `LLM estimate`.
- **Candidates (downstream):** see realistic, data-backed salary ranges on `/jobs` listings — no more inflated/deflated outliers from individual recruiter guesses.
- **Platform admin:** runs annual external imports; monitors the 30-sample threshold per popular tuple to see when the internal benchmark crosses into HIGH-confidence territory.
- **Privacy officer / LGPD compliance:** verifies that no individual user/company is identifiable in the benchmark even via correlation; the `n>=30` guard is the structural protection.
- **Future Wave 33+ owner:** uses the same benchmark infrastructure to power candidate-side "expected salary" suggestions in the candidate profile editor.

### Non-goals

- No real-time external source pulls (annual batch only).
- No currency normalization / FX conversion (each row stored in native currency; queries country-scoped so we never blend BRL with USD).
- No ML-trained regression model (median/p25/p75 from raw rows is enough; ML belongs to Wave 35+ if value emerges).
- No public-facing benchmarks API (downstream wave; CC BY-SA share-alike obligation makes this a deliberate ADR).
- No proprietary source integration (Levels.fyi / Glassdoor / LinkedIn — explicitly excluded; legal/ToS risk).
- No PDF / DOCX upload for seed external data sources (all imports are CSV from documented public URLs).
- No A/B test of internal-only vs. blended (the 5-step strategy is deterministic; no experiment infra).
- No backfill of pre-Wave-31 jobs (legacy `salary_range VARCHAR(100)` is unstructured — not parseable into structured rows reliably).

---

## 2. Constitution Compliance

- **Principle 1 (Simplicity).** No new microservice. New tables + new service + extended endpoint, all in `com.interviewme.salary` package alongside Wave 31. Caffeine cache reused.
- **Principle 4 (Multi-Tenant Isolation) — INTENTIONAL DE-TENANTING.** The `salary_benchmark_internal` table is **deliberately global** (no `tenant_id` column). Every authenticated controller path under `/api/v1/**` must apply tenant filtering EXCEPT this one — and we call out the exception explicitly. The benchmark exists *because* aggregating across tenants is the value proposition. Privacy is preserved via three structural guards: (a) `tenant_id` stripped at write-time, (b) `n_samples >= 30` minimum sample size for `INTERNAL_BENCHMARK` source, (c) `company_size_band` is broad enough (5 buckets covering 1-10, 11-50, 51-200, 201-1000, 1000+) to prevent reverse-identification. The benchmark query endpoint still requires `COMPANY_ADMIN` auth (so anonymous callers can't enumerate). Documented as ADR-024 (see §13).
- **Principle 5 (AI Cost Tracking).** Replaces LLM calls with deterministic queries when confidence is high. Reduces `LlmCallMetric` write volume on the salary path by ~80% post-cold-start (estimate based on Wave 31 cache-hit rate proxy). LLM fallback (step 4) preserves Wave 31's `LlmCallMetric` recording, BYOK routing, and audit tags.
- **Principle 6 (Observability).** New Actuator metrics: `salary_benchmark_query_total{source}`, `salary_benchmark_internal_samples_per_tuple` (gauge), `salary_benchmark_threshold_crossings_total{tuple}`. Audit tags on the new endpoint: `feature=SALARY_BENCHMARK_V2`. Wave 28 audit filter automatically captures the new endpoint.
- **Principle 7 (Security, Privacy).** LGPD-compliant anonymization documented above (Art. 5/Art. 12). External source license attribution rendered prominently in UI footer + spec/plan/tasks artifacts. CC BY-SA share-alike obligation explicitly documented as not-violated-because-we-don't-publish-rows.
- **Principle 11 (Schema Evolution).** Two new Liquibase migrations (one for `salary_benchmark_internal`, one for `salary_benchmark_external`), timestamp-named, with `<rollback>` tags.
- **Principle 12 (Async Processing).** Post-publish hook is `@Async` via `ApplicationEventPublisher`; async write failure does NOT block the publish flow (mirrors Wave 28 audit pattern).
- **Principle 14 (Event-Driven).** `JobPublishedEvent` (existing or new) drives the benchmark write. Event listener is `@EventListener @Async` with try/catch — no uncaught exceptions.
- **AGENTS.md hard rule (subpath).** Frontend benchmark fetch uses `${import.meta.env.BASE_URL}api/v1/salary/benchmark`.
- **AGENTS.md hard rule (`@Transactional` boundary).** `SalaryBenchmarkService.suggest(...)` uses `@Transactional(readOnly = true)`. The post-publish event listener uses `@Transactional` (writes one row).
- **AGENTS.md hard rule (multi-tenancy gate exception).** This is the single documented exception. Code carries an explicit comment: *"INTENTIONAL: salary_benchmark_internal is global by design — see ADR-024 / spec 024 §2 for privacy model."*

---

## 3. User Stories

1. **COMPANY_ADMIN — provenance visibility.** As a Sigma recruiter at the salary step of the Wave 31 wizard for `(Backend, Senior, BR, Remote)`, I see a green chip "Source: Internal benchmark — 245 samples · High confidence" instead of "AI estimate". I trust the band more and click Next without editing.

2. **COMPANY_ADMIN — small country fallback.** As a recruiter posting a `(Frontend, Junior, EE, On-site)` job (Estonia), the platform has 3 internal samples and no CAGED/BLS coverage. The wizard shows a blue chip "Source: Stack Overflow Developer Survey + 3 internal samples — Medium confidence" with attribution link. The band is the SO Survey median for the closest match; I edit slightly to local-market reality.

3. **Candidate — realistic ranges on /jobs.** As a candidate browsing public job listings, I increasingly see published salary ranges that reflect actual platform-aggregate data (because Wave 31 normalized salary defaults + Wave 32's nudge increased opt-in). Filtering by salary band is meaningful again.

4. **COMPANY_ADMIN — gentle nudge to publish.** As a recruiter at the salary publish step, I see a tooltip "Making your salary public helps the benchmark improve for everyone — including your future hires" next to the toggle. Default is still ON; the nudge increases opt-in by ~5-10% (KPI tracked).

5. **Platform admin — annual external import.** As Fernando, on January 15, 2027, I run `python tooling/import-stackoverflow-survey.py --year=2026` once. The script downloads SO 2026 Survey CSV, normalizes it, inserts into `salary_benchmark_external` with `source=STACK_OVERFLOW, year=2026`. Re-running the same command is a no-op (idempotent). Attribution + license headers in the script README.

6. **Privacy officer — anonymization audit.** As LGPD-compliance, I review the `salary_benchmark_internal` schema and confirm: no `tenant_id`, no `company_id`, no `job_id`, no `user_id`. `company_size_band` is one of five broad buckets. Minimum sample size guard (`n>=30`) prevents single-tuple identification. ADR-024 documents the rationale.

7. **Future Wave owner — benchmark crossing threshold.** As the implementer of Wave 33's "candidate expected salary" feature, I query `salary_benchmark_internal` (or call `SalaryBenchmarkService.suggest(...)` directly) for the candidate profile editor. By Wave 33's deploy date, ~8 popular tuples (BR Backend Senior Remote, BR Frontend Mid Remote, etc.) have crossed `n>=30` and return INTERNAL_BENCHMARK source.

8. **COMPANY_ADMIN — no-data graceful fallback.** As a recruiter posting a `(ML, Principal, IS, Hybrid)` job (Iceland — exotic tuple), there are 0 internal samples, 0 external rows. The system falls through to LLM (Wave 31 path); chip shows "AI estimate · Low confidence". I'm not blocked.

9. **Platform — cache hit on benchmark.** As the platform, the second wizard render in 24h for the same tuple hits the new Caffeine cache (key includes `source` resolution); LLM is not called. Cache hit metric exposed via Actuator.

10. **Platform — privacy guarantee under reverse correlation.** As a curious attacker who knows that Acme Corp (size 51-200) recently posted a Senior Backend Remote BR role, querying `GET /api/v1/salary/benchmark?roleFamily=Backend&seniority=Senior&countryIso2=BR&workModel=Remote` returns the aggregate over ~245 rows. Acme's row is one of many. The attacker cannot single it out.

11. **External source contributor — license attribution.** As a Stack Overflow contributor whose 2026 salary survey response landed in our benchmark, the platform footer shows "Salary benchmarks include data from Stack Overflow Developer Survey (CC BY-SA 4.0)" linking to https://survey.stackoverflow.co/. The CC BY-SA share-alike obligation is honored by NOT exposing row-level SO data publicly.

12. **Recruiter publishing — sample contribution.** As a COMPANY_ADMIN publishing a Senior Backend Remote BR job at BRL 18-25k with `salary_publish=true`, an async event fires post-publish that writes one anonymized row to `salary_benchmark_internal`. My company's name, ID, the job ID — all stripped. Only the tuple + min/max/currency + size_band + posted_at remain.

---

## 4. Surface Area

### 4.1 Backend — endpoints touched + new

| Method | Path | Auth | Change |
|---|---|---|---|
| `GET` | `/api/v1/salary/benchmark` | `COMPANY_ADMIN` | NEW. Query params: `roleFamily`, `seniority`, `countryIso2`, `workModel`, `currency?`. Returns unified `BenchmarkSuggestion { source, confidence, currency, median, p25, p75, n_samples, attribution[], generatedAt, fromCache }`. Replaces Wave 31's `POST /api/v1/jobs/suggest-salary` as the wizard's primary call (Wave 31 endpoint preserved as deprecated alias for one wave). |
| `POST` | `/api/v1/jobs/suggest-salary` | `COMPANY_ADMIN` | DEPRECATED in Wave 32 (preserved with a `Deprecation: true` response header). Removed in Wave 34+. Internal implementation routes to `SalaryBenchmarkService.suggest(...)`. |
| `POST` | `/api/admin/benchmark/import-external` | `ROLE_ADMIN` | NEW (admin-only). Body: `{source: "STACK_OVERFLOW"|"BLS"|"CAGED", year: 2026}`. Triggers a manual server-side re-ingest from a CSV file uploaded server-side OR from a tooling-prepared file in `/tmp/benchmark-imports/{source}-{year}.csv`. Idempotent on `(source, year)` UNIQUE; returns `{rowsInserted, rowsUpdated, rowsSkipped}`. |

### 4.2 Backend — new module (extends `com.interviewme.salary`)

`com.interviewme.salary.benchmark` sub-package:

- `SalaryBenchmarkController` — REST controller, `GET /api/v1/salary/benchmark`. `@PreAuthorize("hasRole('COMPANY_ADMIN')")`. Tenant gate intentionally skipped (see §2 / ADR-024).
- `SalaryBenchmarkService` (≤ 250 lines) — public method `suggest(SalaryBenchmarkRequest)` → `BenchmarkSuggestion`. Implements the 5-step hybrid logic. Internal helpers: `queryInternal(tuple)`, `queryExternal(tuple)`, `blend(internal, external)`, `cacheKey(tuple)`. Dependencies: `SalaryBenchmarkInternalRepository`, `SalaryBenchmarkExternalRepository`, `SalarySuggestionService` (Wave 31, for LLM fallback step 4), Caffeine cache.
- `SalaryBenchmarkInternal` — JPA entity for `salary_benchmark_internal`.
- `SalaryBenchmarkExternal` — JPA entity for `salary_benchmark_external`.
- `SalaryBenchmarkInternalRepository` — Spring Data JPA repository. Custom query: `findStatsForTuple(roleFamily, seniority, countryIso2, workModel)` returns `{count, median, p25, p75}` via `percentile_cont` (Postgres-specific, native query). Fallback for non-Postgres dialects: in-app sorting (we're Postgres-only per Constitution Principle 4).
- `SalaryBenchmarkExternalRepository` — Spring Data JPA repository.
- `BenchmarkSuggestion` (record) — `source` (enum: `INTERNAL_BENCHMARK | BLENDED | STACK_OVERFLOW | BLS | CAGED | LLM | NONE`), `confidence` (enum: `HIGH | MEDIUM | LOW | NONE`), `currency` (3-char ISO 4217), `median` (Integer, nullable), `p25` (Integer, nullable), `p75` (Integer, nullable), `n_samples` (Integer), `attribution` (List<String>), `generatedAt` (Instant), `fromCache` (boolean).
- `SalaryBenchmarkRequest` (record) — `roleFamily` (NotBlank), `seniority` (NotBlank), `countryIso2` (Pattern `[A-Z]{2}`), `workModel` (NotBlank), `currency` (Pattern `[A-Z]{3}`, optional).
- `JobPublishedEvent` — Spring `ApplicationEvent`. Published from `JobPostingService.publish()` after status flip. Carries the structured fields needed to anonymously contribute to the benchmark.
- `BenchmarkContributionListener` — `@Component @Async` `@EventListener` for `JobPublishedEvent`. Filters out events where `salary_publish=false` OR structured salary fields are null. Anonymizes (strips all IDs, derives `company_size_band`) and writes to `salary_benchmark_internal`. try/catch swallows + logs at WARN — never blocks the publish flow.
- `BenchmarkAdminController` — `POST /api/admin/benchmark/import-external`. `@PreAuthorize("hasRole('ROLE_ADMIN')")`. Reads CSV, validates schema, idempotent insert into `salary_benchmark_external`.

### 4.3 Backend — extended service

`SalarySuggestionService` (Wave 31) — kept intact; called by `SalaryBenchmarkService` as step 4 (LLM fallback). No behavioral change. Wave 31's POST endpoint becomes a deprecated alias that internally calls the new service.

`JobPostingService.publish()` — at the end of the publish flow (after status flip + audit), publish a `JobPublishedEvent` with the anonymized fields. Event publication is synchronous; the listener runs `@Async` so the publish RPC is not blocked.

### 4.4 Backend — Caffeine cache extension

The existing `salarySuggestionCache` bean (Wave 31) is **renamed** to `salaryBenchmarkCache` and the value type changes from `SalarySuggestion` to `BenchmarkSuggestion`. Same configuration: `maximumSize=10_000`, `expireAfterWrite=24h`, `recordStats()`. Cache key format: `bench:{roleFamily}:{seniority}:{countryIso2}:{workModel}`. BYOK-aware: when LLM step is reached AND BYOK is active, cache is bypassed (same Wave 31 semantics).

### 4.5 Frontend — pages + components

**Modified components:**
- `frontend/src/components/job-wizard/SalaryRangeInput.tsx` (Wave 31, ~150 lines) — swap fetch target from `POST /api/v1/jobs/suggest-salary` to `GET /api/v1/salary/benchmark`. Render the new `source` + `confidence` chip + `attribution[]` links. New copy "Make salary public — your data helps everyone benchmark fairly" near the publish toggle.
- `frontend/src/types/jobPosting.ts` — add `BenchmarkSuggestion` type; deprecate `SalarySuggestion`.
- `frontend/src/api/jobPostingApi.ts` — new `getBenchmark(req)` method; deprecate `suggestSalary(req)` (kept for one wave with `@deprecated` JSDoc).

**New components:**
- `frontend/src/components/salary/BenchmarkSourceChip.tsx` (~80 lines) — small chip displaying source + n_samples + confidence color. Used in `SalaryRangeInput` and reused in candidate-side Wave 33+ if needed.
- `frontend/src/components/salary/BenchmarkAttributionFooter.tsx` (~60 lines) — renders the license-attribution block at the bottom of the salary widget when external sources contributed (`attribution[]` non-empty).

**Pages touched:**
- `frontend/src/pages/company/JobCreateWizard.tsx` (Wave 31) — no structural change; the wizard's salary step delegates to `SalaryRangeInput` which we updated above.

### 4.6 Database — new tables

#### Migration 1: `salary_benchmark_internal`

```xml
<changeSet id="YYYYMMDDHHMMSS-1" author="wave-32-impl">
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
  <rollback><dropTable tableName="salary_benchmark_internal"/></rollback>
</changeSet>
```

#### Migration 2: `salary_benchmark_external`

```xml
<changeSet id="YYYYMMDDHHMMSS-2" author="wave-32-impl">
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
    <dropUniqueConstraint tableName="salary_benchmark_external" constraintName="uq_bench_ext_tuple_year"/>
    <dropTable tableName="salary_benchmark_external"/>
  </rollback>
</changeSet>
```

### 4.7 Tooling — three Python import scripts

All under `tooling/` at repo root. Each script is standalone (no shared library deps beyond `requests`, `csv`, `psycopg2`). Each ships with a top-of-file license-attribution comment block.

- `tooling/import-stackoverflow-survey.py`
  - License header: *"Source: Stack Overflow Developer Survey, https://survey.stackoverflow.co/. License: CC BY-SA 4.0. Attribution required + share-alike. This script ingests the public CSV into `salary_benchmark_external` for use as one input to the InterviewMe internal benchmark — no row-level SO data is exposed publicly."*
  - Inputs: `--year=2026` flag; downloads from SO's published survey URL.
  - Mapping: `DevType` → `role_family`, `YearsCodePro` → `seniority`, `Country` → `country_iso2` (via lookup), `RemoteWork` → `work_model`, `ConvertedCompYearly / 12` → median monthly. Computes p25/p75 via percentile within country×devtype bucket.
  - Idempotent insert: `INSERT ... ON CONFLICT (source, role_family, seniority, country_iso2, admin1_code, year) DO UPDATE`.
- `tooling/import-bls-oews.py`
  - License header: *"Source: U.S. Bureau of Labor Statistics, Occupational Employment and Wage Statistics. License: Public Domain (17 U.S.C. § 105). Attribution recommended."*
  - Inputs: `--year=2026`. Downloads BLS national+state OEWS CSV.
  - Mapping: SOC code → `role_family` map (documented in script). National + state granularity → `country_iso2='US'` + `admin1_code` (state abbrev).
- `tooling/import-caged.py`
  - License header: *"Source: CAGED — Cadastro Geral de Empregados e Desempregados, Ministério do Trabalho e Emprego (Brasil). License: Open Data per Lei nº 12.527/2011 + Portal de Dados Abertos. Attribution required."*
  - Inputs: `--year=2026`. Downloads CAGED yearly aggregate (or assembles 12 monthly CSVs into yearly).
  - Mapping: CBO code → `role_family` map; UF → `admin1_code`.

### 4.8 i18n

New keys in `frontend/src/locales/{en,pt-BR}/`:
- `salaryBenchmark.json` — source labels (`internalBenchmark.label`, `blended.label`, `stackOverflow.label`, `bls.label`, `caged.label`, `llm.label`, `none.label`), confidence labels, attribution copy, "Why this band?" expanded copy, salary-publish nudge tooltip.

### 4.9 Audit + observability

- Wave 28 `OAuth2AuditFilter` automatically captures `GET /api/v1/salary/benchmark` (no code change needed).
- New audit tag value: `feature=SALARY_BENCHMARK_V2` recorded in `LlmCallMetric` when step 4 (LLM fallback) is reached, replacing Wave 31's `feature=SALARY_SUGGEST` value. Wave 31's value remains valid for the deprecated alias path.
- New Actuator metrics:
  - `salary_benchmark_query_total{source}` — counter, incremented per response.
  - `salary_benchmark_internal_n_samples{tuple}` — gauge (sampled hourly for top 20 most-queried tuples).
  - `salary_benchmark_threshold_crossing_total{tuple, threshold}` — counter, fires when a tuple crosses 5 (BLENDED-eligible) or 30 (HIGH-confidence) samples.

---

## 5. Acceptance Criteria

### Internal benchmark population
- **AC-1:** Publishing a job via Wave 31 wizard with `salary_publish=true`, `salary_currency="BRL"`, `salary_min=15000`, `salary_max=22000`, `role_family="Backend"`, `seniority="Senior"`, `country_iso2="BR"`, `work_model="Remote"` results in exactly one new row in `salary_benchmark_internal` within 5 seconds (async). Row contains all the structured fields, `company_size_band` derived from the company's size, and NO `tenant_id`/`company_id`/`job_id`/`user_id` columns.
- **AC-2:** Publishing the same job with `salary_publish=false` does NOT contribute a row. Verified by integration test asserting row count unchanged.
- **AC-(p1):** Async write failure (e.g., DB unavailable) does NOT block the publish flow. Verified by integration test that mocks the repository to throw; publish returns 200; failure logged at WARN.

### Hybrid 5-step strategy
- **AC-3:** Tuple `(Backend, Senior, BR, Remote)` with ≥30 internal rows and any external coverage returns `{source: "INTERNAL_BENCHMARK", confidence: "HIGH", n_samples: >=30, attribution: []}`. External rows are NOT consulted.
- **AC-4:** Tuple with 5-29 internal rows returns `{source: "BLENDED", confidence: "MEDIUM", n_samples: <internal_count>, attribution: [<external sources used>]}`. The `median` is the weighted average of internal_median and external_median per the formula in §0.
- **AC-5:** Tuple with <5 internal rows AND ≥1 external row returns `{source: <STACK_OVERFLOW|BLS|CAGED>, confidence: "MEDIUM", attribution: [<source>]}`. When multiple external sources match, the country-specific source is preferred (CAGED for BR, BLS for US).
- **AC-6:** Tuple with 0 internal AND 0 external rows falls through to LLM (Wave 31 path) and returns `{source: "LLM", confidence: "LOW"}`. The Wave 31 BYOK and bound-validation logic remains intact.
- **AC-(no-data):** Tuple with no data even from LLM fallback (LLM returns FALLBACK due to bound rejection) returns `{source: "NONE", confidence: "NONE", median: null, reasoning: "Insufficient data — manual entry required"}`.

### License attribution
- **AC-7:** When the response includes `attribution: ["STACK_OVERFLOW"]` (or any list including SO), the frontend `BenchmarkAttributionFooter` renders the exact string `"Salary benchmarks include data from Stack Overflow Developer Survey (CC BY-SA 4.0)"` linking to https://survey.stackoverflow.co/. Verified by E2E test.
- **AC-8:** When `attribution` includes BLS, the footer renders `"U.S. salary data: U.S. Bureau of Labor Statistics, OEWS"`. When CAGED, `"Dados de salário Brasil: CAGED/Ministério do Trabalho e Emprego"`.

### Privacy / cross-tenant
- **AC-9:** Cross-tenant attempt — a recruiter from tenant A queries the benchmark; the response is the same as a recruiter from tenant B for the same tuple (it's global by design). The endpoint requires `COMPANY_ADMIN` role; anonymous gets 401, USER role gets 403. Tenant ID claim is NOT used to filter benchmark data — this is the documented exception (ADR-024).
- **AC-10:** Reverse-correlation guard — when only 1-29 rows exist for a tuple, the response NEVER returns `INTERNAL_BENCHMARK` source. The minimum-30 threshold is structural protection. Verified by unit test seeding 29 rows and asserting the response source is BLENDED or external (not INTERNAL_BENCHMARK).

### External imports
- **AC-11:** Running `python tooling/import-stackoverflow-survey.py --year=2026` twice in succession results in 0 new rows on the second run (idempotent on `(source, role_family, seniority, country_iso2, admin1_code, year)`). Verified by integration test in CI (against a fixture CSV).
- **AC-12:** `POST /api/admin/benchmark/import-external` body `{source: "STACK_OVERFLOW", year: 2026}` requires `ROLE_ADMIN`. COMPANY_ADMIN gets 403. Successful run returns `{rowsInserted, rowsUpdated, rowsSkipped}`.

### BYOK preservation
- **AC-13:** When step 4 (LLM fallback) is reached AND the COMPANY_ADMIN has BYOK active, the LLM call routes through `ByokAwareLlmRouter.completeForUser(...)`. Cache is bypassed for the LLM step (Wave 31 semantics preserved). Internal/external/blended steps are NOT affected by BYOK (they don't call the LLM).

### Caching
- **AC-14:** Two consecutive identical benchmark queries within 24h: the second returns `fromCache: true` and the underlying repositories are NOT queried again (verified via Mockito spy in integration test).

### Performance
- **AC-(perf):** p95 of `GET /api/v1/salary/benchmark` cache-hit < 50ms. p95 of cache-miss INTERNAL_BENCHMARK path (DB percentile_cont query on indexed tuple) < 200ms. p95 of cache-miss LLM-fallback path bounded by Wave 31's existing 8s LLM timeout.

---

## 6. Data Model

### 6.1 `salary_benchmark_internal`

| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `role_family` | `VARCHAR(32) NOT NULL` | One of 11 values, soft enum |
| `seniority` | `VARCHAR(16) NOT NULL` | One of 7 values, soft enum |
| `country_iso2` | `CHAR(2) NOT NULL` | ISO 3166-1 alpha-2 |
| `admin1_code` | `VARCHAR(8)` | Optional state/region code (Wave 30 GeoNames) |
| `work_model` | `VARCHAR(16) NOT NULL` | Remote / Hybrid / On-site |
| `currency` | `CHAR(3) NOT NULL` | ISO 4217 |
| `salary_min` | `INTEGER NOT NULL` | Monthly, native currency |
| `salary_max` | `INTEGER NOT NULL` | Monthly, native currency |
| `company_size_band` | `VARCHAR(16) NOT NULL` | One of `1-10` / `11-50` / `51-200` / `201-1000` / `1000+` |
| `posted_at` | `TIMESTAMPTZ NOT NULL` | When the source job was published |

Index: `idx_bench_int_tuple` on `(role_family, seniority, country_iso2, work_model)`.

### 6.2 `salary_benchmark_external`

| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `source` | `VARCHAR(32) NOT NULL` | `STACK_OVERFLOW` / `BLS` / `CAGED` |
| `role_family` | `VARCHAR(32) NOT NULL` | Same soft enum as internal |
| `seniority` | `VARCHAR(16) NOT NULL` | |
| `country_iso2` | `CHAR(2) NOT NULL` | |
| `admin1_code` | `VARCHAR(8)` | Optional |
| `work_model` | `VARCHAR(16)` | Optional (BLS/CAGED don't always specify) |
| `currency` | `CHAR(3) NOT NULL` | ISO 4217 |
| `median` | `INTEGER NOT NULL` | Monthly, native currency |
| `p25` | `INTEGER` | Optional |
| `p75` | `INTEGER` | Optional |
| `sample_size` | `INTEGER` | Source dataset's reported n |
| `year` | `SMALLINT NOT NULL` | Source data year |
| `imported_at` | `TIMESTAMPTZ NOT NULL` | DEFAULT `now()` |

Unique constraint: `uq_bench_ext_tuple_year` on `(source, role_family, seniority, country_iso2, admin1_code, year)` — idempotency.
Index: `idx_bench_ext_tuple` on `(role_family, seniority, country_iso2)`.

### 6.3 `BenchmarkSuggestion` DTO

```java
public record BenchmarkSuggestion(
    Source source,                // INTERNAL_BENCHMARK | BLENDED | STACK_OVERFLOW | BLS | CAGED | LLM | NONE
    Confidence confidence,        // HIGH | MEDIUM | LOW | NONE
    String currency,
    Integer median,
    Integer p25,
    Integer p75,
    Integer nSamples,
    List<String> attribution,
    Instant generatedAt,
    boolean fromCache
) {
    public enum Source { INTERNAL_BENCHMARK, BLENDED, STACK_OVERFLOW, BLS, CAGED, LLM, NONE }
    public enum Confidence { HIGH, MEDIUM, LOW, NONE }
}
```

---

## 7. Open Questions for Fernando (with leans)

1. **Default-on or opt-in for benchmark contribution?** *Lean: opt-out per-job, default on.* Wave 31 already defaults `salary_publish=true`. We add a sub-toggle in tenant settings ("Contribute anonymously to platform salary benchmarks") that defaults to ON; sophisticated tenants can opt the entire tenant out. The network effect requires critical mass; default-on gets us there.
2. **Confidence thresholds — 5 / 30 — adjust?** *Lean: 5 for blended, 30 for HIGH — tune in Wave 32.1 based on first 60 days of monitoring.* We expose `salary_benchmark_internal_n_samples{tuple}` in Actuator; if the top-10 popular tuples cross 30 within 30 days, threshold is fine. If it takes 6 months, we lower to 20.
3. **Refresh cadence for external sources?** *Lean: annual manual.* Quarterly is overkill — SO Survey is annual; BLS OEWS is annual; CAGED updates monthly but the population behavior is stable enough that yearly aggregation is fine. Manual run via Python script keeps infra burden zero. If we ever want auto-cron, that's a Wave 33+ ADR.
4. **Show source explicitly in UI or hide for simplicity?** *Lean: show — transparency is the buzz angle.* The colored chip ("Internal benchmark · 245 samples · High confidence") is a trust signal; recruiters self-calibrate. Hiding it neuters the differentiator vs. Levels.fyi-style products.
5. **Currency normalization — do we ever convert FX?** *Lean: no in v1.* Store in native currency; queries are country-scoped, so we never blend BRL with USD. If a future wave adds cross-country comparison ("how does my Senior Backend salary in BR compare to US?"), that wave introduces an FX layer. Out of scope here.

---

## 8. Risks (with mitigations)

- **R-1: SO Survey CC BY-SA 4.0 share-alike obligation propagates.** Risk: if we expose row-level SO data publicly, our derived dataset must inherit CC BY-SA, constraining future commercial licensing. **Mitigation:** we DO NOT expose row-level SO data publicly. The `salary_benchmark_external` table is internal; the public API returns only aggregated suggestions (median/p25/p75 over many rows). Share-alike applies to *the data*, not to *aggregated statistics derived from many sources*. License attribution is rendered prominently. Documented as forever-decision in ADR-024.
- **R-2: Internal benchmark cold-start.** Risk: first 3-6 months post-launch, internal samples per popular tuple are <30. INTERNAL_BENCHMARK path returns nothing; we lean entirely on BLENDED + external + LLM. **Mitigation:** the 5-step strategy gracefully handles this — external/LLM paths cover the gap. UI explains "This suggestion uses external sources because the internal sample is small. Publishing your salary helps the benchmark grow." Adoption KPI: 30+ samples in top-5 popular tuples within 90 days.
- **R-3: BLS / CAGED occupation taxonomy doesn't match our `role_family` 1:1.** Risk: BLS SOC `15-1252` ("Software Developers") is broader than our split into Backend/Frontend/Full-stack/Mobile — mapping introduces approximation error. **Mitigation:** explicit mapping table documented in each import script's README. Inserted rows are tagged with `confidence:MEDIUM` not HIGH because of the approximation. UI tooltip on external sources notes "This is an approximate mapping from BLS SOC codes to InterviewMe role families."
- **R-4: Companies game the benchmark by publishing inflated salaries.** Risk: a company with hiring difficulty publishes a 50% inflated salary range with `salary_publish=true` to (a) attract candidates and (b) skew the benchmark upward. **Mitigation:** (a) we use median + p25/p75, not mean — outliers contribute less to median than to mean. (b) we flag rows where `salary_max / salary_min > 5` as anomalies (outside the normal 1.5x-2x band), tag them with `is_outlier=true` (future column, Wave 32.1 if needed), and exclude from aggregation. (c) the benchmark's network effect makes long-term gaming unprofitable: as more honest data accumulates, gamed rows are diluted.
- **R-5: Currency confusion when country_iso2 + currency mismatch.** Risk: a row is inserted with `country_iso2="BR"` but `currency="USD"` (a US-paid remote job posted in Brazil). The aggregation might confusingly blend BRL and USD ranges. **Mitigation:** the cache key + query tuple includes `currency` indirectly via country (queries are country-scoped; FX is never converted). When a single tuple has rows in two currencies (BR rows mostly BRL but a handful of USD-denominated remote jobs), we partition by currency in the aggregation: separate stats per currency, and the response returns the dominant currency for that tuple. Documented in `SalaryBenchmarkService.queryInternal()`.
- **R-6: External CSV format changes year-over-year.** Risk: SO Survey schema changes columns from one year to the next; our tooling breaks. **Mitigation:** import scripts validate column presence at startup and fail loudly with a clear error message ("expected column 'ConvertedCompYearly' not found — review SO 2027 schema and update mapping"). Tooling README links to current schema doc. Annual run = annual review opportunity.

---

## 9. Out of Scope (explicit)

- Real-time external source pulls (annual manual batch only).
- Currency normalization / FX conversion (each row stored in native currency; queries country-scoped).
- ML-trained regression model for salary prediction (median/p25/p75 from raw rows is enough; ML belongs to Wave 35+ if value emerges).
- Public-facing benchmarks API (CC BY-SA share-alike obligation makes this a deliberate ADR; downstream wave).
- Levels.fyi / Glassdoor / LinkedIn Salary Insights integration (proprietary, scrape-prohibited; documented as forever-excluded for legal/ToS risk).
- PDF / DOCX upload for seed external data sources (all imports CSV from documented public URLs).
- A/B test of internal-only vs. blended (5-step strategy is deterministic; no experiment infra).
- Backfill of pre-Wave-31 jobs (legacy `salary_range VARCHAR(100)` is unstructured — not parseable into structured rows reliably).
- Historical revision of benchmark rows (rows are immutable once inserted; if the source job is deleted or its salary edited post-publish, the benchmark row stays — anonymity already broke the link).
- Cross-country comparison ("how does my BR Senior Backend salary compare to US?" — out of scope; requires FX layer).

---

## 10. Wave Dependencies Summary

- **Wave 31 — REQUIRED.** Wave 31 ships the structured `salary_currency / salary_min / salary_max / role_family / seniority / country_iso2 / work_model` columns we read at publish-time. Wave 31's `SalarySuggestionService` becomes Wave 32's step-4 LLM fallback; the Wave 31 endpoint becomes a deprecated alias for one wave.
- **Wave 30 — REQUIRED for `country_iso2` + `admin1_code`.** Wave 30 ships GeoNames-backed structured location fields. Without Wave 30, the benchmark tuple's country dimension would be free-text and the queries would not work reliably. Wave 30 → Wave 31 → Wave 32 is the canonical chain.
- **Wave 28 audit + rate limiting — SOFT.** New `GET /api/v1/salary/benchmark` endpoint sits behind Wave 28's filter chain automatically. New audit tag `feature=SALARY_BENCHMARK_V2`.
- **Wave 24 BYOK — SOFT.** LLM step (step 4) routes through existing BYOK plumbing.

---

## 11. Success Metrics

- **Adoption (90 days post-deploy):**
  - At least 5 popular tuples cross `n_samples >= 30` (HIGH-confidence).
  - At least 15 popular tuples cross `n_samples >= 5` (BLENDED-eligible).
  - ≥ 60% of wizard salary-step renders return source ∈ {INTERNAL_BENCHMARK, BLENDED, external}, not LLM.
  - Salary publish opt-in rate increases ≥ 5 percentage points vs. Wave 31 baseline (driven by the nudge).

- **Quality:**
  - Confidence label distribution: ≥ 30% HIGH, ≥ 40% MEDIUM, ≤ 30% LOW (after 90 days).
  - Bound-rejection rate on LLM fallback step < 5% (inherited Wave 31 KPI).
  - Cache hit rate ≥ 70% on `/salary/benchmark` after 14 days.
  - 0 LGPD/privacy incidents tagged `feature=SALARY_BENCHMARK_V2`.
  - 0 license-attribution complaints from external source maintainers.

- **Performance:**
  - p95 cache-hit < 50ms.
  - p95 cache-miss INTERNAL_BENCHMARK path < 200ms.
  - p95 cache-miss LLM fallback < 5s (inherited Wave 31 budget).

- **Cost reduction:**
  - LLM call volume on the salary path drops by ≥ 60% post-cold-start (12 weeks after deploy) — measured via `LlmCallMetric WHERE feature='SALARY_BENCHMARK_V2'` count vs. Wave 31's `SALARY_SUGGEST` baseline.

---

## 12. License Attribution Reminder (PROMINENT — easy to forget at impl time)

Three external sources require attribution. Failure to render attribution = license violation = potential legal exposure. The implementation MUST satisfy all three:

| Source | License | Attribution string (rendered in UI footer when this source contributes) | Where to render |
|---|---|---|---|
| Stack Overflow Developer Survey | **CC BY-SA 4.0** | `Salary benchmarks include data from Stack Overflow Developer Survey (CC BY-SA 4.0)` | `BenchmarkAttributionFooter.tsx` when `attribution` includes `STACK_OVERFLOW` |
| BLS OEWS (US) | Public Domain (17 U.S.C. § 105) | `U.S. salary data: U.S. Bureau of Labor Statistics, OEWS` | Same component, when includes `BLS` |
| CAGED/MTE (Brasil) | Open Data (Lei nº 12.527/2011) | `Dados de salário Brasil: CAGED/Ministério do Trabalho e Emprego` | Same component, when includes `CAGED` |

Additionally:
- Each Python import script under `tooling/` MUST have a top-of-file attribution comment block matching the license.
- The CC BY-SA share-alike obligation is satisfied by NOT exposing row-level SO data publicly. We expose only aggregated statistics. If a future wave proposes a public benchmarks API that returns row-level data, that wave MUST file an ADR addressing CC BY-SA inheritance.
- Each entry in `salary_benchmark_external` MUST have `source` populated (not nullable). Audit query: `SELECT DISTINCT source FROM salary_benchmark_external` should return only `STACK_OVERFLOW`, `BLS`, `CAGED` — any other value is a bug.

**Final reminder for implementers:** before merging Wave 32, manually verify the attribution footer renders correctly for at least one suggestion that draws from each source.

---

## 13. ADR-024 Note

The deliberate de-tenanting of `salary_benchmark_internal` (Constitution Principle 4 exception) requires an ADR. This spec calls out the decision; the ADR will be written by `im-architect` as `specs/024-internal-salary-benchmark/adr-024-global-salary-benchmark.md` before impl-time. The ADR will cover: (a) options considered (per-tenant benchmark vs. global; opt-in vs. default), (b) chosen option (global with default-on opt-out + n>=30 guard), (c) reversal cost (1 quarter — schema change + data migration if we ever wanted to add tenant_id).

---

**Wave target:** 32
**Personas affected:** COMPANY_ADMIN (primary), candidates (downstream), platform admin, privacy officer
**Stories:** 12
**Open questions for Fernando:** 5 (all with leans)
**Acceptance criteria:** 14 (numbered) + 4 sub-criteria (perf, no-data, async-fail, cross-tenant)
**Risks:** 6
