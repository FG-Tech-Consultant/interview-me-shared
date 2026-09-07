# Feature Specification: D2 — Career GPS / Path Designer

**Feature ID:** 027-career-gps
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Overview

### Problem Statement

A senior developer who wants to grow into a specific target role (e.g. "Staff Engineer in fintech, US remote") today has no honest, contextual answer to the question: **"What is missing in my profile, specifically, to be a credible candidate for this role?"**

- LinkedIn shows the profile, never the **path**.
- Coursera/Udemy sell courses, never a **plan**.
- Generic "career advice" articles list skills, but cannot reason about **the developer's real story graph**.

The result: senior devs aim at higher roles based on intuition and recruiter feedback, often blind to what is actually missing — both in **hard skills** (e.g. distributed transactions / saga) and in **non-skill artifacts** (a conference talk, an OSS contribution, technical writing in English, a public side project).

### Feature Summary

The **Career GPS / Path Designer** lets a developer pick a target role from a curated catalog of role templates (Staff Engineer FinTech US, Senior Backend BR, Tech Lead LATAM, Head of Engineering, Principal SRE, etc.) and computes an **actionable gap analysis** rooted in three sources:

1. The user's real profile (skills, stories, jobs, experience projects).
2. The parameterized target-role template (required skills + required artifacts).
3. (Future, out of scope here) Patterns from similar profiles already in the database.

The output is **not gamification**. It is a structured, privacy-aware list of concrete missing items with weights, evidence (or lack thereof) from the user's own data, and a coverage percentage that updates as the user adds skills, stories, and artifacts to the platform.

### Target Users

- **Primary:** Senior / Staff / Tech Lead developers (ICP-A "Vocal Senior Dev" from the strategy doc) who already have a profile in Interview Me and want to design a path to a specific next role.
- **Secondary:** Mid-level developers (3–7 years) using the catalog of target roles as a self-discovery mechanism.
- **Out of audience:** Recruiters, hiring managers, anonymous public visitors. The Career GPS view is **owner-only**.

---

## Constitution Compliance

Reference: `.specify/memory/constitution.md` v2.4.0.

**Applicable Principles:**

- **Principle 1: Simplicity First** — Phase 1 is a JSON-driven catalog of 10 hand-curated target roles, NO LLM in the loop for gap computation. Plain SQL joins between user data and role-template requirements. No premature abstraction toward dynamic role generation.
- **Principle 2: Containerization** — N/A directly (no infra change). Liquibase seed loads with the existing container; no new services.
- **Principle 3: Modern Java Standards** — Use Java records for the gap-analysis result DTOs (`GapItem`, `GapReport`, `CareerGoalSummary`). Use pattern matching where it helps clarity (e.g. computing artifact evidence by type).
- **Principle 4: Data Sovereignty and Multi-Tenant Isolation** — `UserCareerGoal` is tenant-owned and includes `tenant_id` with index. Read endpoints filtered by tenant. `TargetRole` and its requirement tables are **catalog data** (tenant-agnostic, shared across tenants, like `Skill`).
- **Principle 5: AI Integration and LLM Management** — **Phase 1 explicitly does NOT use an LLM for gap computation.** Gap analysis is deterministic SQL + Java logic. Phase 3 (out of scope this spec) will add LLM-driven dynamic target-role generation.
- **Principle 6: Observability and Debugging** — Log goal creation, gap re-computation, and target-role version used. Track metric "career_goal_active_count" per tenant.
- **Principle 7: Security, Privacy, and Credential Management** — `UserCareerGoal` and gap reports are **strictly private** (owner-only, never surfaced on the public profile, never used by recruiter chat). RBAC: `OWNER` only.
- **Principle 8: Multi-Tenant Architecture** — All user data (`UserCareerGoal`, `UserCareerGoalProgress`) tenant-filtered automatically via the existing JPA tenant filter.
- **Principle 9: Freemium Model and Coin-Based Monetization** — **Phase 1 is FREE for all tenants.** Setting goals and viewing the gap report does not consume coins. Future paid extensions (LLM dynamic role, deep "filler course recommendations") may move to coins; that is out of scope here.
- **Principle 10: Full-Stack Modularity and Separation of Concerns** — New backend domain package `com.interviewme.career` (max 500 lines per service). New React page under `frontend/src/pages/career/CareerGpsPage.tsx` (max 300 lines, split into subcomponents).
- **Principle 11: Database Schema Evolution** — All schema via Liquibase, timestamp-named, with rollback. Seed data via Liquibase `loadData` from CSV/JSON resources.
- **Principle 12: Async Job Processing** — N/A. Gap computation is synchronous and cheap (single goal × ~30 requirement rows).
- **Principle 13: LinkedIn Compliance** — N/A. No LinkedIn interaction.
- **Principle 14: Event-Driven Architecture** — Emit `CareerGoalUpdatedEvent` on goal create/change, `CareerGoalProgressEvent` on artifact/skill mark-complete. Useful for future weekly digest emails.

