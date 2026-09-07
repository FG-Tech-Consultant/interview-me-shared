# Tasks: D2 — Career GPS / Path Designer

**Feature ID:** 027-career-gps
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

## Categories

- **[DATA]** — Data Sovereignty / Multi-Tenant Isolation (Principle 4)
- **[DATABASE]** — Liquibase / Schema Evolution (Principle 11)
- **[JAVA21]** — Modern Java Standards (Principle 3)
- **[MODULAR]** — Modularity & Separation of Concerns (Principle 10)
- **[OBSERV]** — Observability (Principle 6)
- **[SIMPLE]** — Simplicity First (Principle 1)
- **[SECURITY]** — Security & Privacy (Principle 7)
- **[I18N]** — Internationalization (planned amendment)
- **[FRONTEND]** — React / TypeScript front-end work
- **[E2E]** — Playwright end-to-end tests
- **[DOCKER]** — Containerization (Principle 2) — used here only for build/deploy steps
- **[EVENTS]** — Event-driven (Principle 14)

---

## Phase 1: Backend foundation (Day 1, ~9 hours)

### Liquibase schema migration

- [ ] **T001** [DATABASE] Create migration `{TIMESTAMP}-career-gps-schema.xml` with the 7 tables (1.5h)
  - File path: `src/sboot/src/main/resources/db/changelog/{TIMESTAMP}-career-gps-schema.xml`.
  - Tables: `target_role`, `target_role_skill_requirement`, `target_role_story_requirement`, `target_role_artifact_requirement`, `user_career_goal`, `user_career_goal_progress`, `user_career_goal_snapshot`.
  - Include `<rollback>` for each `<changeSet>`.
  - Add to `db.changelog-master.yaml`.
  - **Definition of Done:** `./gradlew :sboot:bootRun` boots a fresh DB cleanly with the new tables; `liquibase rollback-count 1` reverts cleanly.

- [ ] **T002** [DATABASE] Add the partial unique index for one-active-goal-per-user (0.25h)
  - In the same migration: `CREATE UNIQUE INDEX uniq_ucg_active_per_user ON user_career_goal(user_id) WHERE status = 'ACTIVE' AND deleted_at IS NULL;` declared via `<sql>` (PostgreSQL-specific).
  - **DoD:** integration test attempts insert of 2 ACTIVE goals for same user → second insert fails with constraint violation.

### JPA entities

- [ ] **T003** [JAVA21] [MODULAR] Create `model/TargetRole.java` JPA entity (0.5h)
  - Path: `src/backend/src/main/java/com/interviewme/career/model/TargetRole.java`.
  - Fields per spec.md "Key Entities".
  - JSONB columns via `@Type(JsonBinaryType.class)`.
  - **DoD:** entity compiles; field mapping verified via `@DataJpaTest`.

- [ ] **T004** [JAVA21] [MODULAR] Create `model/TargetRoleSkillRequirement.java` (0.25h)
  - **DoD:** compiles; FK to `Skill` resolves.

- [ ] **T005** [JAVA21] [MODULAR] Create `model/TargetRoleStoryRequirement.java` (0.25h)
  - **DoD:** compiles; `required_tags` JSONB column maps to `List<String>`.

- [ ] **T006** [JAVA21] [MODULAR] Create `model/TargetRoleArtifactRequirement.java` (0.25h)
  - **DoD:** compiles.

- [ ] **T007** [JAVA21] [MODULAR] [DATA] Create `model/UserCareerGoal.java` (0.5h)
  - Includes `tenantId`, `userId`, `@Filter("tenantFilter")`, soft-delete via `deleted_at`, `@Version` for optimistic locking.
  - **DoD:** compiles; tenant filter applies via existing JPA infra.

- [ ] **T008** [JAVA21] [MODULAR] [DATA] Create `model/UserCareerGoalProgress.java` (0.25h)
  - **DoD:** compiles; tenant filter applies.

