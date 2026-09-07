# Tasks: Reverse Fit Score (C4)

**Feature ID:** 029-reverse-fit-score
**Status:** Not Started
**Created:** 2026-05-06
**Last Updated:** 2026-05-06

---

## Task Status Legend

- `[ ]` Not Started
- `[P]` In Progress
- `[X]` Completed
- `[B]` Blocked
- `[S]` Skipped

## Tags

- **[DATA]** — schema / persistence
- **[SIMPLE]** — Simplicity First
- **[MODULAR]** — module / line budgets
- **[SECURITY]** — auth / tenant isolation
- **[OBSERV]** — logging / metrics
- **[I18N]** — translation
- **[E2E]** — end-to-end test
- **[DOCKER]** — build / deploy

---

## Phase 1 — Backend Foundation (6h)

- [ ] **T001** [DATA] Create Liquibase migration `{TIMESTAMP}-job-posting-transparency-fields.xml` adding 18 nullable columns to `job_posting` (equity_pct_min/max, signing_bonus_disclosed, signing_bonus_amount, work_regime, timezone_overlap_hours, travel_percent, team_size, async_sync, oncall_expectation, eng_pm_ratio, eng_product_ratio, primary_stack JSONB, secondary_stack JSONB, interview_stages_count, interview_total_hours_estimate, takehome, takehome_hours). Include `<rollback>` for each column. Register in `db.changelog-master.yaml`. **(0.75h)**

- [ ] **T002** [DATA] Extend `JobPosting.java` entity with the 18 new fields, JPA annotations matching Wave 31 patterns (BigDecimal for percentages, `@Type(JsonBinaryType.class)` for stack arrays, `@Enumerated(EnumType.STRING)` is intentionally NOT used — we keep enums as `String` columns for simpler validation, mirroring `work_model` precedent). **(0.5h)**

- [ ] **T003** [MODULAR] Create package-private `TransparencyWeights.java` constants class containing the full weight table (35/15/20/10/20 across categories, with field-level breakdown matching FR-DATA-1) plus the `THRESHOLD = 80` constant and the `Math.round` rounding contract. Single source of truth referenced by both `JobTransparencyService` and `JobPostingTransparencyCriteria`. **(0.75h)**

- [ ] **T004** [JAVA21] Create `JobTransparencyBadge.java` record DTO with nested `CategoryBreakdown` record (compensation, regime, culture, stack, process). Factory method `empty()` returning a zero-score badge for legacy jobs. **(0.25h)**

- [ ] **T005** [MODULAR][SIMPLE] Create `JobTransparencyService.java` (≤180 LOC) with `compute(JobPosting) → JobTransparencyBadge` and per-category private helpers. Implements renormalization for `salary_publish=false` (Compensation salary triple removed from numerator AND denominator; remaining 80-pt base scaled to 100). **(2h)**

- [ ] **T006** [JAVA21] Write `JobTransparencyServiceTest.java` covering 30 scenarios: all-null (score=0), all-filled (score=100), `salary_publish=false`+rest-filled (score=100 after renorm), `takehome=false` auto-credit, boundary 79.5→80 round-up, each category isolated subscore correctness, triples requiring all-3-filled (e.g., salary_min without salary_max contributes 0 to that triple), array `primary_stack` requiring ≥3 items to count, etc. Target 100% line coverage on `JobTransparencyService`. **(1.5h)**

- [ ] **T007** [OBSERV] Add INFO log in `JobTransparencyService.compute` (single line, low-cardinality): `log.info("transparency.computed jobId={} score={} isTransparent={}", id, score, isTransparent)`. Uses `@Slf4j`. **(0.25h)**

---

## Phase 2 — Backend Read & Write Paths (5h)

- [ ] **T008** [JAVA21] Extend `JobPostingRequestDto` (record) with the 18 new optional fields and bean-validation annotations: `@Min(0) @Max(100)` for percentages, `@Pattern("^\\d+:\\d+$")` for ratios, `@Size(max=8)` + element `@Size(max=40)` for stack arrays, `@Min(1) @Max(10)` for interview_stages_count. Cross-field validation (equity_min ≤ equity_max, salary_min ≤ salary_max) via custom `@AssertTrue` method. **(0.75h)**

- [ ] **T009** [DATA] Extend `JobPostingMapper` (MapStruct or hand-rolled — match existing pattern) to map the new fields request↔entity↔public-DTO. **(0.5h)**