**Internationalization (planned amendment):** In scope for this feature. UI labels and target-role display names/descriptions are localized (en + pt-BR). User-generated career goal notes are NOT translated.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: Set Goal & See Gaps

**Actor:** Senior developer (OWNER), already has a populated profile (jobs, skills, stories).
**Goal:** Pick "Staff Engineer in FinTech, US remote" as a target and immediately see a credible gap analysis.
**Preconditions:**
- User is authenticated.
- User has a Profile with at least 1 JobExperience and 5 UserSkills.
- The 10 seed `TargetRole` templates have been loaded.

**Steps:**
1. User navigates to `/career/gps` from the sidebar.
2. System shows the catalog of 10 target roles, each with a card (title, seniority, geo, domain tags, short description).
3. User clicks "Staff Engineer — FinTech (US remote)".
4. System creates a `UserCareerGoal` linking user → target role and runs `GapAnalysisService.computeGap(goalId)`.
5. System shows a `GapReport`:
   - Overall coverage **%** (e.g. 64%).
   - "Skills you have" list (matched UserSkill rows with depth/years).
   - "Skills missing" list (canonical skill names, ordered by weight).
   - "Story evidence missing" list (e.g. *no story citing distributed transactions / saga*).
   - "Artifacts missing" list (e.g. *public talk*, *OSS contribution to project >1k stars*, *3 technical posts in English*).
6. User reads the report and decides which gaps to act on.

**Success Criteria:**
- Gap report renders within 500 ms p95 (database query + render only, no LLM).
- Every missing skill is linkable to "Add this skill" CTA on the user's skills page.
- Every missing artifact has a clear, plain-language description (no jargon).
- Coverage % is reproducible: same inputs → same %.

---

#### Scenario 2: Check Progress Weekly

**Actor:** Same developer, one week later.
**Goal:** See whether recent profile updates moved the gap %.
**Preconditions:**
- User already has an active `UserCareerGoal`.
- During the week the user added 2 new skills, 1 new STAR story (covering "saga / distributed transactions"), and marked one artifact ("Conference talk at QCon BR 2026") as completed.

**Steps:**
1. User opens `/career/gps`.
2. System detects active goal and re-runs `computeGap(goalId)` against current profile state.
3. System shows updated `GapReport`:
   - Coverage moved from 64% → 78%.
   - "Story evidence missing" no longer lists distributed transactions (matched by tag/title to the new story).
   - "Artifacts missing" no longer lists the talk artifact (status COMPLETED with date and external link).
4. UI shows a small delta block: "+14% since 2026-04-29" with the 3 items that closed.

**Success Criteria:**
- Re-computation is automatic on page load (no manual refresh button required, but one is available).
- A historical snapshot of last gap % is persisted per goal so the delta is computable.
- Newly added stories are matched to story-evidence requirements deterministically by tag and skill linkage (no LLM).

---

#### Scenario 3: Pick a Different Target

**Actor:** Same developer, decides Staff Engineer is not the right next step and wants to explore Tech Lead LATAM.
**Goal:** Switch the active target role without losing prior history.
**Preconditions:**
- User already has an active `UserCareerGoal` for Staff Engineer FinTech US.

**Steps:**
1. User opens `/career/gps`.
2. User clicks "Change target role".
3. System shows the catalog with the current active goal highlighted.
4. User picks "Tech Lead — LATAM (multi-country, multi-tz)".
5. System asks: "Archive your current goal (Staff Engineer FinTech US, 64% complete) or keep both?"
6. User picks "Archive current and switch".
7. System sets old `UserCareerGoal.status = ARCHIVED`, creates a new `UserCareerGoal` for Tech Lead LATAM, computes its gap, and shows the new report.