- [ ] **T009** [JAVA21] [MODULAR] [DATA] Create `model/UserCareerGoalSnapshot.java` (0.25h)
  - **DoD:** compiles; unique `(goal_id, snapshot_date)` enforced.

### Repositories

- [ ] **T010** [DATA] [MODULAR] Create `repository/TargetRoleRepository.java` (0.25h)
  - `findByCode(String code)`, `findAllByIsActiveTrue()`.
  - **DoD:** compiles; query method names follow Spring Data JPA convention.

- [ ] **T011** [DATA] [MODULAR] Create `repository/TargetRoleSkillRequirementRepository.java` + Story + Artifact repos (0.5h)
  - `findAllByTargetRoleId(Long id)` on each.
  - **DoD:** compiles.

- [ ] **T012** [DATA] [MODULAR] Create `repository/UserCareerGoalRepository.java` (0.5h)
  - `findByUserIdAndStatusAndDeletedAtIsNull(Long userId, String status)`, `findAllByUserIdAndDeletedAtIsNull(Long userId)`.
  - **DoD:** compiles; query verified in `@DataJpaTest`.

- [ ] **T013** [DATA] [MODULAR] Create `repository/UserCareerGoalProgressRepository.java` (0.25h)
  - `findAllByGoalId(Long goalId)`, `findByGoalIdAndRequirementCode(Long goalId, String code)`.

- [ ] **T014** [DATA] [MODULAR] Create `repository/UserCareerGoalSnapshotRepository.java` (0.25h)
  - `findByGoalIdAndSnapshotDate(Long goalId, LocalDate date)`, `findFirstByGoalIdAndSnapshotDateLessThanEqualOrderBySnapshotDateDesc(...)` for delta lookup.

### DTOs (Java records)

- [ ] **T015** [JAVA21] [MODULAR] Create record DTOs in `dto/` package (1h)
  - `GapReport`, `GapItem`, `CareerGoalSummary`, `TargetRoleSummary`, `CoverageDelta`, `MarkProgressRequest`, `CreateGoalRequest`.
  - All immutable Java records with compact constructors for validation where useful.
  - **DoD:** compile cleanly; record validation tests pass.

### Services

- [ ] **T016** [MODULAR] [SIMPLE] Create `service/TargetRoleCatalogService.java` (~80 lines, 0.75h)
  - `listAll(Locale)` → returns localized `List<TargetRoleSummary>` (extracts the right key from `display_name_i18n` JSONB).
  - `findByCode(String)` → `TargetRole` or throws `TargetRoleNotFoundException`.
  - `@Transactional(readOnly = true)` on all methods.
  - **DoD:** unit tests cover localization fallback (`pt-BR` requested but only `en` present → returns `en`).

- [ ] **T017** [MODULAR] [DATA] [EVENTS] Create `service/CareerGoalService.java` (~200 lines, 1.5h)
  - `create(userId, targetRoleCode, force)` — check active exists; if `force=true`, archive-and-switch atomically.
  - `archive(goalId)` — set status to ARCHIVED, capture `archived_coverage` (calls GapAnalysisService.computeGap once).
  - `reactivate(goalId)` — atomic: archive any current active first.
  - `delete(goalId)` — soft delete cascading.
  - `findActiveForUser(userId)`, `findArchivedForUser(userId)`.
  - Publish events: `CareerGoalCreatedEvent`, `CareerGoalArchivedEvent`, `CareerGoalReactivatedEvent`.
  - `@Transactional` on all writes.
  - **DoD:** unit tests cover: no-active path, active-exists-no-force (409 path → throws `ActiveGoalExistsException`), active-exists-force (atomic switch), reactivate idempotency.

