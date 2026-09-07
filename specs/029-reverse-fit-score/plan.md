# Implementation Plan: Reverse Fit Score (C4)

**Feature ID:** 029-reverse-fit-score
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Executive Summary

Extend `JobPosting` with ~18 nullable structured columns covering compensation, work regime, culture, tech stack, and process disclosure. Add a single pure-function service `JobTransparencyService` that maps a `JobPosting` to a computed `JobTransparencyBadge` (score, isTransparent, per-category breakdown). Surface the badge on the public job DTO; render a `TransparencyPanel.tsx` on the public job page; add a "Transparency" tab to the existing job wizard with a live meter; add a `minTransparency=N` query filter to the public job list endpoint and a chip-group filter to the job list page.

The score is **computed-on-read**, not persisted as a column. Rationale: keeps the schema simple, lets the weighting table evolve without backfill migrations, and is cheap (≤18 field reads → ~50ns of math). The list filter (`WHERE` on the score) is implemented via a **SQL CASE expression on the raw fields** so we never read into memory and never need a generated column or trigger.

**Key Deliverables:**
- 1 Liquibase migration (`yyyyMMddHHmmss-job-posting-transparency-fields.xml`) — additive, nullable columns, fully rollback-able.
- Backend: 1 new service (`JobTransparencyService`), 1 new DTO (`JobTransparencyBadge`), extensions to `JobPostingService`, `JobPostingController`, `PublicJobController`, `JobPostingDto`, plus a `JobPostingTransparencyCriteria` for the SQL filter.
- Frontend: 1 new component (`TransparencyPanel.tsx`), extensions to `JobFormWizard.tsx` (new tab), `JobsListPage.tsx` (filter chip group + card badge), `PublicJobPage.tsx` (panel + hero badge).
- i18n: `transparency.json` namespace in en + pt-BR.
- E2E: `reverse-fit-score.spec.ts`.

**Timeline:** ~3 days (24 hours of focused work).
**Complexity:** Medium.

---

## Constitution Check

**Principle 1: Simplicity First** — PASSED.
- Pure data + pure function. No new services, queues, jobs, or LLM calls. The score function fits in <120 LOC. Filter is a single SQL CASE.

**Principle 4: Data Sovereignty / Multi-Tenant** — PASSED.
- All new columns ride `job_posting`, already filtered by `tenantFilter`. No cross-tenant exposure.

**Principle 7: Security** — PASSED.
- Reuses existing `COMPANY_ADMIN` authorization + tenant scoping. `salary_publish=false` honored. No new PII.

**Principle 9: Freemium** — PASSED.
- Badge is free. Strategic positioning, not paid feature.

**Principle 10: Modularity** — PASSED.
- `JobTransparencyService` ≤200 LOC. `TransparencyPanel.tsx` ≤300 LOC. New form-tab component ≤300 LOC.

**Principle 11: Database Schema Evolution** — PASSED.
- Single timestamp-named Liquibase changeset. All `addColumn` operations include `<rollback><dropColumn/></rollback>`. No data migration. No downtime.

Principles 2, 3, 5, 6, 12, 13, 14: N/A or trivially satisfied (no Docker changes, standard Java records, no AI, basic INFO log on score compute, no async, no LinkedIn integration, no domain events).

### Overall Constitution Compliance: PASSED

---

## Technical Architecture

### Component Diagram