**Success Criteria:**
- Only one goal can be `ACTIVE` at a time per user.
- Archived goals are still visible under "Past goals" with their final coverage % at archive time.
- The user can re-activate an archived goal (which archives the currently active one).

---

### Edge Cases

- **Empty profile:** User picks a target role with 0 skills and 0 jobs. System renders the report with 0% coverage and a banner "Build your profile first — every requirement here is missing because we have nothing to compare against."
- **Stale data:** A target-role template version changes after a user already set a goal against the older version. `UserCareerGoal` stores the `targetRoleVersion` it was created against; gap analysis always uses the current version, but the report shows a small "Template updated" badge so the user knows requirements changed.
- **Skill alias mismatch:** The user has skill "PostgreSQL" but the target role lists "Postgres" as required. Skills are matched via canonical `Skill` row IDs, never free-text. The seed JSONs reference `skill_id` (resolved during Liquibase load by canonical name).
- **Story evidence ambiguity:** A story has tags `["saga", "distributed-tx"]` and a target role requires evidence for `distributed_transactions`. Matching is by **explicit tag mapping** declared in the `TargetRoleStoryRequirement` row (`required_tags = ["saga", "distributed-tx", "two-phase-commit"]`). Match if the story has at least one tag in the set.
- **Artifact requires manual completion:** An artifact requirement like "1 conference talk" cannot be auto-detected from profile data. The user manually toggles "I did this" and provides an optional URL + date. Stored in `UserCareerGoalProgress`.
- **Goal deletion:** User deletes a goal. All `UserCareerGoalProgress` rows soft-delete via `deleted_at`. They can be recovered by re-creating the same goal within 30 days (matched by user + target_role).

---

## Functional Requirements

### Core Capabilities

**REQ-001: Curated catalog of target roles**
- **Description:** The system MUST ship with 10 hand-curated `TargetRole` records seeded via Liquibase. Each target role is identified by a stable `code` (e.g. `STAFF_ENG_FINTECH_US`) and has localized display name + description (en + pt-BR), seniority band, geo, domain tags, and a `version` integer for evolution.
- **Acceptance Criteria:**
  - On a fresh DB, exactly 10 target roles are present after Liquibase runs.
  - Each target role has at least 8 `TargetRoleSkillRequirement` rows and at least 3 `TargetRoleArtifactRequirement` rows.
  - Each target role has at least 2 `TargetRoleStoryRequirement` rows.
  - Catalog data is tenant-agnostic and shared across all tenants.

**REQ-002: User can set a single active career goal**
- **Description:** The user MAY create a `UserCareerGoal` referencing a `TargetRole`. At most one `UserCareerGoal` per user has `status = ACTIVE`. Creating a new goal while one is active prompts the user to archive the existing one.
- **Acceptance Criteria:**
  - `POST /api/v1/career/goals` with `{ targetRoleCode }` creates an ACTIVE goal if none exists.
  - If an ACTIVE goal already exists, the endpoint returns 409 Conflict with current goal info; the user must call a second explicit action to archive-and-switch.
  - `GET /api/v1/career/goals` returns the active goal + list of archived goals for the current tenant + user.

**REQ-003: Deterministic gap analysis**
- **Description:** The system MUST compute a `GapReport` deterministically (no LLM) from: the user's current `UserSkill`, `Story`, and `UserCareerGoalProgress` rows joined against the target role's three requirement tables.
- **Acceptance Criteria:**
  - Two consecutive `GET /api/v1/career/goals/{id}/gap` calls with no profile changes return identical `GapReport` payloads.
  - Skills are matched by `Skill.id` only (never by free text).
  - Stories are matched by tag overlap declared in the requirement.
  - Artifacts are matched by the user's `UserCareerGoalProgress.status = COMPLETED` for the given requirement code.
  - Coverage % = `weighted_completed / weighted_total` rounded to integer, where weights live on the requirement rows.

