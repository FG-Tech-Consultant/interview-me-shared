# Implementation Plan: D2 — Career GPS / Path Designer

**Feature ID:** 027-career-gps
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Executive Summary

The Career GPS lets a user pick a target role from a curated catalog of 10 hand-authored `TargetRole` templates and receive a deterministic, owner-only gap analysis comparing their profile (skills, stories, artifacts) against the role's requirements. Phase 1 has **no LLM in the loop**: gap computation is plain SQL joins + Java logic. Phase 2 wires the React page `/career/gps`. Phase 3 (out of scope this spec) adds LLM-driven dynamic role generation.

Backend lives in a new domain package `com.interviewme.career`. Frontend lives under `frontend/src/pages/career/`. All schema is timestamp-named Liquibase migrations with rollback. Ten target-role JSONs ship as seed data via Liquibase `loadData`. Multi-tenant isolation via the existing JPA tenant filter; goals are also user-owner-private (in addition to tenant-private). Subpath-aware: every internal URL prefixed with `import.meta.env.BASE_URL`.

**Key Deliverables:**
- 4 new catalog tables + 3 user state tables (Liquibase, timestamp-named).
- 10 seed `TargetRole` records with full requirement coverage (≥8 skills, ≥2 stories, ≥3 artifacts each).
- `GapAnalysisService` (deterministic, no LLM).
- REST endpoints under `/api/v1/career/**`.
- React page `/career/gps` with catalog, gap report, history drawer.
- E2E test asserting set-goal → see-gaps → mark-progress → see-updated-gap%.
- i18n parity en + pt-BR.

**Timeline:** ~3 working days (single dev), broken into 3 phases.
**Complexity:** Medium.

---

## Constitution Check

### Applicable Principles Validation

**Principle 1: Simplicity First** — PASSED.
- No LLM, no dynamic generation. JSON-driven seed catalog. Plain SQL gap join.
- React page split into ≤3 subcomponents.

**Principle 2: Containerization** — PASSED.
- No new infra. Liquibase seed runs inside the existing container at startup.

**Principle 3: Modern Java Standards** — PASSED.
- DTOs (`GapReport`, `GapItem`, `CareerGoalSummary`) as Java records.
- Pattern matching on `requirement_kind` enum where helpful.

**Principle 4: Data Sovereignty / Multi-Tenant Isolation** — PASSED.
- All user tables include `tenant_id` (indexed) and the JPA `@Filter("tenantFilter")`.
- Catalog tables are deliberately tenant-agnostic (shared, like `Skill`).

**Principle 5: AI Integration** — PASSED (deliberately N/A for this spec).
- Phase 1 explicitly opts out of LLM.

**Principle 6: Observability** — PASSED.
- `@Slf4j` on services. Log goal create, archive, gap-compute with goal id + coverage %.
- Spring Actuator metric: `career.gap.compute.duration_ms`, `career.goals.active.count`.

**Principle 7: Security & Privacy** — PASSED.
- All endpoints require `OWNER` role.
- Tenant filter applied; user-owner filter applied additionally.
- Recruiter chat RAG retrievers explicitly skip `UserCareerGoal*`.

**Principle 8: Multi-Tenant Architecture** — PASSED.
- Standard `tenant_id` everywhere on user state.

**Principle 9: Freemium Model** — PASSED.
- No coin debit. Phase 1 is free for all tenants. Documented in spec.md "Out of Scope" #6.

**Principle 10: Modularity** — PASSED.
- New backend package `com.interviewme.career` with `controller/`, `service/`, `repository/`, `model/`, `dto/`.
- `GapAnalysisService` projected at ~250 lines. `CareerGoalService` ~200 lines. Both well under 500.
- React page split: `CareerGpsPage.tsx` (orchestrator, ~150 lines), `TargetRoleCatalog.tsx`, `GapReport.tsx`, `GoalHistoryDrawer.tsx` (each <300 lines).

**Principle 11: Database Schema Evolution** — PASSED.
- Two timestamp-named migrations (one for schema, one for seed data) + one for indexes.
- Each with `<rollback>`.

**Principle 12: Async Job Processing** — N/A.
- Gap computation is sync and cheap.

**Principle 13: LinkedIn Compliance** — N/A.

**Principle 14: Event-Driven Architecture** — PASSED.
- `CareerGoalCreatedEvent`, `CareerGoalArchivedEvent`, `CareerGoalProgressUpdatedEvent` as Java records.
- Published via `ApplicationEventPublisher`. No subscribers in this spec — events are infra for future weekly digest.

**i18n** — PASSED.
- New namespace `career.json` in both locales. Target-role display names/descriptions stored as JSONB with `en` and `pt-BR` keys.

### Overall Constitution Compliance: PASSED.

---

## Technical Architecture

### Component Diagram

```
┌─────────────────────────────────────────────────────────────┐
│                  React SPA (TypeScript)                      │
│  Page: /career/gps                                           │
│  - CareerGpsPage.tsx        (orchestrator)                   │
│  - TargetRoleCatalog.tsx    (10 cards)                       │
│  - GapReport.tsx            (coverage + sections)            │
│  - GoalHistoryDrawer.tsx    (archived goals)                 │
│  - api/careerApi.ts         (axios client, BASE_URL prefix)  │
└───────────────────────┬─────────────────────────────────────┘
                        │ HTTP/REST (/interviewme-app/api/v1/career/**)
┌───────────────────────▼─────────────────────────────────────┐
│              Spring Boot Backend (Java 25)                   │
│  com.interviewme.career                                      │
│  ├── controller/CareerController                             │
│  ├── service/CareerGoalService                               │
│  ├── service/GapAnalysisService                              │
│  ├── service/TargetRoleCatalogService                        │
│  ├── repository/TargetRoleRepository                         │
│  ├── repository/UserCareerGoalRepository                     │
│  ├── repository/UserCareerGoalProgressRepository             │
│  ├── repository/UserCareerGoalSnapshotRepository             │
│  ├── model/TargetRole, *Requirement                          │
│  ├── model/UserCareerGoal, *Progress, *Snapshot              │
│  ├── dto/GapReport, GapItem, CareerGoalSummary (records)     │
│  └── event/CareerGoal*Event (records)                        │
└───────────────────────┬─────────────────────────────────────┘
                        │
┌───────────────────────▼─────────────────────────────────────┐
│        PostgreSQL 18 (existing)                              │
│  - target_role, target_role_skill_requirement,               │
│    target_role_story_requirement,                            │
│    target_role_artifact_requirement                          │
│  - user_career_goal, user_career_goal_progress,              │
│    user_career_goal_snapshot                                 │
│  - JOIN against existing user_skill, story, skill            │
└─────────────────────────────────────────────────────────────┘
```