- [ ] **T010** [DATA][SECURITY] Extend `JobPostingService.save` and `update` to accept the new fields. Verify tenant scoping unchanged. Add `@Transactional` (write) — already present, verify. **(0.5h)**

- [ ] **T011** [JAVA21] Extend `JobPostingPublicDto` (record) with `transparencyBadge: JobTransparencyBadge` field. **(0.25h)**

- [ ] **T012** [SIMPLE] Wire `JobTransparencyService.compute` into the response mappers — both single-job (`getBySlug`) and list (`listPublic`). Compute lazily per row in the streaming map; no eager pass needed because each entity already loaded. **(0.5h)**

- [ ] **T013** [DATA][MODULAR] Create `JobPostingTransparencyCriteria.java` (≤150 LOC) building a `Specification<JobPosting>` with a JPA `CriteriaBuilder.selectCase()` SQL CASE expression that mirrors `TransparencyWeights`. Returns `cb.greaterThanOrEqualTo(scoreExpression, threshold)`. **(1.5h)**

- [ ] **T014** [DATA] Add `minTransparency` query param (0–100, default 0) to `PublicJobController.list` and the underlying `JobPostingService.listPublic`. Validate with `@Min(0) @Max(100)`; else 400. Combine with existing Specifications via `Specification.and(...)`. **(0.5h)**

- [ ] **T015** [DATA] Write `PublicJobTransparencyFilterIT.java` integration test: seed 5 jobs with controlled scores (0, 25, 60, 80, 95), assert `minTransparency=75` returns 2 (80, 95), `=50` returns 3, `=0` returns 5. **(0.75h)**

- [ ] **T016** [SECURITY] Extend (or add) tenant-isolation integration test covering the new fields: tenant A cannot PUT new transparency fields on tenant B's job (expect 403). **(0.5h)**

- [ ] **T017** [DATA] Write `JobTransparencyCriteriaSqlIT.java` parity test: 10 hand-crafted rows persisted, run both `JobTransparencyService.compute(job).score()` and the SQL CASE via Specification (`SELECT id, score_expr FROM job_posting`); assert both produce identical scores per row. Catches drift between Java and SQL. **(1h)**

---

## Phase 3 — Frontend Public Surface (5h)

- [ ] **T018** [MODULAR] Create `src/frontend/src/components/public-job/TransparencyPanel.tsx` (≤280 LOC). Props: `{ badge, jobPosting }`. Renders header (score + colored progress bar + tooltip), 5 collapsible accordions per category, "Not disclosed" vs "Hidden by employer" muted styles. Uses MUI `Stack`, `LinearProgress`, `Accordion`, `Chip`, `Tooltip`. **(2h)**

- [ ] **T019** [MODULAR] Create `src/frontend/src/components/public-job/TransparencyBadgeChip.tsx` (≤60 LOC). Renders the "Transparent" chip in hero when `badge.isTransparent`. Uses Wave 30.3 `BrandedThemeProvider` brand color + Wave 27 `wcagContrast.ts` for foreground. **(0.5h)**

- [ ] **T020** [SIMPLE] Mount `<TransparencyPanel/>` on `PublicJobPage.tsx` between hero and JobFitChat CTA. Mount `<TransparencyBadgeChip/>` inside the hero next to the company name when `isTransparent`. Subpath-aware: any internal `<a>` uses `import.meta.env.BASE_URL`. **(0.5h)**

- [ ] **T021** [SIMPLE] Extend `JobsListPage.tsx`: add MUI `ToggleButtonGroup` chip filter ("Any" / "≥50%" / "≥75%" / "Transparent ≥80%"). Thread `minTransparency` URL search param via `useSearchParams`. Pass to API client. **(0.75h)**

- [ ] **T022** [MODULAR] Add small score badge to each job card on `JobsListPage` — colored dot + "82%" for non-transparent, full chip for ≥80%. Reuse color logic from `TransparencyPanel`. **(0.25h)**

- [ ] **T023** [SIMPLE] Empty-state for `JobsListPage` when filter returns 0 results: "No jobs match this transparency threshold — try lowering it." (i18n key `transparency.filter.emptyState`). **(0.25h)**

- [ ] **T024** [I18N] Create `src/frontend/src/i18n/locales/en/transparency.json` and `pt-BR/transparency.json` with all keys enumerated in plan §i18n. Register namespace in `i18n.ts`. **(0.75h)**

---

## Phase 4 — Frontend Admin Wizard (4h)

- [ ] **T025** [MODULAR] Create `src/frontend/src/hooks/useTransparencyScore.ts` (≤120 LOC). Pure TS function mirroring `JobTransparencyService` weights and renormalization. `useMemo`-wrapped. Documented as "mirror of backend constants — keep in sync with TransparencyWeights.java". **(1h)**

