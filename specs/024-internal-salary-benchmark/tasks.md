# Tasks 024 — Internal Salary Benchmark + Permissive Public Sources (Wave 32)

**Spec:** [spec.md](./spec.md)
**Plan:** [plan.md](./plan.md)
**Wave target:** 32
**Status:** Draft
**Owner:** im-task-decomposer (combined)

---

## Conventions

- Each task has an ID `T-NN`, a phase, an estimated effort (S=small ≤2h, M=medium ≤4h, L=large ≤8h), and dependencies.
- **Wave 31 dependency** is marked explicitly on tasks that touch Wave 31 code or assume Wave 31 columns are deployed.
- Tasks within a phase can run in parallel unless dependencies say otherwise. Phases run sequentially.
- "DoD" = Definition of Done: minimum bar for the task to be considered complete.

---

## Phase 0 — Foundation: ADR + schema

Cannot start anything else until ADR-024 is signed off and migrations are written.

### T-01 — Write ADR-024 for global benchmark de-tenanting (M, no deps)
- Owner: `im-architect`
- Output: `specs/024-internal-salary-benchmark/adr-024-global-salary-benchmark.md`
- Cover: options (per-tenant vs. global; opt-in vs. default), chosen option (global + default-on opt-out + n>=30 guard), reversal cost (1 quarter), Constitution Principle 4 exception rationale, privacy model.
- DoD: ADR file present, status `Accepted`, Fernando sign-off captured in PR description.

### T-02 — Liquibase migration for `salary_benchmark_internal` (S, deps: T-01)
- Path: `src/sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-create-salary-benchmark-internal.xml`
- Append `include` to `db.changelog-master.yaml`.
- DoD: migration runs cleanly on a fresh DEV DB; `\d salary_benchmark_internal` shows expected schema; rollback also runs cleanly.

### T-03 — Liquibase migration for `salary_benchmark_external` (S, deps: T-01)
- Path: `src/sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-create-salary-benchmark-external.xml`
- Append `include` to master changelog.
- DoD: migration runs; UNIQUE constraint enforced (`INSERT ... INSERT ... DUPLICATE` returns the conflict error); rollback runs cleanly.

### T-04 — `application.yml` configuration (S, deps: T-01)
- Add: `salary.benchmark.threshold.high=30`, `salary.benchmark.threshold.blended=5`.
- DoD: properties bound to a `@ConfigurationProperties` record loaded by `SalaryBenchmarkService`.

---

## Phase 1 — Backend domain: entities, repositories, DTOs

All can run in parallel after Phase 0.

### T-05 — `SalaryBenchmarkInternal` JPA entity (S, deps: T-02)
- Path: `com/interviewme/salary/benchmark/entity/SalaryBenchmarkInternal.java`
- All columns mapped; no `tenant_id` field — code comment explicitly notes the intentional omission.
- DoD: unit test `@DataJpaTest` saves a row and reads it back; field types match migration.

### T-06 — `SalaryBenchmarkExternal` JPA entity (S, deps: T-03)
- Path: `com/interviewme/salary/benchmark/entity/SalaryBenchmarkExternal.java`
- DoD: same as T-05.