### Request Flow: "Set goal & see gaps"

```
1. User clicks "Set as goal" on TargetRoleCatalog card
   → POST /api/v1/career/goals { targetRoleCode }
2. CareerController.createGoal:
   - Validate JWT, extract tenantId, userId
   - CareerGoalService.create:
     - Check no ACTIVE goal exists (or 409 with current)
     - Resolve TargetRole by code → 404 if missing
     - Insert UserCareerGoal { status=ACTIVE, target_role_version }
     - Publish CareerGoalCreatedEvent
   - Return { goalId, status, createdAt }
3. UI immediately calls GET /api/v1/career/goals/{id}/gap
4. CareerController.getGap:
   - GapAnalysisService.computeGap(goalId):
     - Load UserCareerGoal → its TargetRole (current version)
     - Load all 3 requirement lists for the role
     - For each SkillReq: SELECT user_skill WHERE user_id=? AND skill_id=?
       (single query: WHERE skill_id IN (...))
     - For each StoryReq: SELECT story WHERE user_id=? AND tags && required_tags::jsonb
       (PostgreSQL JSONB ?| operator)
     - For each ArtifactReq: SELECT user_career_goal_progress
       WHERE goal_id=? AND requirement_code=? AND status='COMPLETED'
     - Compute coverage % = weighted_completed / weighted_total
     - Upsert UserCareerGoalSnapshot for today (idempotent unique key)
     - Build GapReport DTO
   - Return GapReport
5. UI renders coverage bar + 3 collapsible sections
```

---

## Technology Stack

### Core Framework
- Spring Boot 4.x (existing).
- Java 25 (existing).
- Gradle 8.5+ (existing).

### New Dependencies
- **None.** Standard Spring Data JPA + Hibernate is sufficient. PostgreSQL JSONB array overlap (`?|`) accessed via custom Spring Data JPA query.

### Frontend Technologies
- React 18+ + TypeScript (existing).
- MUI (existing).
- React Query (existing).
- `react-i18next` (existing).
- New module: `frontend/src/pages/career/` with the four component files listed above.
- New API client: `frontend/src/api/careerApi.ts`.
- New i18n namespace: `frontend/src/locales/{en,pt-BR}/career.json`.

### External Services/Tools
- None.

---

## Service Decomposition

### Backend Services (Java)

**Business Logic Services:**

- `TargetRoleCatalogService` (~80 lines)
  - `listAll(locale)` → List<TargetRoleSummary>
  - `findByCode(code)` → TargetRole (or throw)
  - Read-only, no side effects, suitable for `@Transactional(readOnly = true)`.

- `CareerGoalService` (~200 lines)
  - `create(userId, targetRoleCode)` → UserCareerGoal (409 if active exists)
  - `archiveAndSwitch(userId, targetRoleCode)` → atomic operation
  - `archive(goalId)` → void (records `archived_coverage` and `archived_at`)
  - `reactivate(goalId)` → atomic (archives currently active goal first)
  - `delete(goalId)` → soft delete cascading to progress rows
  - `findActiveForUser(userId)` → Optional<UserCareerGoal>
  - `findArchivedForUser(userId)` → List<UserCareerGoal>

- `GapAnalysisService` (~250 lines)
  - `computeGap(goalId)` → GapReport
  - `markProgress(goalId, requirementCode, kind, status, url, completedDate)` → void
  - `getCoverageDelta(goalId)` → CoverageDelta { current, sinceDate, delta }
  - Internal helpers: `matchSkills`, `matchStories` (uses JSONB `?|`), `matchArtifacts`.

**REST Controller:**

- `CareerController` (~120 lines)
  - `GET /api/v1/career/target-roles` — catalog list (localized).
  - `GET /api/v1/career/goals` — current user's goals (active + archived).
  - `POST /api/v1/career/goals` — create (with `force=true` query param to archive-and-switch atomically).
  - `GET /api/v1/career/goals/{id}/gap` — full gap report.
  - `POST /api/v1/career/goals/{id}/archive`
  - `POST /api/v1/career/goals/{id}/reactivate`
  - `PATCH /api/v1/career/goals/{id}/progress/{requirementCode}` — body `{ kind, status, externalUrl?, completedDate?, notes? }`.
  - `DELETE /api/v1/career/goals/{id}` — soft delete.

### Frontend Modules (React/TypeScript)

**New Modules:**

- `pages/career/CareerGpsPage.tsx` (~150 lines, orchestrator)
- `pages/career/TargetRoleCatalog.tsx` (~180 lines, 10 cards grid)
- `pages/career/GapReport.tsx` (~250 lines, coverage + 3 sections)
- `pages/career/GoalHistoryDrawer.tsx` (~120 lines)
- `api/careerApi.ts` (~80 lines, axios client)
- `hooks/useCareerGoal.ts` (~60 lines, React Query wrappers)