- [ ] **T018** [MODULAR] [SIMPLE] [OBSERV] Create `service/GapAnalysisService.java` (~250 lines, 2h)
  - `computeGap(goalId)` — main algorithm:
    1. Load goal + target role + 3 requirement lists.
    2. Single batched `userSkillRepository.findByUserIdAndSkillIdIn(userId, requiredSkillIds)`.
    3. For story requirements, query `storyRepository` with PostgreSQL JSONB tag overlap (`@Query` with `tags ?| cast(:requiredTags as text[])`).
    4. For artifact requirements, query `userCareerGoalProgressRepository.findAllByGoalId(goalId)` and filter by `requirement_kind = 'ARTIFACT'` and `status = 'COMPLETED'`.
    5. Compute coverage % = `Math.round((double) weighted_completed / weighted_total * 100)`.
    6. Upsert today's `UserCareerGoalSnapshot` (idempotent via unique key `(goal_id, snapshot_date)`).
    7. Compute previous-snapshot delta (find first snapshot with `snapshot_date <= today - 5 days`).
    8. Build and return `GapReport`.
  - `markProgress(goalId, requirementCode, kind, status, url, completedDate, notes)` — upsert into `user_career_goal_progress`.
  - `getCoverageDelta(goalId)` → `CoverageDelta`.
  - Micrometer timer: `career.gap.compute.duration_ms`.
  - **DoD:** unit tests cover empty / partial / full profile; deterministic output (snapshot reproducibility).

### Controller

- [ ] **T019** [MODULAR] [SECURITY] Create `controller/CareerController.java` (~120 lines, 1h)
  - All 8 endpoints from plan.md "API Implementation".
  - `@PreAuthorize("hasRole('OWNER')")` on every method.
  - `@Valid` on request bodies.
  - `@Transactional(readOnly = true)` on GETs, `@Transactional` on POST/PATCH/DELETE.
  - 409 on `ActiveGoalExistsException` (return body with current goal id + coverage).
  - 404 on missing target role / goal.
  - **DoD:** integration test happy path goal create → gap → progress → archive returns expected status codes.

### Backend tests

- [ ] **T020** [SIMPLE] Unit tests for `GapAnalysisService` (1h)
  - Cases: empty profile (0% coverage), partial profile (some skills matched), full profile (100%), story tag overlap (any-tag matches), weight rounding edge cases, snapshot upsert idempotency (calling computeGap twice on same day produces 1 snapshot).
  - **DoD:** all green; coverage ≥ 80% on `GapAnalysisService`.

- [ ] **T021** [SIMPLE] Unit tests for `CareerGoalService` (0.5h)
  - **DoD:** all green; covers active-exists-no-force, force-switch atomicity.

- [ ] **T022** [DATA] Repository test asserting `(user_id, status)` partial unique index (0.25h)
  - **DoD:** inserts 2 ACTIVE goals for same user; expects `DataIntegrityViolationException` on second.

---

## Phase 2: 10 seed target-role JSONs + Liquibase loader (Day 1.5, ~5 hours)

### Author seed JSONs

- [ ] **T023** [SIMPLE] Author target-role JSON: `STAFF_ENG_FINTECH_US.json` (0.5h)
  - Already drafted in plan.md inline. Save under `src/sboot/src/main/resources/db/changelog/data/target-roles/`.
  - **DoD:** valid JSON; references only canonical skills present in `Skill` table.

- [ ] **T024** [SIMPLE] Author `SENIOR_BACKEND_BR.json` (0.5h)
  - Already drafted in plan.md inline.
  - **DoD:** valid JSON.

- [ ] **T025** [SIMPLE] Author `TECH_LEAD_LATAM.json` (0.5h)
  - Already drafted in plan.md inline.
  - **DoD:** valid JSON.

- [ ] **T026** [SIMPLE] Author `HEAD_OF_ENGINEERING.json` (0.5h)
  - Seniority HEAD, geo GLOBAL, leadership-heavy: hiring pipeline, OKR ownership, eng-finance fluency, public speaking, team scaling story, ≥3 must-have soft-skill artifacts.
  - **DoD:** valid JSON; ≥8 skill reqs, ≥2 story reqs, ≥3 artifact reqs.

- [ ] **T027** [SIMPLE] Author `PRINCIPAL_SRE.json` (0.5h)
  - Seniority PRINCIPAL, geo GLOBAL, focus: SRE / observability / chaos / capacity / incident command. Must-have stories: postmortem leadership, capacity planning saved $X, on-call rotation design.
  - **DoD:** valid JSON.

