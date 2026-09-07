# Feature Specification: Reverse Fit Score (C4 — Anti-Gupy Transparency Layer)

**Feature ID:** 029-reverse-fit-score
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Overview

### Problem Statement

Today the public job page (`/jobs/:companySlug/:jobSlug`) ships a **candidate→job** fit score: how well does *this developer* match *this job*. That solves half the equation. The other half — **how transparent is the company being with the candidate?** — is invisible.

Senior developers (ICP-A in the strategy doc) systematically reject the **Gupy/LinkedIn pattern**: vacancies that hide salary, hide work regime, hide oncall expectation, hide team size, list "best of breed" tech stack wishlists rather than the truth, and reveal interview-process scope only after the candidate already invested 4 hours. The candidate cannot pre-qualify the *company*; they only learn the truth deep into the funnel, by which point sunk-cost has set in.

This spec inverts the score. The job page exposes a **structured, candidate-facing transparency profile**: salary, regime, culture, tech stack honesty, process scope. Each filled field counts toward a deterministic **Reverse Fit Score** (a percentage of completeness, weighted). Companies that fill ≥80% earn a **"Transparent"** badge. Companies that don't get nudged to fill in. The candidate side gains a **filter** (`transparency >= X%`) on the job list.

This is the explicit anti-Gupy positioning from `2026-05-06-positioning-icp-narrative.md` §4.4 #8 and §4.1: radical honesty is the wedge. Not feature parity with traditional ATS — opposite vector.

### Feature Summary

Extend `JobPosting` with structured transparency fields (compensation, work regime, culture markers, tech stack, process honesty). Compute a deterministic Reverse Fit Score on read. Render a `TransparencyPanel` on the public job page with the breakdown + badge. Add an admin form section so HR/hiring-managers fill in. Surface a filter on the job list: "Show only jobs ≥75% transparent". Backwards-compatible: pre-existing jobs default to all-nullable and render "Not disclosed" gracefully — they simply score lower.

### Target Users

- **Hiring Manager / Company Admin (`COMPANY_ADMIN`):** Fills the transparency form when creating/editing a job. Sees the live transparency score in the wizard ("You are at 65% — disclose oncall to reach Transparent threshold"). Wants the badge as a recruiting signal.
- **Candidate (anonymous or authenticated `USER`):** Reads the transparency panel before deciding to engage with the JobFit chat or click Apply. Filters the public job list by minimum transparency.
- **Platform Admin / Product Owner:** Tracks aggregate transparency across the marketplace as a brand health metric ("60% of jobs on Interview Me are ≥80% transparent — that's our moat").

---

## Constitution Compliance

**Applicable Principles:**

- **Principle 1: Simplicity First** — Pure data + computed-on-read score. No async jobs, no LLM calls, no new services beyond a single `JobTransparencyService` (well under 500 lines). Score is `(weighted_filled / weighted_total) * 100`, deterministic.
- **Principle 4: Data Sovereignty and Multi-Tenant Isolation** — All new columns live on `job_posting`, which already carries `tenant_id` and is filtered via the existing `tenantFilter`. No cross-tenant leakage paths added. Public read endpoint (`GET /api/public/v1/jobs/{slug}`) continues to scope by company.
- **Principle 7: Security, Privacy, and Credential Management** — Salary range is owner-controlled via existing `salary_publish` boolean (Wave 31). The transparency score honors `salary_publish=false` as **explicitly hidden** (does not penalize the score; treated as "intentionally undisclosed" rather than "missing"). All other fields are owner-controlled too.
- **Principle 8: Multi-Tenant Architecture** — Every read goes through tenant-filtered repositories. Public endpoints already validate tenant via company slug.
- **Principle 9: Freemium Model** — Transparency badge is **free for all tenants**. It is a brand/positioning lever, not a paid feature. Aligned with the strategic intent of attracting senior devs to the marketplace.
- **Principle 10: Full-Stack Modularity** — Backend: one new service `JobTransparencyService` + DTO `JobTransparencyBadge`. Frontend: one new component `TransparencyPanel.tsx` (≤300 lines), one form section in the job wizard. No service exceeds budgets.
- **Principle 11: Database Schema Evolution** — Single Liquibase migration adds nullable columns (no data migration, no downtime). Backwards compat by construction.
- **Principle 14: Event-Driven Architecture** — N/A. No domain events emitted; transparency score is computed-on-read.

Principles 2 (Containerization), 3 (Java 25), 5 (AI), 6 (Observability — basic INFO log on score computation), 12 (Async Jobs), 13 (LinkedIn) are not directly relevant.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: HR fills the transparency form