**Updated Modules:**
- `components/Sidebar.tsx` — add "Career GPS" item (visible to OWNER role).
- `App.tsx` (or routes file) — add `/career/gps` route under authenticated subtree.
- `locales/en/career.json` (new), `locales/pt-BR/career.json` (new).

---

## Implementation Phases

### Phase 1: Backend foundation + 10 seed roles (Day 1)

**Tasks:**
1. Liquibase migration creating the 4 catalog tables + 3 user tables.
2. JPA entities + repositories.
3. 10 `TargetRole` JSON seed files + Liquibase `loadData` for them.
4. `TargetRoleCatalogService` + `CareerGoalService` + `GapAnalysisService`.
5. `CareerController` with all endpoints.
6. Unit tests for `GapAnalysisService` covering empty/partial/full profiles.

**Deliverables:**
- Backend compiles and starts cleanly.
- Fresh DB has 10 target roles with all requirements seeded.
- Unit tests pass.

**Validation:**
- `./gradlew :sboot:bootJar -x test` succeeds.
- `./gradlew :backend:test --tests "*career*"` passes.
- Manual `curl` against `/api/v1/career/target-roles` returns 10.
- Liquibase `<rollback>` verified by running and rolling back on a scratch DB.

---

### Phase 2: Frontend page + i18n + E2E (Day 2)

**Tasks:**
1. `careerApi.ts` + `useCareerGoal.ts` hook.
2. `CareerGpsPage.tsx` orchestrator with state machine: no goal → catalog; active goal → gap report.
3. `TargetRoleCatalog.tsx` with 10 cards.
4. `GapReport.tsx` with coverage bar + 3 collapsible sections + inline artifact toggle.
5. `GoalHistoryDrawer.tsx`.
6. Sidebar entry + route registration.
7. i18n keys in en + pt-BR.
8. E2E test `e2e/tests/career-gps.spec.ts`.

**Deliverables:**
- `/career/gps` works end-to-end on DEV.
- E2E test passes against DEV.

**Validation:**
- Manual smoke pass: set goal → see gaps → mark artifact → see %+.
- Language toggle pt-BR ↔ en renders correctly.
- E2E test green: `cd e2e && npx playwright test career-gps`.

---

### Phase 3: Polish + observability + privacy guards (Day 3)

**Tasks:**
1. Snapshots: implement once-per-day snapshot upsert + delta API.
2. Add metrics: `career.gap.compute.duration_ms`, `career.goals.active.count`.
3. Domain events: publish `CareerGoalCreatedEvent` etc.
4. Integration test: recruiter chat does NOT leak career goal data.
5. Pruning: scheduled job (Spring `@Scheduled`) pruning snapshots > 1 year old. Cron daily 04:00 UTC.
6. Update `.specify/memory/version-tracking.md` and bump version (MINOR — new feature).
7. Build, deploy DEV, smoke, deploy PROD on approval.

**Deliverables:**
- Coverage delta visible in UI.
- Privacy integration test green.
- Version bumped, deployed to DEV.

**Validation:**
- DEV: weekly delta widget shows non-zero after second day.
- Integration test: `RecruiterChatService` test asserts no `UserCareerGoal` content surfaces in prompt.

---

## Data Model Implementation

### Database Schema (Liquibase)

Two migrations:

1. **`{TIMESTAMP}-career-gps-schema.xml`** — tables + indexes.
2. **`{TIMESTAMP}-career-gps-seed-target-roles.xml`** — `loadData` for the 10 roles + their requirement rows.

#### Schema (DDL preview, declarative XML)

```sql
-- target_role (catalog, tenant-agnostic)
CREATE TABLE target_role (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE,
    version INT NOT NULL DEFAULT 1,
    seniority VARCHAR(32) NOT NULL,
    geo VARCHAR(32) NOT NULL,
    domain_tags JSONB NOT NULL DEFAULT '[]',
    display_name_i18n JSONB NOT NULL,
    description_i18n JSONB NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_target_role_active ON target_role(is_active) WHERE is_active = TRUE;

-- target_role_skill_requirement
CREATE TABLE target_role_skill_requirement (
    id BIGSERIAL PRIMARY KEY,
    target_role_id BIGINT NOT NULL REFERENCES target_role(id) ON DELETE CASCADE,
    skill_id BIGINT NOT NULL REFERENCES skill(id),
    min_years INT NOT NULL DEFAULT 0,
    min_depth INT NOT NULL DEFAULT 1,
    weight INT NOT NULL DEFAULT 5,
    requirement_kind VARCHAR(16) NOT NULL DEFAULT 'MUST_HAVE',
    UNIQUE (target_role_id, skill_id)
);

-- target_role_story_requirement
CREATE TABLE target_role_story_requirement (
    id BIGSERIAL PRIMARY KEY,
    target_role_id BIGINT NOT NULL REFERENCES target_role(id) ON DELETE CASCADE,
    code VARCHAR(64) NOT NULL,
    display_name_i18n JSONB NOT NULL,
    description_i18n JSONB NOT NULL,
    required_tags JSONB NOT NULL,
    weight INT NOT NULL DEFAULT 5,
    UNIQUE (target_role_id, code)
);

-- target_role_artifact_requirement
CREATE TABLE target_role_artifact_requirement (
    id BIGSERIAL PRIMARY KEY,
    target_role_id BIGINT NOT NULL REFERENCES target_role(id) ON DELETE CASCADE,
    code VARCHAR(64) NOT NULL,
    kind VARCHAR(32) NOT NULL,
    display_name_i18n JSONB NOT NULL,
    description_i18n JSONB NOT NULL,
    weight INT NOT NULL DEFAULT 5,
    UNIQUE (target_role_id, code)
);

-- user_career_goal
CREATE TABLE user_career_goal (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    target_role_id BIGINT NOT NULL REFERENCES target_role(id),
    target_role_version INT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    archived_coverage INT,
    archived_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at TIMESTAMPTZ
);
CREATE INDEX idx_ucg_tenant ON user_career_goal(tenant_id);
CREATE INDEX idx_ucg_user ON user_career_goal(user_id);
CREATE UNIQUE INDEX uniq_ucg_active_per_user
    ON user_career_goal(user_id) WHERE status = 'ACTIVE' AND deleted_at IS NULL;

-- user_career_goal_progress
CREATE TABLE user_career_goal_progress (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    goal_id BIGINT NOT NULL REFERENCES user_career_goal(id) ON DELETE CASCADE,
    requirement_kind VARCHAR(16) NOT NULL,
    requirement_code VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'NOT_STARTED',
    external_url VARCHAR(2048),
    completed_date DATE,
    notes TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (goal_id, requirement_kind, requirement_code)
);
CREATE INDEX idx_ucgp_tenant ON user_career_goal_progress(tenant_id);

-- user_career_goal_snapshot
CREATE TABLE user_career_goal_snapshot (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    goal_id BIGINT NOT NULL REFERENCES user_career_goal(id) ON DELETE CASCADE,
    snapshot_date DATE NOT NULL,
    coverage_pct INT NOT NULL,
    missing_skills_count INT NOT NULL,
    missing_stories_count INT NOT NULL,
    missing_artifacts_count INT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (goal_id, snapshot_date)
);
CREATE INDEX idx_ucgs_tenant ON user_career_goal_snapshot(tenant_id);
```