```
┌────────────────────────────────────────────────────────────────────┐
│  Frontend (React)                                                   │
│                                                                      │
│  ┌─────────────────────────────────┐   ┌─────────────────────────┐ │
│  │ JobFormWizard.tsx (extended)    │   │ JobsListPage.tsx (ext.) │ │
│  │   └── TransparencyTab.tsx (NEW) │   │   └── filter chip group │ │
│  │       └── live meter (client)   │   │   └── card score badge  │ │
│  └─────────────────────────────────┘   └─────────────────────────┘ │
│                                                                      │
│  ┌─────────────────────────────────┐                                │
│  │ PublicJobPage.tsx (ext.)        │                                │
│  │   └── TransparencyPanel.tsx (NEW)                               │
│  │       └── hero badge chip                                       │
│  └─────────────────────────────────┘                                │
└────────────────────────────────────────────────────────────────────┘
                                │ REST
┌────────────────────────────────────────────────────────────────────┐
│  Backend (Spring Boot)                                              │
│                                                                      │
│  ┌────────────────────────┐  ┌────────────────────────────────────┐│
│  │ JobPostingController   │  │ PublicJobController                ││
│  │  (extended write paths)│  │  (extended read DTO + list filter) ││
│  └─────────────┬──────────┘  └────────────────┬───────────────────┘│
│                │                                │                   │
│                └──────────────┬─────────────────┘                   │
│                               ▼                                     │
│  ┌──────────────────────────────────────────────────────────────┐ │
│  │ JobPostingService (extended)                                 │ │
│  │   - save/update accepts new fields                           │ │
│  │   - listPublic accepts minTransparency param                 │ │
│  └────────────────────────┬─────────────────────────────────────┘ │
│                           │                                        │
│        ┌──────────────────┼──────────────────────┐                │
│        ▼                  ▼                      ▼                │
│  ┌─────────────┐  ┌─────────────────┐  ┌──────────────────────┐  │
│  │ JobPosting  │  │ JobTransparency │  │ JobPostingTransparency│ │
│  │ Repository  │  │ Service (NEW)   │  │ Criteria (NEW)        │ │
│  │  (Spec API  │  │   - pure fn     │  │   - SQL CASE expr     │ │
│  │   filter)   │  │   - returns     │  │     for score-on-read │ │
│  │             │  │     Badge DTO   │  │     filter in WHERE   │ │
│  └─────────────┘  └─────────────────┘  └──────────────────────┘  │
└────────────────────────────────────────────────────────────────────┘
                               │
                               ▼
┌────────────────────────────────────────────────────────────────────┐
│  PostgreSQL  — job_posting (additive nullable columns)              │
└────────────────────────────────────────────────────────────────────┘
```

### Request Flow: Candidate filters job list by transparency

1. User selects "≥75%" chip on `/jobs`.
2. Frontend calls `GET /api/public/v1/jobs?minTransparency=75&country=...&seniority=...`.
3. `PublicJobController.list(...)` validates param ∈ [0,100], delegates to `JobPostingService.listPublic(criteria)`.
4. `JobPostingService` builds a Spring Data Specification: existing predicates + `JobPostingTransparencyCriteria.minScore(75)` which contributes a SQL `CASE WHEN ... END >= 75` expression in `WHERE`.
5. PostgreSQL evaluates the CASE per row using the persisted nullable columns; index on `(tenant_id, status)` carries through.
6. Service maps each result to `JobPostingPublicDto` and computes `transparencyBadge` per row via `JobTransparencyService.compute(jobPosting)`.
7. Response returned. Frontend renders cards with score badges.

---

## Technology Stack

### Core Framework

- **Spring Boot 4.x, Java 25** — unchanged.
- **PostgreSQL 18** — unchanged.
- **Liquibase 4.25+** — unchanged.

### New Dependencies

**None.** Implementation uses only existing infrastructure (Spring Data JPA Specifications already in use post-Wave 23, Hibernate JsonBinaryType already wired for `required_skills` etc.).

### Frontend

- **No new packages.** MUI components (`Stack`, `LinearProgress`, `Chip`, `Accordion`, `Tooltip`) already available.
- **react-hook-form** already used by Wave 23 wizard — extended with `watch` on transparency fields for the live meter.

---

## Service Decomposition

### Backend Services (Java)

**`JobTransparencyService` (NEW)**
- Path: `backend/src/main/java/com/interviewme/service/JobTransparencyService.java`
- Responsibility: pure function `compute(JobPosting) → JobTransparencyBadge`. Stateless `@Service`.
- Public methods:
  - `JobTransparencyBadge compute(JobPosting job)`
  - `int computeScore(JobPosting job)` (convenience for tests)
- Internal: per-category sub-computations (`scoreCompensation`, `scoreRegime`, `scoreCulture`, `scoreStack`, `scoreProcess`), the weighting table (private static constants), and renormalization logic for `salary_publish=false`.
- Line budget: ~180 LOC.