**Actor:** Company admin (`COMPANY_ADMIN` role) on `/company/jobs/:id/edit` (or create wizard).
**Goal:** Disclose enough about the job to earn the **Transparent** badge.
**Preconditions:** User authenticated, owns a `Company`, has at least one draft `JobPosting`.

**Steps:**
1. User navigates to the job edit form. The existing form (Wave 23 wizard) shows tabs: Basics / Description / Requirements / Salary / **Transparency (NEW)**.
2. The Transparency tab presents grouped fields:
   - **Compensation:** `salary_min`, `salary_max`, `salary_currency`, `salary_publish` (already exist from Wave 31), plus new `equity_pct_min`, `equity_pct_max`, `signing_bonus_disclosed` (boolean), `signing_bonus_amount` (optional).
   - **Work Regime:** `work_regime` enum (`REMOTE` / `HYBRID` / `ONSITE`), `timezone_overlap_hours` (integer 0–8), `travel_percent` (integer 0–100).
   - **Culture:** `team_size`, `async_sync` enum (`ASYNC_FIRST` / `SYNC_FIRST` / `MIXED`), `oncall_expectation` enum (`NONE` / `BUSINESS_HOURS` / `ROTATION_24_7`), `eng_pm_ratio` (e.g., "5:1"), `eng_product_ratio`.
   - **Tech Stack Honest:** `primary_stack` (string array, max 8 items — "the things you actually use daily"), `secondary_stack` (optional, max 8).
   - **Process Honesty:** `interview_stages_count` (integer 1–10), `interview_total_hours_estimate` (decimal), `takehome` boolean, `takehome_hours` (integer, only if takehome=true).
3. As the user fills fields, a live **Transparency Meter** at the top of the tab updates: "62% — fill 2 more fields to reach Transparent".
4. User saves. Backend persists; on the next read the computed score is returned in the response.

**Success Criteria:**
- All new fields persist correctly with multi-tenant isolation.
- Live meter reflects deterministic computed score (matches backend on save+reload).
- Reaching ≥80% surfaces a confirmation: "You earned the Transparent badge — it will show on the public job page".

---

#### Scenario 2: Candidate sees the badge + breakdown on the public job page

**Actor:** Anonymous visitor or authenticated `USER` on `/jobs/:companySlug/:jobSlug`.
**Goal:** Decide whether to engage (chat, leave contact, Apply) before sinking time.
**Preconditions:** A published `JobPosting` exists; some transparency fields filled.

**Steps:**
1. User lands on the public job page.
2. Below the existing hero (Wave 30.3 brand-tinted) and above the JobFit chat CTA (Wave 6), a new **TransparencyPanel** renders.
3. Panel header shows the score (e.g., **"82% Transparent"**) with a colored progress bar — green ≥80, amber 50–79, gray <50.
4. If ≥80%, a **"Transparent" badge** chip is shown next to the company name in the hero.
5. The panel body shows the five categories as collapsible accordions with per-category subscores. Each disclosed field renders its value; each undisclosed field renders "Not disclosed" in muted text. Hidden-by-owner (e.g., `salary_publish=false`) renders "Hidden by employer" with a distinct muted-italic style — explicitly different from "Not disclosed".
6. User can hover the score to see a tooltip: "Score = (weighted disclosed fields / weighted total fields). Fields hidden by the employer are excluded from the denominator."

**Success Criteria:**
- Panel renders for every job, even legacy jobs with all-null fields (in which case score = 0% and a soft message: "This employer has not disclosed transparency details.").
- Badge appears iff score ≥80.
- Subpath-aware (panel uses `import.meta.env.BASE_URL` for any internal links).
- i18n: every label and tooltip translates en + pt-BR.

---

#### Scenario 3: Candidate filters the public job list by transparency

**Actor:** Candidate browsing `/jobs` (the public listing — exists post-Wave 5 era).
**Goal:** Surface only jobs that meet a minimum transparency bar.
**Preconditions:** Job list page exists with filtering UI.

**Steps:**
1. User opens `/jobs`.
2. A new filter chip group appears: **"Min transparency"** with options: `Any` / `≥50%` / `≥75%` / `≥80% (Transparent)`.
3. User selects `≥75%`. The list re-queries (`GET /api/public/v1/jobs?minTransparency=75`) and re-renders only matching jobs.
4. Each job card in the list displays a small badge: a colored dot + percentage. Jobs ≥80% display the Transparent chip inline.
5. User combines this with existing filters (location, role family, seniority — Wave 23) and lands on a curated list.