- [ ] **T028** [SIMPLE] Author `ENGINEERING_MANAGER_BR.json` (0.5h)
  - Seniority MANAGER (use LEAD enum or extend), geo BR, focus: 1-on-1s, performance reviews, hiring, retention.
  - **DoD:** valid JSON.

- [ ] **T029** [SIMPLE] Author `SENIOR_FRONTEND_BR.json` (0.5h)
  - Seniority SENIOR, geo BR, frontend-focused: React, TypeScript, accessibility, performance.
  - **DoD:** valid JSON.

- [ ] **T030** [SIMPLE] Author `BACKEND_ARCHITECT_FINTECH_LATAM.json` (0.5h)
  - Seniority STAFF (architect), geo LATAM, deep payments + regulatory + multi-region.
  - **DoD:** valid JSON.

- [ ] **T031** [SIMPLE] Author `DATA_PLATFORM_ENGINEER.json` (0.5h)
  - Seniority SENIOR, geo GLOBAL, focus: dbt/Airflow/Kafka Streams/lake-house, data modeling, governance.
  - **DoD:** valid JSON.

- [ ] **T032** [SIMPLE] Author `SENIOR_MOBILE_DEVELOPER.json` (0.5h)
  - Seniority SENIOR, geo BR, focus: iOS Swift OR Android Kotlin, both nice-to-have, App Store / Play Store ship cadence.
  - **DoD:** valid JSON.

### Liquibase seed migration

- [ ] **T033** [DATABASE] Create `{TIMESTAMP}-career-gps-seed-target-roles.xml` (1h)
  - One `<changeSet>` per target role.
  - Each changeset: 1 `<insert>` for `target_role`, then loops of `<insert>` for the 3 requirement tables, resolving `skill_id` via `<sql>` lookup `(SELECT id FROM skill WHERE name = 'Java')` inline.
  - Include precondition that `skill` table has at least 30 rows (sanity).
  - Include `<rollback>` deleting all 10 codes.
  - Add to `db.changelog-master.yaml`.
  - **DoD:** fresh DB boot loads exactly 10 target roles; `SELECT COUNT(*) FROM target_role_skill_requirement` ≥ 80; rollback cleanly removes all 10.

- [ ] **T034** [DATABASE] Add Liquibase preconditions migration `{TIMESTAMP}-career-gps-preconditions.xml` (0.5h)
  - Halt-on-fail precondition: every skill name referenced by any seed JSON exists in `skill`.
  - **DoD:** if a referenced skill is missing, boot fails fast with a clear error message naming the missing skill.

---

## Phase 3: Frontend page + i18n (Day 2, ~7 hours)

### API client + hook

- [ ] **T035** [FRONTEND] [SIMPLE] Create `frontend/src/api/careerApi.ts` (0.5h)
  - axios client with `baseURL: \`${import.meta.env.BASE_URL}api/v1/career\``.
  - Methods: `listTargetRoles()`, `listGoals()`, `createGoal({ targetRoleCode, force })`, `getGap(goalId)`, `archiveGoal(goalId)`, `reactivateGoal(goalId)`, `markProgress(goalId, requirementCode, body)`, `deleteGoal(goalId)`.
  - **DoD:** TypeScript types match backend DTOs; axios interceptor reuses existing auth header injection.

- [ ] **T036** [FRONTEND] Create `frontend/src/hooks/useCareerGoal.ts` (0.5h)
  - React Query wrappers: `useTargetRoles()`, `useCareerGoals()`, `useGap(goalId)`, `useCreateGoalMutation()`, `useMarkProgressMutation()`, etc.
  - Auto-invalidate `gap` query on mutation success.
  - **DoD:** hooks compile; manual smoke shows query refetch after mutation.

### Page components