**`JobPostingTransparencyCriteria` (NEW)**
- Path: `backend/src/main/java/com/interviewme/specification/JobPostingTransparencyCriteria.java`
- Responsibility: build a `Specification<JobPosting>` for `minTransparency`. Constructs a `CriteriaBuilder.selectCase()` expression mirroring the same weights as `JobTransparencyService`.
- Public methods: `static Specification<JobPosting> minScore(int threshold)`.
- **Critical invariant**: weights/logic in this class MUST stay in sync with `JobTransparencyService`. Both reference a shared private constants class `TransparencyWeights` (NEW) to avoid drift.
- Line budget: ~150 LOC.

**`TransparencyWeights` (NEW, package-private)**
- Path: `backend/src/main/java/com/interviewme/service/TransparencyWeights.java`
- Responsibility: hold the weight table as `static final` constants. Single source of truth shared between `JobTransparencyService` and `JobPostingTransparencyCriteria`.
- Line budget: ~60 LOC.

**`JobPostingService` (EXTENDED)**
- Add `listPublic(criteria)` to accept `minTransparency` filter (delegates to Specification).
- Extend `save`/`update` paths to accept the new fields (DTO already mapped via existing `JobPostingMapper`).

**`JobPostingController` (EXTENDED)**
- DTO bindings extended via `JobPostingRequestDto` (record). New optional fields with `@Min/@Max/@Pattern` validations.

**`PublicJobController` (EXTENDED)**
- `GET /api/public/v1/jobs` accepts `?minTransparency=N` query param.
- `GET /api/public/v1/jobs/{slug}` returns extended DTO with `transparencyBadge`.

### Frontend Modules (React/TypeScript)

**`TransparencyPanel.tsx` (NEW)**
- Path: `src/frontend/src/components/public-job/TransparencyPanel.tsx`
- Responsibility: render the score + 5-category accordion breakdown on the public job page.
- Props: `{ badge: JobTransparencyBadge; jobPosting: JobPostingPublicDto }`.
- Line budget: ~280 LOC.

**`TransparencyBadgeChip.tsx` (NEW)**
- Path: `src/frontend/src/components/public-job/TransparencyBadgeChip.tsx`
- Responsibility: small chip rendered in hero when `isTransparent=true`. Uses `BrandedThemeProvider` (Wave 30.3) + `wcagContrast.ts` (Wave 27).
- Line budget: ~60 LOC.

**`TransparencyTab.tsx` (NEW)**
- Path: `src/frontend/src/components/job-form/TransparencyTab.tsx`
- Responsibility: form section in the wizard. All 18 fields grouped by category. Live meter computed via `useTransparencyScore(formState)` hook.
- Line budget: ~280 LOC.

**`useTransparencyScore.ts` (NEW)**
- Path: `src/frontend/src/hooks/useTransparencyScore.ts`
- Responsibility: client-side mirror of the backend score function. Pure TS function + `useMemo` wrapper. Same weights table (mirrored constant).
- Line budget: ~120 LOC.

**`JobsListPage.tsx` (EXTENDED)**
- Add filter chip group; thread `minTransparency` query param through API call; render small score badges on cards.

**`PublicJobPage.tsx` (EXTENDED)**
- Mount `<TransparencyPanel/>` between hero and JobFitChat CTA. Mount `<TransparencyBadgeChip/>` in hero when applicable.

**`JobFormWizard.tsx` (EXTENDED)**
- Add new tab; mount `<TransparencyTab/>`.

### i18n

**`transparency.json`** — new namespace in `src/frontend/src/i18n/locales/{en,pt-BR}/transparency.json`. Keys (non-exhaustive):
- `panel.title`, `panel.tooltip`, `panel.transparentBadge`, `panel.notDisclosed`, `panel.hiddenByEmployer`
- `categories.compensation`, `categories.regime`, `categories.culture`, `categories.stack`, `categories.process`
- `fields.salaryRange`, `fields.equity`, `fields.signingBonus`, `fields.workRegime`, `fields.timezoneOverlap`, `fields.travel`, `fields.teamSize`, `fields.asyncSync`, `fields.oncall`, `fields.engPmRatio`, `fields.engProductRatio`, `fields.primaryStack`, `fields.interviewStages`, `fields.interviewHours`, `fields.takehome`, `fields.takehomeHours`
- `enums.workRegime.{REMOTE,HYBRID,ONSITE}`, `enums.asyncSync.*`, `enums.oncall.*`
- `filter.label`, `filter.any`, `filter.gte50`, `filter.gte75`, `filter.gte80`, `filter.emptyState`
- `wizard.tabLabel`, `wizard.liveMeter`, `wizard.reachThreshold`