### T-07 — `SalaryBenchmarkInternalRepository` with native query (M, deps: T-05)
- Path: `com/interviewme/salary/benchmark/repository/SalaryBenchmarkInternalRepository.java`
- Method: `findStatsForTuple(roleFamily, seniority, countryIso2, workModel)` returns `record TupleStats(long n, BigDecimal median, BigDecimal p25, BigDecimal p75, String currency)`.
- Native query using Postgres `percentile_cont WITHIN GROUP`. Currency: pick the modal currency for the tuple (since v1 doesn't normalize FX).
- DoD: unit test `@DataJpaTest` seeds 35 rows + verifies median/p25/p75 within expected band.

### T-08 — `SalaryBenchmarkExternalRepository` (S, deps: T-06)
- Standard Spring Data with `findFirstByRoleFamilyAndSeniorityAndCountryIso2OrderBySourcePreferredYearDesc(...)`.
- Helper that returns preferred source per country (CAGED for BR, BLS for US, SO for others).
- DoD: unit test asserts per-country preference.

### T-09 — DTOs and enums (S, deps: T-01)
- `SalaryBenchmarkRequest` (record, validation annotations).
- `BenchmarkSuggestion` (record + `Source` enum + `Confidence` enum).
- DoD: serialization round-trip JSON test passes (Jackson registers the enums correctly).

### T-10 — `JobPublishedEvent` (S, deps: T-01)
- Path: `com/interviewme/salary/benchmark/event/JobPublishedEvent.java`
- Spring `ApplicationEvent` carrying anonymized fields only (no IDs).
- DoD: simple instantiation test; field set is exactly the spec §6.1 columns.

---

## Phase 2 — Backend services + listener

### T-11 — `SalaryBenchmarkService` skeleton + `queryInternal` (M, deps: T-04, T-07)
- Implement `suggest(request)` with steps 1 + 2 + 5 (HIGH internal, BLENDED stub, NONE).
- Caching: inject `Cache<String, BenchmarkSuggestion> salaryBenchmarkCache`.
- DoD: unit tests `suggest_internalHighConfidence_returnsInternal()` + `suggest_threshold_n29/n30()` pass.

### T-12 — `SalaryBenchmarkService.queryExternal` + blending (M, deps: T-11, T-08)
- Add steps 3 + 4 of the 5-step strategy: external-only and BLENDED computation.
- Country-preference fallback for external source selection.
- DoD: unit tests `suggest_blendedRange_returnsBlended()` + `suggest_externalOnly_returnsExternal()` pass.

### T-13 — `SalaryBenchmarkService` LLM fallback wiring (M, deps: T-12, **Wave 31**)
- Inject `SalarySuggestionService` (Wave 31). Step 4: when no internal AND no external rows, delegate.
- Map `SalarySuggestion` → `BenchmarkSuggestion` (LOW confidence, source=LLM).
- Cache the LLM result the same way Wave 31 does (but via the new cache bean).
- DoD: unit test `suggest_noData_callsLlmFallback()` passes; BYOK preservation verified by inspection.

### T-14 — Refactor `SalaryCacheConfig` bean rename (S, deps: **Wave 31**)
- Rename `salarySuggestionCache` → `salaryBenchmarkCache`. Change generic type to `BenchmarkSuggestion`.
- Update Wave 31's `SalarySuggestionService` to use the renamed bean (or its own internal cache abstraction so that the rename is transparent — preferred path).
- DoD: app boots; Wave 31 endpoint still works; new endpoint also works.

### T-15 — `BenchmarkContributionListener` (M, deps: T-05, T-10)
- `@EventListener @Async` on `JobPublishedEvent`.
- Filter `salary_publish=false`; anonymize; derive `company_size_band`; save to repository; try/catch swallow.
- DoD: unit tests `handleEvent_publishTrue_writesRow()` + `handleEvent_publishFalse_skipsRow()` + `handleEvent_repoThrows_doesNotPropagate()` pass.

### T-16 — `JobPostingService.publish()` event publication (S, deps: T-10, T-15, **Wave 31**)
- After status flip + audit, publish `JobPublishedEvent` if salary fields are populated AND `salary_publish=true`.
- Use `ApplicationEventPublisher`.
- DoD: integration test publishes a job with structured salary, asserts row in `salary_benchmark_internal` within 5s.

---

## Phase 3 — Controllers + admin import

### T-17 — `SalaryBenchmarkController` (M, deps: T-13)
- Path: `com/interviewme/salary/benchmark/SalaryBenchmarkController.java`
- `GET /api/v1/salary/benchmark` with query params, `@PreAuthorize("hasRole('COMPANY_ADMIN')")`.
- INTENTIONAL exception comment block on the method (see plan §5.4).
- DoD: integration test covers AC-3, AC-4, AC-5, AC-6, AC-9 (cross-tenant identical); 401/403 paths covered.

### T-18 — Wave 31 alias deprecation (S, deps: T-17, **Wave 31**)
- `SalarySuggestionController` (Wave 31): add `Deprecation: true` + `Sunset` headers.
- Internal: route to `SalaryBenchmarkService.suggest(...)` and map response down to legacy `SalarySuggestion` shape.
- DoD: existing Wave 31 integration tests still pass; new test asserts response header present.

### T-19 — `BenchmarkAdminController.importExternal()` (M, deps: T-08, T-06)
- Path: `com/interviewme/salary/benchmark/admin/BenchmarkAdminController.java`
- `POST /api/admin/benchmark/import-external` with `ROLE_ADMIN` gate.
- Reads CSV from `/tmp/benchmark-imports/{source}-{year}.csv`. Validates schema. Idempotent ON CONFLICT upsert.
- DoD: integration test seeds a fixture CSV; first run inserts N rows; second run = 0 inserted; non-admin → 403 verified.

### T-20 — Audit metric tags (S, deps: T-13)
- Add `feature=SALARY_BENCHMARK_V2` tag value to `LlmCallMetric` in step 4 path.
- New Actuator counters: `salary_benchmark_query_total{source}`, `salary_benchmark_threshold_crossing_total`.
- DoD: hit endpoint multiple times, verify `/actuator/metrics/salary_benchmark_query_total` returns expected source breakdown.

---

## Phase 4 — Tooling: Python import scripts

These can run in parallel with Phase 3 once Phase 1 entity/migration work is done.

### T-21 — `tooling/import-stackoverflow-survey.py` (L, deps: T-03)
- License header: CC BY-SA 4.0 attribution comment block (top 30 lines).
- `--year=YYYY` flag + `--db-url=...`.
- Downloads SO Survey CSV; maps DevType/YearsCodePro/Country to our schema; computes percentiles per (country, devtype) bucket; idempotent insert.
- DoD: runs against fixture CSV, inserts expected rows; re-runs cleanly; license header validated by tooling test.

### T-22 — `tooling/import-bls-oews.py` (L, deps: T-03)
- License header: Public Domain.
- Downloads BLS national + state OEWS; maps SOC codes to role_family; emits rows with `country_iso2='US'` + `admin1_code` per state.
- DoD: same DoD pattern as T-21.

### T-23 — `tooling/import-caged.py` (L, deps: T-03)
- License header: CAGED/MTE attribution.
- Downloads CAGED yearly aggregate or assembles 12 monthly CSVs; CBO → role_family mapping.
- DoD: same DoD pattern as T-21.

### T-24 — `tooling/README.md` + fixtures (S, deps: T-21, T-22, T-23)
- README documenting all three sources with license obligations restated.
- `tooling/fixtures/` with tiny CSVs (5-10 rows each) for tooling tests.
- DoD: README links to each source's homepage; fixtures present; CI tooling tests green.

### T-25 — Tooling tests (Python `pytest`) (M, deps: T-24)
- `tooling/tests/test_imports.py`: per-script idempotency + license-header presence.
- DoD: runs in CI; green.

---

## Phase 5 — Frontend integration

### T-26 — TypeScript types (S, deps: T-09)
- `frontend/src/types/jobPosting.ts`: add `BenchmarkSuggestion` type + `Source` + `Confidence` enums (string union types).
- Mark `SalarySuggestion` as `@deprecated`.
- DoD: `npx tsc --noEmit` clean.

### T-27 — API client `getBenchmark` (S, deps: T-17, T-26)
- `frontend/src/api/jobPostingApi.ts`: add `getBenchmark(req: SalaryBenchmarkRequest): Promise<BenchmarkSuggestion>`.
- Mark `suggestSalary` as `@deprecated` JSDoc.
- DoD: TypeScript types match backend response; tested via mock fetch in component test.

### T-28 — `BenchmarkSourceChip.tsx` (M, deps: T-26)
- Path: `frontend/src/components/salary/BenchmarkSourceChip.tsx` (~80 lines).
- Color-coded MUI Chip: HIGH=success, MEDIUM=info, LOW=default, NONE=warning.
- Label format: `<sourceLabel> · <n_samples>` for internal/blended; just `<sourceLabel>` for external/LLM/none.
- DoD: Storybook (or component test) covers all source/confidence combinations.

### T-29 — `BenchmarkAttributionFooter.tsx` (M, deps: T-26)
- Path: `frontend/src/components/salary/BenchmarkAttributionFooter.tsx` (~60 lines).
- Renders one line per `attribution[]` entry, each with the exact license string from spec §12 + a link to the source homepage.
- Returns null if `attribution` is empty.
- DoD: component test asserts exact strings + links per source.

### T-30 — `SalaryRangeInput.tsx` integration (M, deps: T-27, T-28, T-29, **Wave 31**)
- Swap `suggestSalary` → `getBenchmark` call.
- Render `<BenchmarkSourceChip>` above the salary inputs.
- Render `<BenchmarkAttributionFooter>` below the publish toggle.
- Add salary-publish nudge tooltip ("Make salary public — your data helps everyone").
- DoD: existing Wave 31 integration tests still pass; new test asserts chip + footer render correctly.

### T-31 — i18n bundles (S, deps: T-28, T-29)
- New `frontend/src/locales/{en,pt-BR}/salaryBenchmark.json`.
- Register namespace in `i18n.ts`.
- DoD: all keys present in both languages; missing-key linter clean.

---

## Phase 6 — Tests + rollout

### T-32 — Backend unit + integration tests (L, deps: T-11..T-20)
- Round out tests listed in plan §6.1 + §6.2.
- DoD: `:backend:test` all green; AC-1, AC-2, AC-3, AC-4, AC-5, AC-6, AC-9, AC-10, AC-11, AC-12, AC-13, AC-14 + AC-(perf), AC-(no-data), AC-(p1) covered.

### T-33 — E2E tests (M, deps: T-30, T-31)
- New `interview-me-test-prj/src/tests/jobs/salary-benchmark.spec.ts` covering: `internal_benchmark_high_confidence`, `blended_with_attribution`, `llm_fallback_no_data`, `attribution_footer_renders`.
- Update `CompanyJobWizardPage.ts` Page Object with new locators.
- DoD: `npm run test:jobs` green against DEV; AC-7, AC-8 covered.

### T-34 — DEV deployment + initial external imports (M, deps: T-32, T-33)
- Bump version (PATCH, since this is non-breaking — Wave 31 alias preserved).
- `bash buildImage.sh` + `cd others/docker && docker compose up -d`.
- Run one-time backfill SQL (plan §7 step 2) to seed `salary_benchmark_internal` from existing Wave 31 rows.
- Run `tooling/import-stackoverflow-survey.py --year=2025` against DEV (latest available).
- Run `tooling/import-bls-oews.py --year=2025`.
- Run `tooling/import-caged.py --year=2025`.
- DoD: DEV serving the new endpoint; manual smoke test of wizard renders chip + footer for at least one HIGH-confidence tuple.

### T-35 — License attribution manual review (S, deps: T-34)
- Manually verify in DEV UI that for at least one suggestion drawing from each source, the attribution footer renders the EXACT string per spec §12.
- Document the verification in PR description.
- DoD: screenshots attached to PR; signoff from im-reviewer.

### T-36 — PROD deploy gating + commit (S, deps: T-34, T-35)
- Wait for ≥ 24h on DEV with valid metrics + at least one query of each source path observed in `salary_benchmark_query_total{source}`.
- Commit: gradle.properties + frontend/package.json version bump + all code.
- Push.
- Ask Fernando for PROD deploy approval.
- DoD: PROD compose updated; PROD deploy successful; post-deploy smoke test green.

---

## Summary

- **Phase 0 — Foundation:** 4 tasks (T-01..T-04). ~1.5 days.
- **Phase 1 — Domain layer:** 6 tasks (T-05..T-10). ~1.5 days.
- **Phase 2 — Services + listener:** 6 tasks (T-11..T-16). ~3 days.
- **Phase 3 — Controllers + admin:** 4 tasks (T-17..T-20). ~2 days.
- **Phase 4 — Tooling:** 5 tasks (T-21..T-25). ~3 days. Parallelizable with Phase 3.
- **Phase 5 — Frontend:** 6 tasks (T-26..T-31). ~2.5 days. Parallelizable with Phase 4.
- **Phase 6 — Tests + rollout:** 5 tasks (T-32..T-36). ~3 days.

**Total: 36 tasks. ~14-16 working days for one engineer; ~8-10 with two engineers parallelizing Phase 3 + 4 + 5.**

Wave 31 dependencies marked on tasks T-13, T-14, T-16, T-18, T-30 — these tasks assume Wave 31 is fully shipped (frontend wizard live, structured salary columns deployed, `SalarySuggestionService` callable from new code).