**REQ-004: User can mark artifacts complete**
- **Description:** For artifact requirements that cannot be detected from profile data (talks, OSS contributions, blog posts), the user can manually mark them complete with optional URL + date, stored in `UserCareerGoalProgress`.
- **Acceptance Criteria:**
  - `PATCH /api/v1/career/goals/{id}/progress/{requirementCode}` accepts `{ status, externalUrl, completedDate }` and upserts a row.
  - Re-computing the gap immediately reflects the change.
  - Toggling back to `IN_PROGRESS` or `NOT_STARTED` is allowed.

**REQ-005: Goal history & archiving**
- **Description:** Archived goals are retained with their last-known coverage snapshot. Users can view past goals.
- **Acceptance Criteria:**
  - `POST /api/v1/career/goals/{id}/archive` sets status to `ARCHIVED` and stores `archivedCoverage` and `archivedAt`.
  - `GET /api/v1/career/goals?status=ARCHIVED` lists archived goals.
  - `POST /api/v1/career/goals/{id}/reactivate` sets status to `ACTIVE` and archives the currently active goal (if any) atomically.

**REQ-006: Coverage delta tracking**
- **Description:** The system MUST persist the coverage % each time the gap is computed (capped at one snapshot per day per goal) so the UI can display weekly delta.
- **Acceptance Criteria:**
  - `UserCareerGoalSnapshot` row created on first gap-compute of a calendar day.
  - UI shows "since DATE: +N%" comparing today vs the most recent snapshot >= 5 days old (or all-time first if no such snapshot exists).
  - Snapshots are pruned beyond 1 year.

**REQ-007: Privacy & owner-only access**
- **Description:** Career goals and gap reports are strictly private to the owner. Never returned by recruiter chat, never appearing on `/p/:slug`, never on `candidates/search`.
- **Acceptance Criteria:**
  - All endpoints under `/api/v1/career/**` require role `OWNER` (the authenticated profile-owning user).
  - No public/tokenized access path exists.
  - Recruiter chat RAG retrievers explicitly exclude `UserCareerGoal*` from indexed content (verified by integration test).

### User Interface Requirements

**REQ-UI-001: Career GPS catalog page**
- **Description:** A page at `/career/gps` shows the catalog of 10 target roles when the user has no active goal, OR the active gap report when they do.
- **Acceptance Criteria:**
  - Sidebar entry "Career GPS" visible to authenticated owners (i18n key `nav.careerGps`).
  - Catalog cards show title, seniority badge, geo chip, domain tags, 1-line description.
  - "Set as goal" button on each card.
  - Cards are localized (en + pt-BR).

**REQ-UI-002: Gap report view**
- **Description:** When an active goal exists, the page shows: overall coverage %, weekly delta, three sections (Skills, Story Evidence, Artifacts), and a "Change target role" button.
- **Acceptance Criteria:**
  - Coverage rendered as a large number + horizontal progress bar.
  - Each section is collapsible; counts shown on header (e.g. "Skills (3 missing of 12)").
  - Each missing item has explanatory text + suggested next step.
  - Each missing skill has a "Go to Skills" deep link.
  - Each missing story has a "Create story with these tags" deep link.
  - Each missing artifact has a "Mark complete" inline toggle with optional URL + date inputs.

**REQ-UI-003: Goal history drawer**
- **Description:** "Past goals" drawer accessible from the gap report page lists archived goals with their final coverage.
- **Acceptance Criteria:**
  - Drawer lists archived goals (date archived, target role, final coverage).
  - "Reactivate" button per row (with confirmation dialog if there is an active goal).

### Data Requirements

**REQ-DATA-001: Target role catalog tables**
- **Description:** Persist the 10-template catalog in 4 tables: `target_role`, `target_role_skill_requirement`, `target_role_story_requirement`, `target_role_artifact_requirement`. Catalog tables are tenant-agnostic.
- **Acceptance Criteria:**
  - Schema created via Liquibase migration.
  - Seed data loaded via Liquibase `loadData` from `db/changelog/data/target-roles/` JSON resources.
  - Each row links to canonical `Skill` by `skill_id` for skill requirements (resolved at seed time).

**REQ-DATA-002: User goal & progress tables**
- **Description:** Persist user state in `user_career_goal`, `user_career_goal_progress`, `user_career_goal_snapshot`. All tenant-filtered.
- **Acceptance Criteria:**
  - `tenant_id` column with index on every user table.
  - Foreign keys to `user`, `target_role`.
  - `(user_id, status)` partial unique index ensuring at most one ACTIVE goal per user.
  - Soft-delete via `deleted_at`.