**Success Criteria:**
- Filter is purely backend (DB-side WHERE on computed score column or recomputed from raw fields — see plan).
- No N+1: score is either materialized (preferred) or computed in a single SQL expression.
- Filter is sharable via URL query param: `?minTransparency=75` is bookmarkable.
- Empty state: "No jobs match — try lowering the transparency threshold".

---

### Edge Cases

- **All fields null (legacy job posted before this feature):** Score = 0%. Panel shows soft empty state. Job still listed if filter is `Any`.
- **`salary_publish = false`:** Salary fields are excluded from BOTH numerator and denominator (intentionally hidden ≠ undisclosed). The category subscore for Compensation re-weights the remaining compensation fields. If the *only* compensation field is `salary_publish=false` and nothing else, the Compensation category is marked "Hidden by employer" and contributes 0/0 weight — neutral.
- **`takehome = false`:** `takehome_hours` is auto-considered "filled" (since N/A), no penalty.
- **Score boundary at 79.5%:** Round half-up to 80 → badge shows. Documented in plan.
- **Mid-edit recompute drift:** Live meter computes client-side from form state; backend recomputes authoritatively on save. If they disagree by >2pp, frontend shows a console warning (dev-only).
- **Tenant A's transparency score on tenant B's public read:** Public reads are tenant-scoped via company slug → no cross-tenant leakage possible.
- **Unicode / overflow in `primary_stack`:** Each stack item ≤40 chars; array max 8. Backend validates.

---

## Functional Requirements

### Core Capabilities

**FR-1: Structured transparency fields persisted on JobPosting**
- **Description:** Add the five categories of transparency fields to `JobPosting` (or a child table — see plan). All nullable, all owner-editable.
- **Acceptance Criteria:**
  - Database migration adds columns without breaking existing rows.
  - Existing jobs read back successfully with new fields = null.
  - Field updates respect tenant isolation (cross-tenant write returns 403).

**FR-2: Deterministic reverse fit score computation**
- **Description:** A pure function maps the field set → a percentage [0..100], using a documented weighting scheme.
- **Acceptance Criteria:**
  - Same input always produces same output (no time/random factors).
  - `salary_publish=false` is treated as "hidden by employer" (excluded from numerator AND denominator), not as "missing".
  - When all fields are null and salary_publish=true (default), score = 0%.
  - When all fields are filled, score = 100%.
  - Boundary case 79.5% rounds up to 80% (Transparent threshold inclusive).

**FR-3: Reverse fit score returned in public job DTO**
- **Description:** `GET /api/public/v1/jobs/{slug}` and `/jobs/{slug}` return a `transparencyBadge` object: `{ score: int, isTransparent: boolean, categoryBreakdown: { compensation: int, regime: int, culture: int, stack: int, process: int }, hiddenByEmployerCategories: string[] }`.
- **Acceptance Criteria:**
  - DTO shape stable; documented in API contract.
  - Score matches backend computation on the persisted entity.
  - `isTransparent = score >= 80`.

**FR-4: TransparencyPanel component on public job page**
- **Description:** React component renders the score + breakdown on `/jobs/:companySlug/:jobSlug`.
- **Acceptance Criteria:**
  - Renders for every job (including legacy).
  - Five collapsible category accordions; "Not disclosed" vs "Hidden by employer" stylistically distinct.
  - Score color-coded: green ≥80, amber 50–79, gray <50.
  - Subpath-aware (no absolute path leaks).
  - i18n en + pt-BR for every visible string.
  - Component file ≤300 lines.

**FR-5: Transparent badge chip on hero (when ≥80%)**
- **Description:** A small chip beside the company name on the public job hero, visible iff `isTransparent=true`.
- **Acceptance Criteria:**
  - Chip uses brand color (Wave 30.3 BrandedThemeProvider) with high-contrast text.
  - Chip has a hover tooltip: "This employer disclosed ≥80% of transparency criteria — including salary, regime, oncall expectation, and process scope."

**FR-6: Admin form section in the job wizard**
- **Description:** New "Transparency" tab in the existing job create/edit wizard (Wave 23) groups the five categories.
- **Acceptance Criteria:**
  - Form uses standard MUI controls + react-hook-form `watch` for live meter.
  - Live meter recomputes deterministically client-side as user types.
  - Field validation: `equity_pct_min ≤ equity_pct_max`, `salary_min ≤ salary_max`, `team_size ≥ 1`, `interview_stages_count ∈ [1,10]`.
  - Save persists via the existing `PUT /api/v1/jobs/{id}` endpoint, extended to accept the new fields.