---

## Implementation Phases

### Phase 1: Backend foundation (~6h)

**Tasks:**
1. Liquibase migration — add 18 nullable columns + indexes.
2. Extend `JobPosting` entity with the new fields.
3. Create `TransparencyWeights` constants class.
4. Create `JobTransparencyService` (pure function + 30 unit tests).
5. Create `JobTransparencyBadge` record DTO.

**Deliverables:**
- Migration applied on DEV.
- `JobTransparencyServiceTest` green.

**Validation:**
- [ ] `./gradlew :backend:test --tests JobTransparencyServiceTest` passes.
- [ ] Liquibase migration runs on a fresh DB; rollback works.

---

### Phase 2: Backend write & read paths (~5h)

**Tasks:**
1. Extend `JobPostingRequestDto` and `JobPostingMapper`.
2. Extend `JobPostingService.save/update`.
3. Extend `JobPostingPublicDto` to include `transparencyBadge`.
4. Wire `JobTransparencyService.compute` into the response mappers (single-job + list).
5. Create `JobPostingTransparencyCriteria` Specification.
6. Add `minTransparency` query param to `PublicJobController.list`.
7. Integration tests: save+read, multi-tenant, `minTransparency` filter SQL correctness.

**Deliverables:**
- `JobPostingServiceIntegrationTest` extended; new `PublicJobTransparencyFilterIT` added.

**Validation:**
- [ ] `GET /api/public/v1/jobs/{slug}` returns the badge.
- [ ] `GET /api/public/v1/jobs?minTransparency=75` correctly filters.
- [ ] Cross-tenant write returns 403.

---

### Phase 3: Frontend — public surface (~5h)

**Tasks:**
1. Create `TransparencyPanel.tsx` + `TransparencyBadgeChip.tsx`.
2. Mount on `PublicJobPage.tsx`.
3. Add score badge + filter chip group to `JobsListPage.tsx`.
4. Thread `minTransparency` URL query param.
5. i18n en + pt-BR (`transparency.json`).

**Deliverables:**
- Public job page shows the panel and (when ≥80%) the hero chip.
- Job list page filters work and update URL.

**Validation:**
- [ ] Manual test on DEV against Sigma seed + a backfilled high-transparency job.
- [ ] Subpath check: no broken links, base URL respected.

---

### Phase 4: Frontend — admin wizard (~4h)

**Tasks:**
1. Create `useTransparencyScore.ts` (mirror of backend weights).
2. Create `TransparencyTab.tsx`.
3. Mount in `JobFormWizard.tsx`.
4. Live meter wired via `react-hook-form` `watch`.
5. Field-level validation (equity min ≤ max, etc.).
6. i18n `wizard.*` keys.

**Deliverables:**
- HR can fill the new tab; live meter updates as they type; saves persist.

**Validation:**
- [ ] Live meter and backend computation agree (within 1pp tolerance for floating boundary cases) on save+reload.

---

### Phase 5: E2E + version bump + deploy (~4h)

**Tasks:**
1. `e2e/tests/reverse-fit-score.spec.ts` — happy path covering Scenarios 1+2+3.
2. Bump version: `gradle.properties` `appVersion` MINOR (e.g., `1.41.0` → `1.42.0`), and `frontend/package.json` matching.
3. `cd src && bash buildImage.sh`.
4. `cd src/others/docker && docker compose up -d` (DEV).
5. Run E2E against DEV.
6. Commit + push. Ask user permission for PROD.

**Deliverables:**
- Green E2E on DEV.
- Deployable artifact.

**Validation:**
- [ ] `TEST_ENV=dev npx playwright test reverse-fit-score.spec.ts` passes.

---

## Data Model Implementation

### Database Schema Migration

`sboot/src/main/resources/db/changelog/{TIMESTAMP}-job-posting-transparency-fields.xml`:

Adds nullable columns to `job_posting`:
- Compensation: `equity_pct_min DECIMAL(5,2)`, `equity_pct_max DECIMAL(5,2)`, `signing_bonus_disclosed BOOLEAN`, `signing_bonus_amount INTEGER`.
- Regime: `work_regime VARCHAR(16)`, `timezone_overlap_hours SMALLINT`, `travel_percent SMALLINT`.
- Culture: `team_size INTEGER`, `async_sync VARCHAR(16)`, `oncall_expectation VARCHAR(20)`, `eng_pm_ratio VARCHAR(10)`, `eng_product_ratio VARCHAR(10)`.
- Stack: `primary_stack JSONB`, `secondary_stack JSONB`.
- Process: `interview_stages_count SMALLINT`, `interview_total_hours_estimate DECIMAL(4,1)`, `takehome BOOLEAN`, `takehome_hours SMALLINT`.

Plus a partial index to support the list filter:
```
CREATE INDEX idx_job_posting_status_active ON job_posting (status) WHERE deleted_at IS NULL;
```
(Already exists from Wave 23 — verify; add only if missing.)

Each `<addColumn>` paired with a `<rollback><dropColumn/></rollback>`.

### Java Records

```
// JobTransparencyBadge.java — new record DTO
public record JobTransparencyBadge(
    int score,
    boolean isTransparent,
    CategoryBreakdown categoryBreakdown,
    List<String> hiddenByEmployerCategories
) {
    public record CategoryBreakdown(
        int compensation, int regime, int culture, int stack, int process
    ) {}
}
```

### DTOs

- `JobPostingRequestDto` — extended with all 18 new optional fields, validations: `@Min`, `@Max`, `@Pattern("\\d+:\\d+")` for ratios, `@Size(max=8)` for stack arrays.
- `JobPostingPublicDto` — extended with `transparencyBadge: JobTransparencyBadge`.

---

## API Implementation

### Updated Endpoints

| Method | Path | Change |
|---|---|---|
| GET | `/api/public/v1/jobs` | New optional query param `minTransparency` (int 0–100, default 0). |
| GET | `/api/public/v1/jobs/{slug}` | Response DTO gains `transparencyBadge` field. |
| GET | `/api/v1/jobs/{slug}` | Same as above (authenticated read). |
| PUT | `/api/v1/jobs/{id}` | Request body accepts the 18 new optional fields. |
| POST | `/api/v1/jobs` | Same. |

### New Endpoints

**None.** Avoiding a separate `/transparency` endpoint keeps the public job DTO single-source.

---

## Security Implementation

- Reuses existing `COMPANY_ADMIN` authorization via `@PreAuthorize` annotations on `JobPostingController`.
- Reuses existing tenant-scoped repository and `tenantFilter`.
- New fields are not PII; no logging redaction needed.
- `salary_publish=false` semantics honored end-to-end.

---

## Performance Targets

| Metric | Target | Method |
|---|---|---|
| Public job page DTO read p95 | ≤ 250ms (unchanged from baseline) | Spring Boot Actuator metrics on DEV |
| Public job list filter `minTransparency=75` p95 | ≤ 300ms with 1000 jobs | Integration test with seeded data |
| Live meter recompute | ≤ 5ms | Manual perf check in browser DevTools |

---

## Testing Strategy

### Test Pyramid

```
            E2E (1 test)
           /             \
      Integration (4 tests)
     /                       \
   Unit Tests (30+ scenarios)
```

### Coverage

**Unit (`JobTransparencyServiceTest`):**
- All-null → score 0.
- All-filled → score 100.
- `salary_publish=false` + everything else filled → score 100 (renormalized).
- `takehome=false` → `takehome_hours` auto-credited.
- Boundary 79.5% → 80% (rounds up).
- Each category isolated → correct subscore.
- 25+ permutations covering all weight combinations.

**Integration:**
- `JobPostingServiceIntegrationTest` — save+read roundtrip with new fields.
- `PublicJobTransparencyFilterIT` — `minTransparency=75` returns correct subset.
- `JobPostingTenantIsolationIT` — cross-tenant write returns 403 (existing test extended).
- `JobTransparencyCriteriaSqlIT` — verifies `JobPostingTransparencyCriteria` produces SQL matching the Java function on 10 hand-crafted rows.