---

## Success Criteria

The feature will be considered successful when:

1. **Catalog completeness**: 10 hand-curated target-role templates seed cleanly on a fresh DB.
   - Measurement: `SELECT COUNT(*) FROM target_role WHERE deleted_at IS NULL` returns 10 after Liquibase runs.

2. **Gap report renders correctly for a real profile**: A test user with at least 5 skills and 2 stories sees a non-trivial gap report (>0% coverage and at least 3 missing items) for the target role "Staff Engineer FinTech US".
   - Measurement: integration test asserts coverage between 1% and 99% and `missingItems.size() >= 3`.

3. **End-to-end weekly progress flow**: An E2E test (Playwright) sets a goal, sees gaps, marks an artifact complete, adds a skill via API, and observes coverage % increase on page reload.
   - Measurement: e2e/tests/career-gps.spec.ts passes against DEV.

4. **Performance**: Gap computation p95 < 500 ms for a profile with up to 100 skills and 50 stories.
   - Measurement: log-based metric `career.gap.compute.duration_ms` p95 over 7 days on DEV.

5. **Privacy**: Recruiter chat answering "What are this candidate's career goals?" against a profile that has set a goal returns "I don't have access to that information" (or equivalent), confirmed by integration test.
   - Measurement: integration test in `chat` package.

6. **i18n parity**: All UI strings render correctly in en and pt-BR with no missing keys.
   - Measurement: i18n linter passes; manual smoke pass switching language.

---

## Key Entities

### TargetRole (catalog, tenant-agnostic)

**Attributes:**
- `id`: BIGSERIAL PK
- `code`: VARCHAR(64) UNIQUE — stable code, e.g. `STAFF_ENG_FINTECH_US`
- `version`: INT — incremented when requirements change materially
- `seniority`: VARCHAR(32) — `MID`, `SENIOR`, `STAFF`, `PRINCIPAL`, `LEAD`, `HEAD`
- `geo`: VARCHAR(32) — `BR`, `LATAM`, `US`, `EU`, `GLOBAL`, `US_REMOTE`, etc.
- `domain_tags`: JSONB — e.g. `["fintech","payments"]`
- `display_name_i18n`: JSONB — `{"en":"Staff Engineer — FinTech (US remote)","pt-BR":"..."}`
- `description_i18n`: JSONB — same shape
- `is_active`: BOOLEAN — soft-disable
- `created_at`, `updated_at`

**Relationships:**
- One `TargetRole` has many `TargetRoleSkillRequirement`, `TargetRoleStoryRequirement`, `TargetRoleArtifactRequirement`.

### TargetRoleSkillRequirement

**Attributes:**
- `id`: BIGSERIAL PK
- `target_role_id`: FK
- `skill_id`: FK to canonical `Skill`
- `min_years`: INT — minimum YoE expected
- `min_depth`: INT — minimum depth (1–5)
- `weight`: INT — 1–10 (used in coverage formula)
- `requirement_kind`: VARCHAR(16) — `MUST_HAVE` or `NICE_TO_HAVE`

### TargetRoleStoryRequirement

**Attributes:**
- `id`: BIGSERIAL PK
- `target_role_id`: FK
- `code`: VARCHAR(64) — e.g. `distributed_transactions`
- `display_name_i18n`: JSONB
- `description_i18n`: JSONB
- `required_tags`: JSONB — array of tag strings; story matches if its `tags` overlap
- `weight`: INT — 1–10

### TargetRoleArtifactRequirement

**Attributes:**
- `id`: BIGSERIAL PK
- `target_role_id`: FK
- `code`: VARCHAR(64) — e.g. `conf_talk_1`, `oss_pr_1k_stars`
- `kind`: VARCHAR(32) — `TALK`, `OSS_CONTRIB`, `BLOG_POST`, `OPEN_SOURCE_PROJECT`, `CERTIFICATION`, `BOOK`, `LANGUAGE_PROFICIENCY`, `OTHER`
- `display_name_i18n`: JSONB
- `description_i18n`: JSONB
- `weight`: INT — 1–10