**FR-7: Public list filter — minTransparency**
- **Description:** `GET /api/public/v1/jobs?minTransparency=75` returns only jobs whose computed score ≥75.
- **Acceptance Criteria:**
  - Filter implemented at SQL level (no in-memory `.filter()` — Principle 1 / project performance rule).
  - Combines orthogonally with existing filters (location, role family, seniority).
  - Default value: 0 (no filter applied).
  - Validation: `minTransparency ∈ [0, 100]`; otherwise 400.

**FR-8: Filter UI on public job list**
- **Description:** Chip group on `/jobs` page: `Any` / `≥50%` / `≥75%` / `≥80% (Transparent)`.
- **Acceptance Criteria:**
  - URL query param `?minTransparency=` reflects the selected chip; bookmarkable.
  - Empty state when no jobs match: "No jobs match this transparency threshold — try lowering it."
  - i18n en + pt-BR.

**FR-9: Job card displays score badge on the list**
- **Description:** Each card on `/jobs` shows a small score badge.
- **Acceptance Criteria:**
  - Format: colored dot + "82%" for non-transparent, full "Transparent ✓" chip for ≥80.
  - Color matches the panel scheme (green / amber / gray).

**FR-10: Backwards compatibility for legacy jobs**
- **Description:** Jobs created before this feature continue to function with no broken UI and no migration of existing data required.
- **Acceptance Criteria:**
  - Reading a legacy job returns `transparencyBadge.score = 0`, all category breakdowns = 0, `hiddenByEmployerCategories = []`.
  - Frontend renders soft empty state, never throws.
  - Listing endpoints continue to return legacy jobs (filter `Any` shows everything; filter ≥50% naturally excludes them).

### Data Requirements

**FR-DATA-1: Field set and weights**
- **Description:** Define the canonical set of fields and their weights. Total = 100 conceptual points.

| Category | Field | Weight |
|---|---|---|
| Compensation (35) | `salary_min`+`salary_max`+`salary_currency` (treated as a triple, all 3 must be non-null) | 20 |
| | `equity_pct_min`+`equity_pct_max` (treated as a pair) | 8 |
| | `signing_bonus_disclosed` (boolean filled either way counts) | 7 |
| Regime (15) | `work_regime` enum | 7 |
| | `timezone_overlap_hours` | 4 |
| | `travel_percent` | 4 |
| Culture (20) | `team_size` | 5 |
| | `async_sync` | 4 |
| | `oncall_expectation` | 6 |
| | `eng_pm_ratio` | 3 |
| | `eng_product_ratio` | 2 |
| Stack (10) | `primary_stack` (array, ≥3 items required to count) | 10 |
| Process (20) | `interview_stages_count` | 6 |
| | `interview_total_hours_estimate` | 6 |
| | `takehome` (boolean filled either way counts) | 4 |
| | `takehome_hours` (only required if takehome=true; auto-credit if takehome=false) | 4 |

- **Acceptance Criteria:**
  - Weights sum to exactly 100.
  - Triples/pairs require ALL constituents non-null to count.
  - `salary_publish=false` removes the Compensation salary triple (20 pts) from BOTH numerator and denominator; the remaining 80-point base is renormalized to 100 for the final score (preventing punishment of legitimate salary opacity policies).

**FR-DATA-2: Migration strategy**
- **Description:** Single Liquibase migration adds nullable columns to `job_posting`. No data backfill needed.
- **Acceptance Criteria:**
  - Migration is timestamp-named per project liquibase guidelines.
  - Includes `<rollback>` for each addColumn.
  - Idempotent in the Liquibase sense (single changeset, single application).

---

## Success Criteria

The feature will be considered successful when:

1. **End-to-end happy path passes:** HR fills 80% of fields → publishes job → candidate visits public job page → Transparent badge shows → candidate filters job list by ≥75% → finds the job. (Verified by Playwright E2E test against DEV.)
   - Measurement: `e2e/tests/reverse-fit-score.spec.ts` green on DEV.

2. **Backwards compatibility:** All pre-existing jobs continue to render without UI errors.
   - Measurement: Manual sweep on DEV after migration; smoke test on `/jobs/sigma/senior-fullstack-typescript-sigma` (Sigma seed).

3. **Determinism:** Same field set produces same score across requests, restarts, processes.
   - Measurement: Unit test in `JobTransparencyServiceTest` — 30 distinct scenarios with golden expected scores.