(Real migration file uses `<createTable>`, `<addColumn>`, `<addUniqueConstraint>`, `<createIndex>` declarative XML, with full `<rollback>` tags.)

### Liquibase Migrations Listed

1. `{TIMESTAMP1}-career-gps-schema.xml` — creates the 7 tables and indexes.
2. `{TIMESTAMP2}-career-gps-seed-target-roles.xml` — `<loadData>` for `target_role` rows + `<loadData>` for the 3 requirement tables, sourcing from `db/changelog/data/target-roles/*.csv` (denormalized) OR a series of `<insert>` statements per role. Plan: use `<insert>` blocks for clarity, one `<changeSet>` per role.
3. `{TIMESTAMP3}-career-gps-add-required-skill-precondition.xml` — Liquibase `<preConditions>` ensuring all referenced canonical skill names exist in `skill` table; halt boot if not.

Add all three to `sboot/src/main/resources/db/changelog/db.changelog-master.yaml`.

### Java Records (DTOs)

```java
// Sketch only — full implementation lives in tasks.md.
public record GapReport(
    Long goalId,
    String targetRoleCode,
    String targetRoleDisplayName,
    int coveragePct,
    Integer previousCoveragePct,   // null if no snapshot >= 5 days old
    LocalDate previousCoverageDate,
    SkillSection skills,
    StorySection stories,
    ArtifactSection artifacts
) {}

public record GapItem(
    String code,
    String kind,                   // SKILL | STORY | ARTIFACT
    String displayName,
    String description,
    String status,                 // MATCHED | MISSING | IN_PROGRESS
    int weight,
    String suggestedActionPath,    // e.g. "/skills?add=postgres"
    String externalUrl,            // for completed artifacts
    LocalDate completedDate
) {}

public record CareerGoalSummary(
    Long id,
    String targetRoleCode,
    String targetRoleDisplayName,
    String status,                 // ACTIVE | ARCHIVED
    Integer archivedCoverage,
    Instant archivedAt,
    Instant createdAt
) {}

public record CoverageDelta(int current, int previous, LocalDate since, int delta) {}
```

---

## API Implementation

### New Endpoints

| Method | Path | Description | Auth | Request | Response |
|--------|------|-------------|------|---------|----------|
| GET    | `/api/v1/career/target-roles`                         | List 10 catalog roles (localized)            | OWNER | —                            | `List<TargetRoleSummary>` |
| GET    | `/api/v1/career/goals`                                | List user's goals (active + archived)        | OWNER | —                            | `{ active: CareerGoalSummary?, archived: List<CareerGoalSummary> }` |
| POST   | `/api/v1/career/goals`                                | Create goal (use `?force=true` to switch)    | OWNER | `{ targetRoleCode }`         | `CareerGoalSummary` (or 409 if active exists and `force` not set) |
| GET    | `/api/v1/career/goals/{id}/gap`                       | Gap report                                    | OWNER | —                            | `GapReport` |
| POST   | `/api/v1/career/goals/{id}/archive`                   | Archive goal                                  | OWNER | —                            | `CareerGoalSummary` |
| POST   | `/api/v1/career/goals/{id}/reactivate`                | Reactivate (archives current active)          | OWNER | —                            | `CareerGoalSummary` |
| PATCH  | `/api/v1/career/goals/{id}/progress/{requirementCode}`| Mark progress on a requirement                | OWNER | `{ kind, status, externalUrl?, completedDate?, notes? }` | `void` |
| DELETE | `/api/v1/career/goals/{id}`                           | Soft delete                                   | OWNER | —                            | 204 |

### Subpath Awareness

All frontend API calls use the existing axios client with `baseURL: \`${import.meta.env.BASE_URL}api\``. No code change needed in the axios infra; just register the new endpoints under `api/v1/career/...` and call relatively.

For deep-link "suggested action paths" returned by the backend (e.g. `/skills?add=postgres`), the **backend returns the path WITHOUT the subpath prefix**. The frontend prepends `import.meta.env.BASE_URL` when constructing the actual link. Documented as a controller-side rule in `CareerController` JavaDoc.

---

## Security Implementation

### Authorization