### UserCareerGoal (tenant-owned)

**Attributes:**
- `id`: BIGSERIAL PK
- `tenant_id`: FK (indexed)
- `user_id`: FK
- `target_role_id`: FK
- `target_role_version`: INT — snapshot of version at create time
- `status`: VARCHAR(16) — `ACTIVE`, `ARCHIVED`
- `archived_coverage`: INT — final % at archive time, nullable
- `archived_at`: TIMESTAMPTZ, nullable
- `created_at`, `updated_at`, `deleted_at`

**Constraints:**
- Partial unique index `(user_id, status)` WHERE `status = 'ACTIVE' AND deleted_at IS NULL`.

### UserCareerGoalProgress

**Attributes:**
- `id`: BIGSERIAL PK
- `tenant_id`, `user_id`, `goal_id` (FK)
- `requirement_kind`: VARCHAR(16) — `SKILL`, `STORY`, `ARTIFACT`
- `requirement_code`: VARCHAR(64) — code from the matching requirement table
- `status`: VARCHAR(16) — `NOT_STARTED`, `IN_PROGRESS`, `COMPLETED`
- `external_url`: VARCHAR(2048), nullable
- `completed_date`: DATE, nullable
- `notes`: TEXT, nullable
- `created_at`, `updated_at`

**Note:** Progress rows exist only when the user has explicitly interacted with a requirement (toggled artifact complete, etc.). For SKILL and STORY kinds, the system primarily relies on derived state from `UserSkill` / `Story` rows; explicit progress rows are an override mechanism.

### UserCareerGoalSnapshot

**Attributes:**
- `id`: BIGSERIAL PK
- `tenant_id`, `user_id`, `goal_id`
- `snapshot_date`: DATE — calendar day
- `coverage_pct`: INT — 0–100
- `missing_skills_count`: INT
- `missing_stories_count`: INT
- `missing_artifacts_count`: INT
- `created_at`

**Constraints:**
- Unique `(goal_id, snapshot_date)`.

---

## Dependencies

### Internal Dependencies