4. **Multi-tenant isolation:** Tenant A cannot edit tenant B's transparency fields; public reads scoped via company slug.
   - Measurement: Existing OAuth tenant-isolation tests still pass; one new test added covering the new fields.

5. **i18n parity:** Every visible string in panel, badge, filter, and form section has both en and pt-BR translations.
   - Measurement: `npm run i18n:check` (existing script) + manual switch to pt-BR on DEV.

6. **Performance:** Public job list filter (`minTransparency=75`) returns in p95 ≤ 300ms with 1000-job seed dataset.
   - Measurement: `JobPostingService` integration test with seeded data + actuator metrics.

---

## Key Entities

### `JobPosting` (extended)

**New attributes:**
- `salary_min`, `salary_max`, `salary_currency`, `salary_publish` — already exist (Wave 31). Reused.
- `equity_pct_min`: DECIMAL(5,2), nullable, 0–100.
- `equity_pct_max`: DECIMAL(5,2), nullable, 0–100, ≥equity_pct_min.
- `signing_bonus_disclosed`: BOOLEAN, nullable.
- `signing_bonus_amount`: INTEGER, nullable (in `salary_currency`).
- `work_regime`: VARCHAR(16), nullable (enum: REMOTE, HYBRID, ONSITE).
- `timezone_overlap_hours`: SMALLINT, nullable, 0–8.
- `travel_percent`: SMALLINT, nullable, 0–100.
- `team_size`: INTEGER, nullable, ≥1.
- `async_sync`: VARCHAR(16), nullable (enum: ASYNC_FIRST, SYNC_FIRST, MIXED).
- `oncall_expectation`: VARCHAR(20), nullable (enum: NONE, BUSINESS_HOURS, ROTATION_24_7).
- `eng_pm_ratio`: VARCHAR(10), nullable (regex `\d+:\d+`).
- `eng_product_ratio`: VARCHAR(10), nullable.
- `primary_stack`: JSONB array of strings, nullable.
- `secondary_stack`: JSONB array of strings, nullable. (Optional, NOT scored — informational only.)
- `interview_stages_count`: SMALLINT, nullable, 1–10.
- `interview_total_hours_estimate`: DECIMAL(4,1), nullable, ≥0.
- `takehome`: BOOLEAN, nullable.
- `takehome_hours`: SMALLINT, nullable (only meaningful when takehome=true).

**Relationships:** unchanged. Lives on `job_posting`, scoped by `tenant_id`.

### `JobTransparencyBadge` (new, computed/transient — NOT persisted)

**Attributes:**
- `score`: INTEGER, 0–100.
- `isTransparent`: BOOLEAN (`score >= 80`).
- `categoryBreakdown`: { compensation, regime, culture, stack, process } each INTEGER 0–100.
- `hiddenByEmployerCategories`: array of category names where the owner explicitly hid via `salary_publish=false` (today only Compensation can be hidden; future-proofed).

**Relationships:** Computed from a `JobPosting` instance. Returned in the public job DTO. Never written.

---

## Dependencies

### Internal Dependencies

- **Wave 23** (Job creation wizard) — new tab plugged into existing form.
- **Wave 30.3** (BrandedThemeProvider) — Transparent badge chip uses brand color.
- **Wave 31** (structured salary + `salary_publish`) — reuses existing fields.
- **Wave 6** (JobFitChatWidget) — Transparency panel renders above the chat CTA on the same page.
- **Wave 21** (Public API + OAuth2) — `GET /api/public/v1/jobs` + `/jobs/{slug}` extended; the `transparencyBadge` field flows through to MCP / SDK consumers automatically.

### External Dependencies

- None. No new libraries, no new services.

---

## Assumptions