- All endpoints under `/api/v1/career/**` require authenticated user with role `OWNER`.
- Spring Security config: add `.requestMatchers("/api/v1/career/**").hasRole("OWNER")`.
- Service layer additionally filters by `userId` AND `tenantId` (defense in depth).

### Data Protection

- No new sensitive fields. Reuses existing user identity. Notes on progress rows are user-provided text, sanitized as plain text (no markdown rendering).
- Audit: events `CareerGoalCreatedEvent` etc. include `tenantId`, `userId`, `goalId`, `timestamp`. Logged via `@Slf4j`.

### Recruiter Chat Privacy

- Add `UserCareerGoal*` tables to the explicit exclusion list in the recruiter-chat RAG retriever (`ProfileContentRetriever`).
- Integration test asserts a question like "what are this person's career goals?" returns a no-data answer.

---

## Performance Targets

| Metric | Target | Measurement |
|--------|--------|-------------|
| Gap computation latency p95 | < 500 ms | Micrometer timer `career.gap.compute.duration_ms` |
| Catalog query latency p95   | < 100 ms | Spring Data JPA query logging |
| Page TTI (cached)           | < 1.5 s  | Manual Lighthouse smoke |
| Liquibase seed time         | < 3 s    | Boot log timing |

---

## Testing Strategy

### Test Pyramid

```
                E2E Tests (10%)
               /              \
           Integration (30%)
          /                   \
      Unit Tests (60%)
```

### Test Coverage Breakdown

**Unit Tests:**
- `GapAnalysisServiceTest`: empty profile, partial profile, fully matched profile, story tag overlap edge cases, weight rounding, snapshot upsert idempotency.
- `CareerGoalServiceTest`: create-with-no-active, create-with-active (409), archive-and-switch atomicity, reactivate edge cases.
- `TargetRoleCatalogServiceTest`: localization fallback (en used when locale missing).
- DTO record validation tests for `GapReport`, `GapItem`.

**Integration Tests:**
- `CareerControllerIT`: full happy path goal create → gap → progress → archive.
- `CareerGpsLiquibaseIT`: fresh DB has exactly 10 target roles with full requirements.
- `RecruiterChatPrivacyIT`: chat does not surface goal data.
- `MultiTenantIsolationIT`: user A in tenant 1 cannot see/modify user B in tenant 2's goal.

**E2E Tests (Playwright):**
- `career-gps.spec.ts`: set goal → see gaps → mark progress → reload → see updated %.
- `career-gps-switch.spec.ts`: switch target role with confirmation dialog.

**Target Coverage:** 80% on new `com.interviewme.career` package.

---

## Deployment Strategy

### Local Development
```bash
cd src
./gradlew :sboot:bootRun
# Liquibase auto-runs and seeds 10 target roles
# Hit http://localhost:8080/interviewme-app/career/gps
```

### Docker DEV / PROD
Standard build + deploy as per workspace instructions:
```bash
cd src
# 1. Bump version (MINOR — new feature)
#    gradle.properties: appVersion=1.42.0
#    frontend/package.json: "version": "1.42.0"
# 2. Build
bash buildImage.sh
# 3. Deploy DEV
cd others/docker && docker compose up -d
# 4. Smoke E2E against DEV
cd ../../e2e && npx playwright test career-gps
# 5. Deploy PROD (after approval)
cd ../src && docker compose up -d
```

### Environment Variables
None new. Re-uses existing DB and JWT config.

---

## Sample Target-Role JSONs (3 of 10)

These will be authored under `sboot/src/main/resources/db/changelog/data/target-roles/` (one per role). Liquibase migration loads them via a series of `<insert>` blocks (or `<loadData>` from a CSV — TBD; insert blocks chosen for clarity given JSONB and i18n shape).

### Role 1: Staff Engineer — FinTech (US remote)