- `Profile`, `JobExperience`, `UserSkill`, `Skill`, `Story`, `ExperienceProject` entities (already exist — extend, don't duplicate).
- Existing tenant filter (`Filter("tenantFilter")`) and JWT-based tenant resolver.
- Existing i18n infrastructure (`react-i18next` namespaces).
- Existing Liquibase master changelog and `loadData` infra.

### External Dependencies

- None. No new third-party libraries. No LLM calls. No external APIs.

---

## Assumptions

1. The user has populated their profile with at least minimal data (≥1 job, ≥3 skills) for the gap report to be meaningful. Empty-profile users get a sensible empty-state banner.
2. The 10 hand-curated target roles are authored by the founder for v1. Quality of curation is a manual process and will be refined over future minor versions.
3. Skill matching is exact-match-by-canonical-`Skill.id`. The skill catalog is assumed to already cover the canonical names referenced by the target-role JSONs (verified by Liquibase preconditions during seed).
4. Story tag matching is overlap-based (any one tag in the required set matches). This is intentionally lenient for v1; tightening is future work.
5. The user manually marks artifact requirements complete. Automated detection (e.g. fetching GitHub PRs) is out of scope.
6. Phase 1 has no LLM in the loop. Coverage % is fully deterministic.

---

## Out of Scope

The following are explicitly excluded from this feature:

1. **LLM-driven dynamic target-role generation** (Phase 3 in the strategy doc). v1 ships only the 10 curated templates.
2. **Automatic artifact detection** (e.g. crawling GitHub for OSS contributions, fetching Medium posts). User manually toggles completion.
3. **Recommendation engine for "what to do next"** beyond surfacing missing items. No LLM-generated narrative ("here is your 3-month plan..."). That is the future "Skill Gap Filler / Learning Ladder" (3.9 in strategy doc), separate spec.
4. **Peer comparisons** ("8 of 10 Staff Engineers in our DB also have a conf talk"). Requires anonymized aggregate analytics, separate spec.
5. **Sharing the goal or gap report externally** — strictly private to the owner.
6. **Coin spending** for any Career GPS feature. v1 is 100% free.
7. **Weekly digest emails** with progress updates. Will be triggered by `CareerGoalProgressEvent` in a future feature; this spec only emits the events.
8. **Mobile-only refinements**. Page is responsive but no mobile-only flows.

---

## Security & Privacy Considerations

### Security Requirements

- All `/api/v1/career/**` endpoints require authenticated `OWNER` role.
- Tenant filter automatically applied via existing JPA `@Filter`.
- No tokenized public access paths.
- Cross-tenant attempts return 403 (not 404), per existing convention.

### Privacy Requirements

- `UserCareerGoal*` data is **never** included in:
  - Recruiter chat RAG context (verify via integration test).
  - `/p/:slug` public profile.
  - Public API `candidates/search` or `candidates/{id}`.
  - Any export (resume, deck, cover letter).
- The goal status is **owner-private**. Even other authenticated users in the same tenant cannot see another user's goals (in the multi-user-per-tenant future). Enforced by `user_id` filter in addition to `tenant_id`.
- LGPD: User can delete their goal at any time; soft-delete cascades to progress rows.

---

## Performance Expectations

- **Gap computation latency**: p95 < 500 ms for a profile with up to 100 UserSkill rows and 50 Story rows.
- **Catalog query**: < 100 ms (10 rows, indexed).
- **Page TTI**: < 1.5 s on cached repeat visit.

---

## Error Handling

### Error Scenarios

**ERROR-001: Active goal already exists on POST**
- **User Experience:** UI shows a dialog "You already have an active goal: Staff Engineer FinTech US (64%). Archive it and switch?" with confirm/cancel.
- **Recovery Path:** User confirms archive-and-switch (atomic backend op) or cancels.

**ERROR-002: Target role code not found**
- **User Experience:** UI shows toast "That target role no longer exists" and refreshes the catalog.
- **Recovery Path:** User picks another role.

**ERROR-003: Skill ID referenced in seed not found in canonical catalog**
- **User Experience:** Liquibase migration fails fast at boot.
- **Recovery Path:** Developer fixes the seed JSON or adds the missing canonical skill.

**ERROR-004: Tenant mismatch on progress update**
- **User Experience:** 403 Forbidden.
- **Recovery Path:** N/A — defense in depth.

---

## Testing Scope

### Test Categories

**Functional Testing:**
- Unit tests for `GapAnalysisService` covering: empty profile, fully-covered profile, partial profile with skills only, partial profile with artifacts only, story tag overlap matching.
- Repository tests for `(user_id, status)` partial unique index enforcement.
- Mapper tests for `GapReport` DTO assembly.
- Liquibase test loading the 10 seed roles into a fresh DB.

**User Acceptance Testing:**
- A real owner sets a goal and reads the report; coverage % is plausible against their actual profile.
- Marking an artifact complete updates the report on reload.
- Switching target roles works without data loss.

**E2E Testing (Playwright, against DEV):**
- `e2e/tests/career-gps.spec.ts`:
  - Login as test user with seeded profile.
  - Navigate to `/career/gps`.
  - Pick "Staff Engineer FinTech US" → assert gap report renders with coverage % between 1 and 99.
  - Mark a specific artifact ("conf_talk_1") complete via UI → reload → assert coverage % increased.
  - Switch target role to "Tech Lead LATAM" → assert old goal archived and new gap report renders.

**Edge Case Testing:**
- 0-skill profile: report shows 0% and empty-state banner.
- 100% covered profile: report shows 100% and "You're ready" banner.
- Goal switching while another is in flight: idempotency.

---

## Notes

- The 10-target-role catalog is the **opinionated curation moat** for v1. Quality matters more than quantity. Each role JSON should reflect real fintech / scale-up / SRE / Head-of-Eng patterns observed in the founder's network and confirmed by 1-2 experienced peers.
- Coverage formula is intentionally simple (`weighted_completed / weighted_total`) for v1. More sophisticated weighting (e.g. recency decay on skills, partial story credit) is future work.
- This spec deliberately avoids any LLM. Phase 3 (out of scope) introduces dynamic role generation via LLM with the same gap-analysis algorithm wrapping a generated `TargetRole` shape.

---

## Revision History

| Version | Date       | Changes                | Author |
|---------|------------|------------------------|--------|
| 1.0.0   | 2026-05-06 | Initial specification  | nando  |