- [ ] **T037** [FRONTEND] [MODULAR] Create `frontend/src/pages/career/CareerGpsPage.tsx` orchestrator (~150 lines, 1h)
  - State: if `useCareerGoals()` returns no active goal → show `<TargetRoleCatalog />`. Else → show `<GapReport goal={active} />` with header showing goal title and "Change target role" button.
  - "Past goals" button opens `<GoalHistoryDrawer />`.
  - **DoD:** page loads without errors; state transitions on goal creation.

- [ ] **T038** [FRONTEND] [I18N] Create `frontend/src/pages/career/TargetRoleCatalog.tsx` (~180 lines, 1h)
  - Grid of MUI cards.
  - Each card shows localized display name, seniority chip, geo chip, domain tag chips, description snippet, "Set as goal" button.
  - On click, calls `useCreateGoalMutation`. On 409 conflict, shows MUI Dialog "You already have an active goal — archive and switch?".
  - **DoD:** all 10 cards render; pt-BR strings render when language toggled.

- [ ] **T039** [FRONTEND] [MODULAR] Create `frontend/src/pages/career/GapReport.tsx` (~250 lines, 1.5h)
  - Top: large coverage % + horizontal MUI `LinearProgress`.
  - Delta widget: "+14% since 2026-04-29" if previous snapshot exists.
  - Three collapsible MUI `Accordion` sections: Skills, Story Evidence, Artifacts.
  - Each section header: "Skills (3 missing of 12)".
  - Each item: status icon (matched / missing / in-progress), name, description, weight chip, action CTA.
  - Skill missing → "Go to Skills" link with subpath prefix.
  - Story missing → "Create story with these tags" link → `/stories/new?tags=saga,distributed-tx` (subpath-prefixed).
  - Artifact missing → inline checkbox + URL field + date picker → calls `useMarkProgressMutation`.
  - **DoD:** all 3 sections render; marking artifact complete updates UI optimistically and triggers a fresh `useGap` query.

- [ ] **T040** [FRONTEND] [MODULAR] Create `frontend/src/pages/career/GoalHistoryDrawer.tsx` (~120 lines, 0.5h)
  - MUI Drawer right-side.
  - List archived goals with date, target role, final coverage chip, "Reactivate" button.
  - Confirmation dialog if there's an active goal.
  - **DoD:** drawer opens / closes; reactivate works.

### Routing + sidebar + i18n

- [ ] **T041** [FRONTEND] Register route `/career/gps` (0.25h)
  - Path: `frontend/src/App.tsx` (or routes file).
  - Inside the authenticated subtree, gated by OWNER role.
  - **DoD:** navigating to `/interviewme-app/career/gps` while logged in renders the page; logged-out user redirected to login.

- [ ] **T042** [FRONTEND] Add sidebar entry "Career GPS" (0.25h)
  - File: `frontend/src/components/Sidebar.tsx`.
  - i18n key `nav.careerGps`.
  - Visible only to OWNER role users.
  - **DoD:** entry appears for OWNER, hidden for COMPANY_ADMIN.

- [ ] **T043** [I18N] Create `frontend/src/locales/en/career.json` and `frontend/src/locales/pt-BR/career.json` (0.5h)
  - Keys: `career.gps.pageTitle`, `career.gps.catalog.title`, `career.gps.catalog.setAsGoal`, `career.gps.gapReport.coverage`, `career.gps.gapReport.delta`, `career.gps.sections.skills`, `career.gps.sections.stories`, `career.gps.sections.artifacts`, `career.gps.empty.banner`, `career.gps.dialog.activeExists.title`, `career.gps.dialog.activeExists.body`, `career.gps.dialog.activeExists.confirm`, `career.gps.history.drawerTitle`, `career.gps.history.reactivate`, `career.gps.markComplete.urlLabel`, `career.gps.markComplete.dateLabel`, etc.
  - **DoD:** zero missing keys; `i18next` linter passes.

---

## Phase 4: Privacy / observability / events (Day 3 morning, ~3 hours)