```json
{
  "code": "STAFF_ENG_FINTECH_US",
  "version": 1,
  "seniority": "STAFF",
  "geo": "US_REMOTE",
  "domain_tags": ["fintech", "payments", "high-scale"],
  "display_name_i18n": {
    "en": "Staff Engineer — FinTech (US remote)",
    "pt-BR": "Staff Engineer — FinTech (US remoto)"
  },
  "description_i18n": {
    "en": "Staff-level IC role at a US fintech. Owns critical payment infrastructure, mentors senior engineers, drives multi-team technical strategy. Expects deep distributed-systems and payments-domain expertise plus visible external presence.",
    "pt-BR": "Função IC de Staff em fintech US. Responsável por infraestrutura crítica de pagamentos, mentora engenheiros sêniores, conduz estratégia técnica multi-time. Espera expertise profunda em sistemas distribuídos e domínio de pagamentos, além de presença externa visível."
  },
  "skill_requirements": [
    { "skill_canonical": "Java",                     "min_years": 8, "min_depth": 4, "weight": 9, "kind": "MUST_HAVE" },
    { "skill_canonical": "Spring Boot",              "min_years": 5, "min_depth": 4, "weight": 7, "kind": "MUST_HAVE" },
    { "skill_canonical": "PostgreSQL",               "min_years": 5, "min_depth": 4, "weight": 7, "kind": "MUST_HAVE" },
    { "skill_canonical": "Kafka",                    "min_years": 4, "min_depth": 4, "weight": 8, "kind": "MUST_HAVE" },
    { "skill_canonical": "Kubernetes",               "min_years": 3, "min_depth": 3, "weight": 6, "kind": "MUST_HAVE" },
    { "skill_canonical": "AWS",                      "min_years": 4, "min_depth": 3, "weight": 6, "kind": "MUST_HAVE" },
    { "skill_canonical": "Distributed Systems",      "min_years": 5, "min_depth": 4, "weight": 10, "kind": "MUST_HAVE" },
    { "skill_canonical": "Observability",            "min_years": 3, "min_depth": 3, "weight": 5, "kind": "MUST_HAVE" },
    { "skill_canonical": "English (Professional)",   "min_years": 0, "min_depth": 4, "weight": 9, "kind": "MUST_HAVE" },
    { "skill_canonical": "Go",                       "min_years": 1, "min_depth": 2, "weight": 3, "kind": "NICE_TO_HAVE" }
  ],
  "story_requirements": [
    {
      "code": "distributed_transactions",
      "display_name_i18n": { "en": "Distributed transactions / Saga pattern", "pt-BR": "Transações distribuídas / padrão Saga" },
      "description_i18n": {
        "en": "A concrete story where you designed or owned a distributed transaction problem (saga, two-phase commit, outbox, idempotency).",
        "pt-BR": "Uma história concreta onde você projetou ou liderou um problema de transação distribuída (saga, two-phase commit, outbox, idempotência)."
      },
      "required_tags": ["saga", "distributed-tx", "two-phase-commit", "outbox", "idempotency"],
      "weight": 9
    },
    {
      "code": "high_scale_payments",
      "display_name_i18n": { "en": "High-scale payments at >10k TPS", "pt-BR": "Pagamentos em alta escala >10k TPS" },
      "description_i18n": {
        "en": "A story showing you designed or operated payment systems handling >10k TPS sustainably.",
        "pt-BR": "História demonstrando que você projetou ou operou sistemas de pagamento sustentando >10k TPS."
      },
      "required_tags": ["high-scale", "payments", "tps", "throughput"],
      "weight": 9
    },
    {
      "code": "incident_leadership",
      "display_name_i18n": { "en": "Incident leadership", "pt-BR": "Liderança em incidentes" },
      "description_i18n": {
        "en": "A story where you led incident response or postmortem for a critical outage.",
        "pt-BR": "História em que você liderou resposta a incidente ou postmortem de uma queda crítica."
      },
      "required_tags": ["incident", "postmortem", "outage", "sre", "oncall"],
      "weight": 6
    }
  ],
  "artifact_requirements": [
    {
      "code": "conf_talk_1",
      "kind": "TALK",
      "display_name_i18n": { "en": "1 talk at a tech conference (BR or international)", "pt-BR": "1 palestra em conferência tech (BR ou internacional)" },
      "description_i18n": {
        "en": "Speaking at a public tech conference signals technical leadership and English public-speaking ability.",
        "pt-BR": "Palestrar em conferência tech pública sinaliza liderança técnica e capacidade de fala pública (especialmente em inglês)."
      },
      "weight": 7
    },
    {
      "code": "oss_pr_1k_stars",
      "kind": "OSS_CONTRIB",
      "display_name_i18n": { "en": "1 merged PR in an OSS project >1k stars", "pt-BR": "1 PR mergeado em projeto OSS >1k stars" },
      "description_i18n": {
        "en": "A merged contribution to a notable open-source project shows ability to navigate large codebases and collaborate publicly.",
        "pt-BR": "Contribuição mergeada em projeto open-source notório demonstra navegar codebase grande e colaborar publicamente."
      },
      "weight": 6
    },
    {
      "code": "blog_posts_en",
      "kind": "BLOG_POST",
      "display_name_i18n": { "en": "3 technical posts in English (Medium / personal blog)", "pt-BR": "3 posts técnicos em inglês (Medium / blog pessoal)" },
      "description_i18n": {
        "en": "Three published technical posts in English signal written communication maturity expected at Staff level abroad.",
        "pt-BR": "Três posts técnicos publicados em inglês sinalizam maturidade de escrita técnica esperada em nível Staff fora do Brasil."
      },
      "weight": 5
    },
    {
      "code": "english_proficiency_advanced",
      "kind": "LANGUAGE_PROFICIENCY",
      "display_name_i18n": { "en": "Advanced English (C1+)", "pt-BR": "Inglês avançado (C1+)" },
      "description_i18n": {
        "en": "Self-attested or test-attested C1+ English proficiency.",
        "pt-BR": "Proficiência em inglês auto-atestada ou comprovada por exame em nível C1+."
      },
      "weight": 8
    }
  ]
}
```

### Role 2: Senior Backend Developer — Brazil