1. The job wizard (Wave 23) is stable enough to receive a new tab without architectural rework.
2. The public job DTO is the single source of truth read by both anonymous visitors and authenticated users — score is computed once on read and shared.
3. The strategic "Transparent" threshold is **80%**. Raising/lowering later is a config change (a constant in `JobTransparencyService`); not a schema change.
4. `salary_publish=false` is the only explicit "hidden by employer" today. Future categories (e.g., "team composition hidden under NDA") can extend `hiddenByEmployerCategories` without breaking the contract.
5. `secondary_stack` is informational only and **does not affect the score**. Scoring only `primary_stack` keeps the signal honest (companies can't pad with optional tech).
6. Existing E2E suite covers the rest of the public job page; this spec adds a focused test, not a rewrite.

---

## Out of Scope

The following are explicitly excluded:

1. **Visibility audit log / change history** for transparency fields. Out of scope; existing entity audit (Wave 22-ish) covers `updated_at` only. A future Wave can add per-field history if needed.
2. **AI-suggested transparency completion** (e.g., "Your job description mentions oncall — set oncall_expectation"). Tempting but separate spec.
3. **Compensation benchmarking** ("Your range $80k–$120k is below market for senior fullstack in EU"). Belongs to Spec 024 (Internal Salary Benchmark).
4. **Verification / certification** of the disclosed values. We trust the employer; the badge is a self-disclosure indicator, not an audit. Future product layer.
5. **Per-tenant configurable threshold** (e.g., "our org defines Transparent as 90%"). Single global threshold (80%) at launch.
6. **Public API search filter for `isTransparent=true`** as a separate boolean param. The `minTransparency=80` filter covers it; no need for a redundant flag.
7. **Notification when a job becomes Transparent** (e.g., email subscribers). Not in v1.
8. **Showing transparency on `/companies/:slug`** as an aggregate company score. Possible Wave 30.5; out of this spec.

---

## Security & Privacy Considerations

### Security Requirements

- All write paths reuse the existing `JobPostingController` authorization (COMPANY_ADMIN role + tenant-scoped repository). No new attack surface.
- Public read endpoint (`/api/public/v1/jobs/{slug}`) was already permitAll; extending its DTO does not change auth.

### Privacy Requirements

- `salary_publish=false` is the explicit mechanism for an employer to hide salary. Honored end-to-end (DTO returns `hiddenByEmployerCategories: ["compensation"]`, score normalization adjusts).
- No PII added. Transparency fields describe the **job/company**, not individuals.

---

## Performance Expectations

- **Public job page DTO:** Adding ~18 fields + 1 computed badge. Read p95 unchanged (same single-row fetch).
- **Public job list filter (`minTransparency=N`):** Implemented as a SQL expression / generated column / view (see plan). p95 ≤ 300ms with 1000 jobs.
- **Wizard live meter:** Pure client-side computation on form-state change; <5ms per recompute.

---

## Testing Scope

### Test Categories

**Functional Testing:**
- Unit: `JobTransparencyService` — 30 golden scenarios (all-null, all-filled, salary_publish=false variations, takehome=false auto-credit, boundary 79.5%→80, etc.).
- Integration: `JobPostingService` — save+read roundtrip, tenant isolation on the new fields.
- Integration: `GET /api/public/v1/jobs?minTransparency=75` — SQL filter correctness with seeded data.

**E2E (Playwright, against DEV):**
- `e2e/tests/reverse-fit-score.spec.ts`:
  1. Login as Sigma `COMPANY_ADMIN`.
  2. Navigate to job edit page; fill 80%+ of the new fields; save.
  3. Log out; visit `/jobs/sigma/senior-fullstack-typescript-sigma`.
  4. Assert Transparent badge visible in hero; assert TransparencyPanel shows ≥80% score.
  5. Visit `/jobs`; apply filter `≥75%`; assert the seeded job appears in the list with the score badge.
  6. Drop filter to `≥80%`; assert still appears.
  7. Drop filter to `Any`; assert still appears alongside legacy jobs.

**User Acceptance Testing:**
- Switch frontend language to pt-BR; verify every visible string translates.
- Test on a legacy job (one with all-null new fields): panel renders soft empty state, badge absent, filter `≥50%` correctly excludes it.

**Edge Case Testing:**
- `salary_publish=false` with otherwise full disclosure → score still computes correctly with renormalization.
- Concurrent edit (two admins) → last-write-wins via existing `updated_at` semantics; no transparency-specific locking.

---

## Notes

The strategic intent is articulated in `2026-05-06-positioning-icp-narrative.md` §4.1 (anti-Gupy radical transparency) and §4.4 #8 (Reverse fit score in the company-side priority list). This spec executes #8 with the smallest possible surface area: pure data model + computed score + UI surfaces. No new services beyond a tiny computation helper. No external dependencies. No async jobs. The leverage comes from **positioning**, not engineering — the engineering is intentionally boring.

The 80% threshold and the weighting table (FR-DATA-1) are deliberately set in a single constant file for future tuning. We expect to revisit weights once we see real-world distribution (e.g., if 95% of jobs cluster at 70–79%, raise weight on culture markers to spread the curve).

---

## Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0   | 2026-05-06 | Initial specification | Speckit (parent agent) |