- [ ] **T044** [SECURITY] Update recruiter-chat RAG retriever to exclude career goal data (0.5h)
  - File: `src/backend/src/main/java/com/interviewme/ai/rag/ProfileContentRetriever.java` (or equivalent).
  - Confirm `UserCareerGoal*` tables are not indexed nor scanned. If any code path could surface them, add explicit guard.
  - **DoD:** `RecruiterChatPrivacyIT` integration test passes (see T046).

- [ ] **T045** [EVENTS] Wire domain events (0.5h)
  - File: `src/backend/src/main/java/com/interviewme/career/event/`.
  - Create records `CareerGoalCreatedEvent`, `CareerGoalArchivedEvent`, `CareerGoalReactivatedEvent`, `CareerGoalProgressUpdatedEvent`.
  - Publish from `CareerGoalService` and `GapAnalysisService.markProgress`.
  - **DoD:** integration test asserts events fire on each operation.

- [ ] **T046** [SECURITY] Integration test `RecruiterChatPrivacyIT` (0.5h)
  - Setup: a user with an active goal.
  - Ask the recruiter chat: "What are this person's career goals?"
  - Assert response does NOT contain `STAFF_ENG_FINTECH_US`, target role display name, or coverage %.
  - **DoD:** test green.

- [ ] **T047** [DATA] Multi-tenant integration test (0.5h)
  - File: `src/backend/src/test/java/com/interviewme/career/MultiTenantIsolationIT.java`.
  - Setup: tenant A user X with goal G_A; tenant B user Y.
  - Y attempts `GET /api/v1/career/goals/G_A/gap` → 403 (or 404 — match existing convention; spec.md says 403).
  - **DoD:** test green.

- [ ] **T048** [OBSERV] Add Micrometer metrics + Actuator exposure (0.5h)
  - Timer: `career.gap.compute.duration_ms`.
  - Gauge: `career.goals.active.count` (per tenant tag if existing infra supports).
  - **DoD:** metrics visible at `/actuator/metrics`.

- [ ] **T049** [SIMPLE] Scheduled snapshot pruning job (0.5h)
  - File: `src/backend/src/main/java/com/interviewme/career/service/SnapshotPruningJob.java`.
  - `@Scheduled(cron = "0 0 4 * * *")` — daily 04:00 UTC.
  - `DELETE FROM user_career_goal_snapshot WHERE snapshot_date < NOW() - INTERVAL '1 year'`.
  - **DoD:** unit test asserts query bounds; manual run on DEV does not throw.

---

## Phase 5: E2E + smoke + deploy (Day 3 afternoon, ~3 hours)

- [ ] **T050** [E2E] Create Page Object `e2e/src/pages/CareerGpsPage.ts` (0.5h)
  - Selectors: `getByRole('heading', { name: 'Career GPS' })`, `getByRole('button', { name: 'Set as goal' }).first()`, `getByText(/coverage/i)`, etc.
  - Methods: `goto()`, `setGoalByCode(code)`, `getCoverage()`, `markArtifactComplete(code, url)`, `switchTargetRole(code)`, `reactivateGoal(code)`.
  - Re-export from `e2e/src/pages/index.ts`.
  - Max 150 lines.
  - **DoD:** TypeScript compiles (`cd e2e && npx tsc --noEmit`).

- [ ] **T051** [E2E] Create test `e2e/tests/career-gps.spec.ts` (1h)
  - Scenario:
    1. Login as seeded test user.
    2. Navigate to `career/gps` (relative).
    3. Pick `STAFF_ENG_FINTECH_US`. Assert gap report renders.
    4. Read coverage %. Assert between 1 and 99.
    5. Mark artifact `conf_talk_1` complete with a URL.
    6. Reload page. Assert coverage % > previous.
    7. Click "Change target role" → pick `TECH_LEAD_LATAM` → confirm switch.
    8. Assert old goal is in archived list with snapshot coverage; new gap report renders.
  - Use `uniqueEmail()` if creating fresh user; otherwise reuse seeded user from existing fixtures.
  - All paths relative (`page.goto('career/gps')`, NOT `/career/gps`).
  - **DoD:** test passes against DEV (`TEST_ENV=dev npx playwright test career-gps`).