```json
{
  "code": "SENIOR_BACKEND_BR",
  "version": 1,
  "seniority": "SENIOR",
  "geo": "BR",
  "domain_tags": ["backend", "saas", "scale-up"],
  "display_name_i18n": {
    "en": "Senior Backend Developer — Brazil",
    "pt-BR": "Desenvolvedor(a) Backend Sênior — Brasil"
  },
  "description_i18n": {
    "en": "Senior backend IC at a Brazilian scale-up. Strong individual delivery, code review and mentoring of mid-level peers, comfortable with cloud-native deployment.",
    "pt-BR": "IC Backend Sênior em scale-up brasileira. Forte entrega individual, code review e mentoria de pessoas pleno, à vontade com deploy cloud-native."
  },
  "skill_requirements": [
    { "skill_canonical": "Java",                     "min_years": 5, "min_depth": 4, "weight": 9, "kind": "MUST_HAVE" },
    { "skill_canonical": "Spring Boot",              "min_years": 4, "min_depth": 4, "weight": 8, "kind": "MUST_HAVE" },
    { "skill_canonical": "PostgreSQL",               "min_years": 4, "min_depth": 3, "weight": 7, "kind": "MUST_HAVE" },
    { "skill_canonical": "Docker",                   "min_years": 3, "min_depth": 3, "weight": 6, "kind": "MUST_HAVE" },
    { "skill_canonical": "REST APIs",                "min_years": 5, "min_depth": 4, "weight": 8, "kind": "MUST_HAVE" },
    { "skill_canonical": "Unit Testing",             "min_years": 4, "min_depth": 4, "weight": 6, "kind": "MUST_HAVE" },
    { "skill_canonical": "Git",                      "min_years": 5, "min_depth": 3, "weight": 4, "kind": "MUST_HAVE" },
    { "skill_canonical": "Linux",                    "min_years": 3, "min_depth": 3, "weight": 4, "kind": "MUST_HAVE" },
    { "skill_canonical": "Kafka",                    "min_years": 1, "min_depth": 2, "weight": 4, "kind": "NICE_TO_HAVE" },
    { "skill_canonical": "AWS",                      "min_years": 1, "min_depth": 2, "weight": 4, "kind": "NICE_TO_HAVE" }
  ],
  "story_requirements": [
    {
      "code": "production_outage_fix",
      "display_name_i18n": { "en": "Diagnosed and fixed a production outage", "pt-BR": "Diagnosticou e corrigiu uma queda em produção" },
      "description_i18n": {
        "en": "A story showing concrete troubleshooting of a real outage with measurable resolution time.",
        "pt-BR": "História mostrando troubleshooting concreto de incidente real com tempo de resolução mensurável."
      },
      "required_tags": ["outage", "incident", "production", "debugging"],
      "weight": 7
    },
    {
      "code": "feature_end_to_end",
      "display_name_i18n": { "en": "Owned a feature end-to-end (design → ship)", "pt-BR": "Conduziu uma feature ponta-a-ponta (design → entrega)" },
      "description_i18n": {
        "en": "A story where you owned a non-trivial feature from technical design through deploy.",
        "pt-BR": "História onde você conduziu uma feature não-trivial do design técnico ao deploy."
      },
      "required_tags": ["feature-ownership", "design", "shipped", "delivery"],
      "weight": 7
    }
  ],
  "artifact_requirements": [
    {
      "code": "personal_github_active",
      "kind": "OPEN_SOURCE_PROJECT",
      "display_name_i18n": { "en": "Active personal GitHub with at least 1 public project", "pt-BR": "GitHub pessoal ativo com ao menos 1 projeto público" },
      "description_i18n": {
        "en": "A small but real public side project (not a tutorial fork).",
        "pt-BR": "Um projeto paralelo público pequeno mas real (não um fork de tutorial)."
      },
      "weight": 5
    },
    {
      "code": "blog_post_pt_or_en",
      "kind": "BLOG_POST",
      "display_name_i18n": { "en": "1 technical blog post (PT or EN)", "pt-BR": "1 post técnico (PT ou EN)" },
      "description_i18n": {
        "en": "A single published technical post demonstrating writing skill.",
        "pt-BR": "Um post técnico publicado demonstrando capacidade de escrita."
      },
      "weight": 4
    },
    {
      "code": "english_proficiency_intermediate",
      "kind": "LANGUAGE_PROFICIENCY",
      "display_name_i18n": { "en": "Intermediate English (B2)", "pt-BR": "Inglês intermediário (B2)" },
      "description_i18n": {
        "en": "Reading docs and async written collaboration in English.",
        "pt-BR": "Leitura de documentação e colaboração escrita assíncrona em inglês."
      },
      "weight": 5
    }
  ]
}
```

### Role 3: Tech Lead — LATAM (multi-country, multi-tz)

```json
{
  "code": "TECH_LEAD_LATAM",
  "version": 1,
  "seniority": "LEAD",
  "geo": "LATAM",
  "domain_tags": ["leadership", "distributed-team", "multi-tz"],
  "display_name_i18n": {
    "en": "Tech Lead — LATAM (multi-country, multi-tz)",
    "pt-BR": "Tech Lead — LATAM (multipaís, multifuso)"
  },
  "description_i18n": {
    "en": "Hybrid IC + people-leader role over a distributed LATAM team. Owns delivery cadence across multiple countries and time zones; balances coding and unblocking the team.",
    "pt-BR": "Função híbrida IC + liderança de pessoas sobre time LATAM distribuído. Responsável pela cadência de entrega em múltiplos países e fusos; equilibra codar e desbloquear o time."
  },
  "skill_requirements": [
    { "skill_canonical": "Java",                     "min_years": 6, "min_depth": 4, "weight": 7, "kind": "MUST_HAVE" },
    { "skill_canonical": "System Design",            "min_years": 4, "min_depth": 4, "weight": 9, "kind": "MUST_HAVE" },
    { "skill_canonical": "Code Review",              "min_years": 4, "min_depth": 4, "weight": 7, "kind": "MUST_HAVE" },
    { "skill_canonical": "Mentoring",                "min_years": 3, "min_depth": 3, "weight": 8, "kind": "MUST_HAVE" },
    { "skill_canonical": "Agile Methodologies",      "min_years": 4, "min_depth": 3, "weight": 6, "kind": "MUST_HAVE" },
    { "skill_canonical": "PostgreSQL",               "min_years": 4, "min_depth": 3, "weight": 5, "kind": "MUST_HAVE" },
    { "skill_canonical": "Spanish (Conversational)", "min_years": 0, "min_depth": 3, "weight": 7, "kind": "MUST_HAVE" },
    { "skill_canonical": "English (Professional)",   "min_years": 0, "min_depth": 4, "weight": 8, "kind": "MUST_HAVE" }
  ],
  "story_requirements": [
    {
      "code": "led_distributed_team",
      "display_name_i18n": { "en": "Led a distributed multi-country team", "pt-BR": "Liderou um time distribuído multipaís" },
      "description_i18n": {
        "en": "A story showing concrete leadership of engineers in 2+ countries / time zones.",
        "pt-BR": "História mostrando liderança concreta de engenheiros em 2+ países / fusos horários."
      },
      "required_tags": ["leadership", "distributed-team", "multi-country", "multi-tz", "remote"],
      "weight": 9
    },
    {
      "code": "career_growth_mentee",
      "display_name_i18n": { "en": "Mentored an engineer who got promoted", "pt-BR": "Mentorou alguém que foi promovido(a)" },
      "description_i18n": {
        "en": "A story showing direct mentorship that produced a measurable career outcome (promotion, role change).",
        "pt-BR": "História mostrando mentoria direta que produziu resultado de carreira mensurável (promoção, mudança de função)."
      },
      "required_tags": ["mentoring", "promotion", "growth", "career"],
      "weight": 7
    }
  ],
  "artifact_requirements": [
    {
      "code": "internal_talk_or_workshop",
      "kind": "TALK",
      "display_name_i18n": { "en": "Ran 1 internal talk or workshop", "pt-BR": "Conduziu 1 palestra ou workshop interno" },
      "description_i18n": {
        "en": "A workshop or all-hands talk delivered internally to engineers.",
        "pt-BR": "Workshop ou palestra all-hands ministrada internamente para engenheiros."
      },
      "weight": 5
    },
    {
      "code": "team_charter_doc",
      "kind": "OTHER",
      "display_name_i18n": { "en": "Authored a team charter / engineering principles doc", "pt-BR": "Redigiu um charter de time / doc de princípios de engenharia" },
      "description_i18n": {
        "en": "A document codifying how the team works (review process, on-call, decision logs).",
        "pt-BR": "Documento codificando como o time funciona (processo de review, on-call, decision logs)."
      },
      "weight": 6
    },
    {
      "code": "english_proficiency_advanced",
      "kind": "LANGUAGE_PROFICIENCY",
      "display_name_i18n": { "en": "Advanced English (C1+)", "pt-BR": "Inglês avançado (C1+)" },
      "description_i18n": {
        "en": "Comfortable leading meetings and async written communication in English.",
        "pt-BR": "Confortável conduzindo reuniões e comunicação escrita assíncrona em inglês."
      },
      "weight": 8
    }
  ]
}
```