- [ ] **T026** [MODULAR] Create `src/frontend/src/components/job-form/TransparencyTab.tsx` (≤280 LOC). All 18 fields grouped by category (5 sections). Uses `react-hook-form` `Controller` + `watch`. Live meter at top driven by `useTransparencyScore(watch())`. Field-level validation (equity_min ≤ equity_max etc.) via existing form validation hooks. **(1.75h)**

- [ ] **T027** [SIMPLE] Mount `<TransparencyTab/>` as a new tab in `JobFormWizard.tsx`. Tab label `wizard.tabLabel` (i18n). **(0.5h)**

- [ ] **T028** [SIMPLE] Wire form submit: ensure all 18 fields pass through to `PUT /api/v1/jobs/{id}` and `POST /api/v1/jobs`. Existing form-submit handler already maps known fields; extend to include the new ones. Verify save+reload round-trip on DEV. **(0.5h)**

- [ ] **T029** [I18N] Verify all wizard labels, tooltips, and validation messages have en + pt-BR keys in `transparency.json`. **(0.25h)**

---

## Phase 5 — E2E + Deploy (4h)

- [ ] **T030** [E2E] Create `e2e/tests/reverse-fit-score.spec.ts`. Steps: (1) login as Sigma `COMPANY_ADMIN` via API helper; (2) navigate to job edit, fill 80%+ of new fields, save; (3) logout; (4) visit `/jobs/sigma/senior-fullstack-typescript-sigma` — assert Transparent badge in hero + panel score ≥80; (5) visit `/jobs`, apply filter `≥75%`, assert seeded job present with score badge; (6) tighten to `≥80%`, still present; (7) drop to `Any`, still present alongside legacy jobs. Use POM pattern. Use relative paths (no leading `/`). **(2h)**

- [ ] **T031** [E2E] Add `TransparencyPanelPage` Page Object in `e2e/src/pages/` exposing typed locators (scoreText, badge, accordions, filterChips). Re-export from `e2e/src/pages/index.ts`. Max 150 LOC per POM constitution. **(0.5h)**

- [ ] **T032** [DOCKER] Bump version: `src/gradle.properties` `appVersion=1.42.0` (MINOR), `src/frontend/package.json` `"version": "1.42.0"`. **(0.1h)**

- [ ] **T033** [DOCKER] Build: `cd src && bash buildImage.sh`. **(0.4h)**

- [ ] **T034** [DOCKER] Deploy DEV: `cd src/others/docker && docker compose up -d`. Verify migration applied via container log grep. **(0.25h)**

- [ ] **T035** [E2E] Run E2E against DEV: `cd e2e && TEST_ENV=dev npx playwright test reverse-fit-score.spec.ts`. Iterate until green. **(0.5h)**

- [ ] **T036** [SIMPLE] Commit + push (workflow step 4–5 of Post-Change Workflow). Ask user permission for PROD deploy (workflow step 6). **(0.25h)**

---

## Phase 6 — Documentation Touch-Ups (1h)

- [ ] **T037** [SIMPLE] Update `.specify/memory/project-overview.md` "Current Status" → add Wave 32 (Reverse Fit Score) under Shipped marketplace surfaces. Brief paragraph (4–6 lines) covering: feature, score formula reference, backwards compat, threshold = 80. **(0.5h)**

- [ ] **T038** [SIMPLE] Update `ROADMAP.md` at workspace root — mark spec 029 as Shipped with version reference. **(0.25h)**

- [ ] **T039** [SIMPLE] Mark `specs/029-reverse-fit-score/spec.md` and `plan.md` `Status: Completed` post-deploy. **(0.25h)**

---

## Summary

| Phase | Est. Hours |
|---|---|
| Phase 1 — Backend Foundation | 6.0 |
| Phase 2 — Backend Read & Write | 5.0 |
| Phase 3 — Frontend Public Surface | 5.0 |
| Phase 4 — Frontend Admin Wizard | 4.0 |
| Phase 5 — E2E + Deploy | 4.0 |
| Phase 6 — Documentation | 1.0 |
| **Total** | **25.0 hours (~3 days)** |

**Total Tasks:** 39

---

## Progress Summary

**Total Tasks:** 39
**Completed:** 0
**In Progress:** 0
**Blocked:** 0
**Skipped:** 0
**Completion:** 0%

---

**Last Updated:** 2026-05-06