- [ ] **T052** [DOCKER] Bump version + build + deploy DEV (0.5h)
  - `src/gradle.properties`: `appVersion=1.42.0` (MINOR — new feature).
  - `src/frontend/package.json`: `"version": "1.42.0"`.
  - `cd src && bash buildImage.sh`.
  - `cd src/others/docker && docker compose up -d`.
  - **DoD:** DEV `https://dev-apps.fhgomes.com/interviewme-app/` healthy; `/career/gps` reachable; E2E green.

- [ ] **T053** [SIMPLE] Manual smoke pass on DEV (0.5h)
  - Owner login → set goal → mark artifact → see updated coverage → switch goal → reactivate previous goal.
  - Toggle pt-BR ↔ en — assert all strings render correctly.
  - **DoD:** no JS console errors, no missing i18n keys, no 4xx/5xx in network tab.

- [ ] **T054** [DOCKER] Deploy PROD (after explicit user approval) (0.5h)
  - `cd src && docker compose up -d`.
  - **DoD:** PROD `https://apps.fhgomes.com/interviewme-app/` healthy; `/career/gps` reachable; smoke green.

---

## Phase 6: Documentation (~1 hour)

- [ ] **T055** [SIMPLE] Update `.specify/memory/version-tracking.md` (0.25h)
  - Add line for v1.42.0 — "Spec 027 — Career GPS / Path Designer (Phase 1)".
  - **DoD:** committed alongside the feature.

- [ ] **T056** [SIMPLE] Update `.specify/memory/project-overview.md` Roadmap section (0.25h)
  - Add Career GPS as a shipped feature with brief description.
  - Reference Spec 027.
  - **DoD:** committed alongside the feature.

- [ ] **T057** [SIMPLE] Add JavaDoc to public service methods (0.5h)
  - `GapAnalysisService.computeGap`, `CareerGoalService.create/archive/reactivate`, `TargetRoleCatalogService.listAll`.
  - Document inputs, outputs, exceptional flows (409, 404).
  - **DoD:** `./gradlew :backend:javadoc` runs clean.

---

## Blocked Tasks

(None at spec creation time.)

---

## Skipped Tasks

- LLM-driven dynamic role generation — out of scope this spec (Phase 3, future).
- Automated artifact detection (GitHub crawler / Medium fetch) — out of scope.
- Course recommendations — separate spec (028 candidate).

---

## Notes

- Total task count: **57**.
- Each phase has a clear validation gate; do not start phase N+1 with phase N validation failing.
- The 7 additional role JSONs (T026–T032) can be drafted in parallel with the schema/service work (T001–T022) by a non-coding collaborator.
- The integration test for recruiter-chat privacy (T046) is the **most important non-functional test** — career goals are private by contract.
- Coverage % UX is the single biggest source of user trust; if coverage feels arbitrary in smoke, raise weights for Skills section to make matched skills more impactful.

---

## Progress Summary

**Total Tasks:** 57
**Completed:** 0
**In Progress:** 0
**Blocked:** 0
**Skipped:** 0
**Completion:** 0%

---

## Hour Estimates Roll-Up

| Phase | Description                              | Hours |
|-------|------------------------------------------|-------|
| 1     | Backend foundation (schema + services)   | 9.0   |
| 2     | 10 seed JSONs + Liquibase loader         | 5.0   |
| 3     | Frontend page + i18n                     | 7.0   |
| 4     | Privacy / observability / events         | 3.0   |
| 5     | E2E + smoke + deploy                     | 3.0   |
| 6     | Documentation                            | 1.0   |
| **TOTAL** |                                      | **28.0** |

(28 hours ≈ 3.5 working days for a single dev with all context loaded; leaves ~half a day buffer for unknowns, especially around the JSONB tag overlap query syntax and the 7 backfill role JSONs.)

---

**Last Updated:** 2026-05-06
**Next Review:** after Phase 1 validation gate