(Remaining 7 roles to author in tasks.md: Principal SRE, Head of Engineering, Engineering Manager BR, Senior Frontend BR, Backend Architect FinTech LATAM, Data Platform Engineer, Senior Mobile Developer.)

---

## Risk Assessment

| Risk | Probability | Impact | Mitigation |
|------|-------------|--------|------------|
| Canonical skill names referenced by seed don't exist in `skill` table | Medium | High (boot fail) | Liquibase precondition checks each referenced skill name; halt with explicit error message. |
| Story tag matching is too lenient (false positives) | Medium | Low | v1 is intentionally lenient; tighten in v2 based on real user feedback. |
| Coverage % feels arbitrary or unfair to users | Medium | Medium | Show **per-section** breakdowns clearly; document weight philosophy in UI tooltip. Iterate. |
| Authoring 10 high-quality role JSONs takes longer than planned | High | Low (delays Phase 1) | Founder authors 3 roles → ship Phase 1 with 3 → backfill remaining 7 in a v1.1. |
| Recruiter chat accidentally includes goal data | Low | High (privacy) | Integration test gates the privacy guarantee. |
| Performance regressions on profiles with 1000+ skills | Low | Medium | Index on `(user_id, skill_id)` and bounded query plans. Realistic max <100 skills per user. |

---

## Success Criteria Verification

### From Specification

1. **Catalog completeness (10 roles)**
   - Test: integration test queries `target_role` count.
   - Target: 10.
   - Status: TBD.

2. **Gap report renders for real profile**
   - Test: integration test against seeded user profile.
   - Target: coverage between 1–99%, ≥3 missing items.
   - Status: TBD.

3. **End-to-end weekly progress flow**
   - Test: `e2e/tests/career-gps.spec.ts`.
   - Target: passes against DEV.
   - Status: TBD.

4. **Performance**
   - Test: load test in DEV with synthetic data.
   - Target: gap compute p95 < 500 ms.
   - Status: TBD.

5. **Privacy**
   - Test: `RecruiterChatPrivacyIT`.
   - Target: chat returns no goal data.
   - Status: TBD.

6. **i18n parity**
   - Test: existing i18n linter + manual smoke.
   - Target: zero missing keys.
   - Status: TBD.

---

## Open Questions / Deferred Decisions

**Resolved During Planning:**
- [x] LLM in gap analysis: NO (Phase 3 only).
- [x] Coin cost: NONE (Phase 1 free).
- [x] Story matching: tag overlap on declared `required_tags`.
- [x] Concurrent goals: only 1 ACTIVE per user.
- [x] Visibility: strictly owner-private.

**Deferred to Future Features:**
- [ ] LLM-driven dynamic role generation → Spec 0XX (Phase 3, future).
- [ ] Automated artifact detection (GitHub crawler, Medium fetch) → separate spec.
- [ ] "Skill Gap Filler / Learning Ladder" course recommendations → Spec 028 (next).
- [ ] Peer comparisons / cohort analytics → separate spec when liquidity sufficient.
- [ ] Weekly digest emails → separate spec wiring `CareerGoalProgressEvent` to email service.

---

## References

- [Feature Specification](./spec.md)
- [Project Constitution](../../.specify/memory/constitution.md)
- [Project Overview](../../.specify/memory/project-overview.md)
- [Strategy doc — Section 3.2 Career GPS](../../../home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/strategy/2026-05-06-positioning-icp-narrative.md)

---

## Sign-Off

**Planning Complete:** Yes
**Constitution Validated:** All applicable principles satisfied
**Ready for Implementation:** Yes (pending content authoring of remaining 7 role JSONs, which can happen in parallel with Phase 1 schema work)

**Recommended Next Command:** `/speckit.tasks` to generate or refine the actionable task breakdown.

---

**Plan Version:** 1.0.0
**Last Updated:** 2026-05-06
**Estimated Implementation Time:** ~3 working days