**E2E (`e2e/tests/reverse-fit-score.spec.ts`):**
- Login → fill 80%+ → save → logout → public page shows badge → list filter ≥75 → finds it → filter ≥80 → still finds → filter Any → still finds.

**Target Coverage:** ≥85% on new backend code; 100% on `JobTransparencyService` (pure function).

---

## Deployment Strategy

### DEV

```bash
cd src
# bump versions
# (edit gradle.properties + frontend/package.json)
bash buildImage.sh
cd others/docker
docker compose up -d
# verify migration applied
docker logs interviewme-app-dev | grep -i 'job-posting-transparency'
```

### PROD

```bash
cd src && docker compose up -d  # only after explicit user approval
```

### Environment Variables

**None added.** Threshold (80) and weights table are compile-time constants.

---

## Risk Assessment

| Risk | Probability | Impact | Mitigation |
|---|---|---|---|
| `JobTransparencyService` and `JobPostingTransparencyCriteria` weights drift | Medium | High (filter ≠ panel score) | Single `TransparencyWeights` constants class shared by both; integration test compares both on 10 rows. |
| Live meter (TS) drifts from backend (Java) | Medium | Low (cosmetic) | Same weights table mirrored as TS constants in `useTransparencyScore.ts`; documented as a known mirror; backend always authoritative on save. |
| Boundary rounding (79.5% → 80%) inconsistent across paths | Low | Medium | `Math.round(half-up)` applied identically in service, criteria, and TS hook. Unit-tested. |
| Liquibase migration adds 18 columns to a hot table | Low | Low | All `addColumn` are non-locking metadata-only ops in PostgreSQL ≥11 (default values absent → no rewrite). Verified on DEV first. |
| Existing wizard form is not extensible enough for new tab | Low | Medium | Inspect `JobFormWizard.tsx` first thing in Phase 4. If structural change needed, escalate; otherwise additive. |

---

## Success Criteria Verification

1. **Happy path E2E green** — `e2e/tests/reverse-fit-score.spec.ts` against DEV.
2. **Backwards compat** — visit `/jobs/sigma/senior-fullstack-typescript-sigma` after deploy; panel renders empty-state, no errors.
3. **Determinism** — `JobTransparencyServiceTest` 30 scenarios green.
4. **Tenant isolation** — `JobPostingTenantIsolationIT` green for the new fields.
5. **i18n parity** — manual switch to pt-BR; every visible string translated.
6. **Performance** — `PublicJobTransparencyFilterIT` p95 ≤ 300ms with 1000 jobs.

---

## Open Questions / Deferred Decisions

**Resolved:**
- [x] Persist score as a column? **No** — compute on read. Lets weights evolve without backfill.
- [x] Separate child table for transparency? **No** — flat columns on `job_posting` are simpler and read-cheap.
- [x] `secondary_stack` scored? **No** — informational only; keeps signal honest.
- [x] Threshold 80%? **Yes** — single global constant, tunable later.
- [x] `signing_bonus_disclosed=false` counts as filled? **Yes** — explicit "no signing bonus" is a disclosure.

**Deferred:**
- [ ] AI-suggested transparency completion → future spec.
- [ ] Per-tenant configurable threshold → future spec if needed.
- [ ] Aggregate company-level transparency on `/companies/:slug` → possible Wave 30.5.
- [ ] Verification / certification of disclosed values → far future.

---

## References

- [Feature Specification](./spec.md)
- [Tasks Breakdown](./tasks.md)
- [Project Constitution](../../.specify/memory/constitution.md)
- [Project Overview](../../.specify/memory/project-overview.md)
- [Strategy: Positioning ICP Narrative](file:///home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/strategy/2026-05-06-positioning-icp-narrative.md) §4.1, §4.4 #8
- Wave 23 (Job wizard), Wave 30.3 (BrandedThemeProvider), Wave 31 (structured salary), Wave 6 (JobFitChatWidget)

---

## Sign-Off

**Planning Complete:** Yes
**Constitution Validated:** All applicable principles satisfied.
**Ready for Implementation:** Yes

**Recommended Next Command:** `/speckit.tasks` (or proceed directly with `tasks.md` already drafted).

---

**Plan Version:** 1.0.0
**Last Updated:** 2026-05-06
**Estimated Implementation Time:** ~24 hours / 3 days
