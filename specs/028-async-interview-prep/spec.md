# Feature Specification: C3 — Async Interview Prep page

**Feature ID:** 028-async-interview-prep
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Overview

### Problem Statement

Two of the most consistently named "Gupy errors" in the strategy doc (`2026-05-06-positioning-icp-narrative.md`, Section 4.1) are:

- **#3 — Vídeo-pitch obrigatório**: candidates hate recording a 2-minute monocórdico pitch. High drop-off. Interview Me already replaces video with conversational chat (Wave 6 `JobFitChatWidget`), but candidates who pass the JobFit step are still left **blind** about what comes next.
- **#8 — Silêncio pós-aplicação**: candidate applies, hears nothing for 3 weeks, gets a generic rejection. The platform's commitment is "**feedback estruturado obrigatório**." Wave 10 covered status-change notifications, but it does not tell the candidate *what to prepare for*.

There is a structural gap on the company side: a hiring company has no public surface to tell candidates **"these are the stages, the topics, the format, the time commitment, and who will interview you."** As a result:

- Candidates show up to interviews under-prepared, blame themselves, leave bad Glassdoor reviews.
- Companies blame "candidate quality" instead of their own opacity.
- Top candidates self-select out — they have multiple options and prefer the company that respects their time.

The async interview prep page closes that gap. It is also a **marketing surface** for companies serious about candidate experience: pre-application visibility signals "we have our process figured out, we will not waste your time."

### Feature Summary

A per-job public page (`/jobs/{company-slug}/{job-slug}/prep`) where a hiring company publishes the structure of its interview process for that specific job: stages, topics per stage, optional study materials, total time estimate, who the interviewers are (cross-link to Hiring Manager Profile from spec 030), and an FAQ. The page has three visibility modes — `pre_application` (public marketing), `post_application` (default; revealed after the candidate applies), `invited_only` (revealed by recruiter via shareable link). The post-application mode is the default and is linked from the application-confirmation email, directly attacking Gupy error #8 (silêncio pós-aplicação).

### Target Users

- **Hiring Manager / Company Admin (`COMPANY_ADMIN`)** — authors and publishes the prep page, picks visibility mode, edits markdown content per stage.
- **Candidate (anonymous or authenticated `USER`)** — consumes the prep page, either as marketing pre-application or as post-application guidance after receiving the confirmation email.
- **Recruiter (`COMPANY_ADMIN`)** — shares a tokenized `invited_only` link with hand-picked candidates outside the standard application funnel.

---

## Constitution Compliance

**Applicable Principles** (from `.specify/memory/constitution.md` v2.4.0):

- **Principle 1: Simplicity First** — Single new aggregate root (`JobInterviewPrep`) attached 1:1 to `JobPosting`. No new microservice, no new auth flow. JSON columns for `stages`, `materials`, `faq` keep the schema flat. Reuses existing public-job route hierarchy from spec 022.
- **Principle 4: Data Sovereignty and Multi-Tenant Isolation** — `JobInterviewPrep.tenant_id` is mandatory, indexed, and enforced via the existing Hibernate `tenantFilter`. Cross-tenant reads MUST return 403, never 404 (consistent with Wave 21 OAuth2 isolation rules).
- **Principle 5: AI Integration and LLM Management** — N/A for v1 (content is human-authored markdown). v2 may offer "AI-suggest stages from job description" — explicitly out of scope here.
- **Principle 7: Security, Privacy, and Credential Management** — Markdown content MUST be sanitized server-side (XSS prevention) before persistence and on render. `invited_only` tokens follow the same JWT-with-expiry pattern as Package share links from `4.4 Packages`.
- **Principle 8: Multi-Tenant Architecture** — All queries filter by `tenant_id`. Visibility enforcement happens **service-layer** (not just frontend). Public endpoint validates the prep belongs to the same tenant as the resolved job before returning.
- **Principle 10: Full-Stack Modularity and Separation of Concerns** — New backend domain package `com.interviewme.interviewprep` with controller/service/repository/dto split. Frontend page max 300 lines; markdown editor extracted to a reusable component.
- **Principle 11: Database Schema Evolution** — One Liquibase changeset (`yyyyMMddHHmmss-job-interview-prep.xml`) creates the table + indexes + rollback. No raw SQL.
- **Principle 14: Event-Driven Architecture** — Publishes `InterviewPrepPublishedEvent` so the existing `ApplicationNotificationListener` (Wave 10) can include the prep link in the application-confirmation email when prep is `post_application` AND `published_at IS NOT NULL`.

**Anti-Gupy Alignment (Strategy Section 4.1):**

- Eliminates **error #3** (silent monocórdico video) by replacing "we will tell you what to prepare for in a video later" with "here's the prep page, in writing, async, on your time."
- Eliminates **error #8** (silêncio pós-aplicação) by giving the application-confirmation email a real payload: a link to "what comes next."
- Reinforces **error #1 antidote** (eliminação > conexão): the prep page is an explicit invitation to the dialog, not a filter.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: Company creates and publishes the prep page

**Actor:** `COMPANY_ADMIN` for tenant Sigma Software Group
**Goal:** Document the interview process for `senior-fullstack-typescript-sigma` so future applicants know what to expect.
**Preconditions:**
- User is logged in as `COMPANY_ADMIN`.
- The job posting `senior-fullstack-typescript-sigma` exists under Sigma's tenant.

**Steps:**
1. User navigates to the job's admin edit page and clicks **"Interview Prep"** tab (new).
2. UI shows a form with: visibility selector, total time estimate (minutes), hiring-manager picker (links to a `HiringManagerProfile` from spec 030, optional), and a stages editor (add/remove/reorder).
3. For each stage, user fills: stage name (e.g., "HR Screen"), expected duration (minutes), markdown topic body, optional study-material links (label + URL).
4. User adds 3 FAQ entries (markdown question + markdown answer).
5. User picks visibility = `post_application`, hits **Save Draft**, then **Publish**.
6. System validates content (markdown sanitization, total time = sum of stage durations or override), persists, sets `published_at`, publishes `InterviewPrepPublishedEvent`.

**Success Criteria:**
- `JobInterviewPrep` row exists for that job with `published_at != NULL`.
- Hitting the public URL `/jobs/sigma/senior-fullstack-typescript-sigma/prep` while not authenticated AND not having applied returns 403 (forbidden) — **not** 404 (which would leak existence to non-applicants).
- Hitting `/api/v1/jobs/{jobId}/interview-prep` as the authoring `COMPANY_ADMIN` returns the full payload.

#### Scenario 2: Pre-application candidate views a public prep page

**Actor:** Anonymous candidate browsing `/jobs/acme/staff-engineer-acme`
**Goal:** Decide whether to apply, partly based on how respectfully Acme runs its process.
**Preconditions:**
- Acme's `COMPANY_ADMIN` has published `JobInterviewPrep` for this job with visibility = `pre_application`.

**Steps:**
1. Anonymous user lands on `/jobs/acme/staff-engineer-acme` (existing PublicJobPage).
2. A new banner / link reads: **"See the interview process before you apply →"**.
3. User clicks, navigates to `/jobs/acme/staff-engineer-acme/prep`.
4. Page renders: stages with sanitized markdown, total time estimate, materials, FAQ, hiring-manager card (from spec 030 if linked).
5. User decides to apply, returns via "Apply now" CTA on the prep page.

**Success Criteria:**
- Public unauthenticated GET succeeds (200) for `pre_application` visibility.
- Page is SEO-indexable (server-rendered or static metadata via existing patterns).
- All clicks have stable `data-testid` for analytics (Wave 0–10 convention).

#### Scenario 3: Post-application candidate receives the prep link by email

**Actor:** Candidate `lia@dev.io` who just applied to `sigma/senior-fullstack-typescript-sigma`
**Goal:** Know what comes next without having to email the recruiter.
**Preconditions:**
- The job's `JobInterviewPrep` exists, is published, visibility = `post_application`.
- Candidate completed the JobFit chat and clicked **Apply** (or `leave-contact`).

**Steps:**
1. The application-confirmation email (already sent by Wave 10's pipeline) now includes a section: **"Interview prep — what comes next"** with a deep link.
2. Candidate clicks the link → navigates to `/jobs/sigma/senior-fullstack-typescript-sigma/prep?applicationToken={shortLivedJwt}`.
3. Backend resolves the `applicationToken`, confirms it matches the candidate's `JobApplication.id` AND the job's tenant, returns the prep payload.
4. If the candidate is also logged in (authenticated `USER` who applied via Wave 9 `fit-from-profile`), they can reach the same page via `/jobs/{slugs}/prep` without the token — backend validates `JobApplication` exists for `(userId, jobId)`.

**Success Criteria:**
- Anonymous GET to `/jobs/{slugs}/prep` without `applicationToken` returns 403 for `post_application` visibility.
- Same URL with a valid `applicationToken` returns 200.
- Same URL with an expired or wrong-tenant token returns 401/403.
- Authenticated `USER` who has applied returns 200; one who has not applied returns 403.

### Edge Cases

- **EC-1**: Job is deleted (`deleted_at` set on `JobPosting`). Prep page returns 404 — the parent job no longer exists publicly.
- **EC-2**: Visibility flipped from `pre_application` to `post_application` after publish. Public GETs from anonymous start returning 403; cached pages should bust within 5 minutes (`Cache-Control: max-age=300`).
- **EC-3**: Visibility = `invited_only` and the candidate's invite token has expired. Return 401 with a Problem JSON message: `"this interview prep invite has expired — ask the recruiter for a new link."`
- **EC-4**: `hiring_manager_id` references a `HiringManagerProfile` from a different tenant (cross-tenant FK leak attempt). Service rejects with 400 at write time, not just at read time.
- **EC-5**: Markdown contains `<script>` or `javascript:` URLs. Sanitizer (server-side) strips them before persistence. A second sanitization pass runs on render as defense-in-depth.
- **EC-6**: Company publishes prep, then unpublishes (`published_at = NULL`). All public GETs return 403/404 immediately. The DB row is preserved (so editing in admin survives the unpublish).
- **EC-7**: Stage list is empty (zero stages). Validation rejects publish — a prep page with no stages is meaningless.
- **EC-8**: `time_estimate_minutes` is provided manually but conflicts with the sum of stage durations. UI surfaces a warning; backend stores the manual override (not auto-correct).

---

## Functional Requirements

### Core Capabilities

**FR-1: Single prep document per job**
- **Description:** Each `JobPosting` MAY have at most one `JobInterviewPrep` aggregate. The relationship is 1:0..1.
- **Acceptance Criteria:**
  - Unique index on `job_interview_prep.job_id` (partial: `WHERE deleted_at IS NULL`).
  - Attempting to POST a second prep for the same job returns 409 Conflict with a Problem JSON.

**FR-2: Visibility model with three modes**
- **Description:** `visibility` is one of `pre_application`, `post_application`, `invited_only`. `post_application` is the default at creation.
- **Acceptance Criteria:**
  - Enum stored as VARCHAR(32) in DB, mapped to a Java enum.
  - `pre_application` → publicly readable, no auth needed.
  - `post_application` → readable only by an authenticated `USER` with an existing `JobApplication`, OR an anonymous request carrying a valid `applicationToken` query param.
  - `invited_only` → readable only via a valid `invite_token` query param resolved against a per-prep token table OR JWT signed by the platform with claim `prep_id` and short expiry (≤ 30 days).

**FR-3: Stages structure**
- **Description:** Stages are an ordered list of `{id, name, duration_minutes, topics_md, materials[]}` objects stored as JSONB on the prep entity.
- **Acceptance Criteria:**
  - Stage has: `id` (UUID, generated server-side), `name` (1–80 chars), `duration_minutes` (1–600), `topics_md` (max 8000 chars after sanitization), `materials` (array of `{label, url}`, max 10 items, URLs validated as `https://`).
  - Order is preserved (array order in JSONB is meaningful).
  - Empty stage list → publish forbidden.

**FR-4: FAQ structure**
- **Description:** FAQ is an ordered list of `{id, question_md, answer_md}` stored as JSONB.
- **Acceptance Criteria:**
  - 0–20 entries.
  - `question_md` 1–300 chars, `answer_md` 1–4000 chars (after sanitization).

**FR-5: Top-level materials (orthogonal to stage materials)**
- **Description:** A flat list of process-level materials (not tied to a stage) — e.g., "our engineering blog," "the company README." Stored as JSONB array of `{label, url}`.
- **Acceptance Criteria:**
  - 0–20 entries. URLs `https://` only.

**FR-6: Time estimate**
- **Description:** `time_estimate_minutes` is an integer between 0 and 6000 (100 hours cap, sanity bound).
- **Acceptance Criteria:**
  - Optional. If null, frontend computes it as `sum(stages[].duration_minutes)`.
  - If provided, backend stores it as authoritative.

**FR-7: Hiring manager link (cross-spec dependency on 030)**
- **Description:** `hiring_manager_id` is a nullable FK to `HiringManagerProfile` (defined in spec 030). When set, the public prep page renders a "Who interviews you" card.
- **Acceptance Criteria:**
  - FK constraint with `ON DELETE SET NULL`.
  - Service-layer check at write time: target `HiringManagerProfile.tenant_id` MUST equal the prep's `tenant_id`. Reject with 400 otherwise.
  - If spec 030 has not shipped at the time this spec lands, the column is created but the FK constraint is added in a follow-up migration; v1 stores the raw ID with no FK enforcement (documented in plan).

**FR-8: Publish lifecycle**
- **Description:** `published_at` is null until the company explicitly hits "Publish." Saving draft does not publish.
- **Acceptance Criteria:**
  - `POST /api/v1/jobs/{jobId}/interview-prep` creates draft (201, `published_at=null`).
  - `PUT /api/v1/jobs/{jobId}/interview-prep` updates draft (200).
  - `POST /api/v1/jobs/{jobId}/interview-prep/publish` validates and stamps `published_at = now()` (200).
  - `DELETE /api/v1/jobs/{jobId}/interview-prep/publish` unpublishes (sets `published_at = null`, keeps row) (200).

**FR-9: Public read endpoint**
- **Description:** `GET /api/public/jobs/{companySlug}/{jobSlug}/interview-prep` returns the prep payload subject to visibility rules and authentication state.
- **Acceptance Criteria:**
  - `pre_application` + unauth → 200.
  - `post_application` + unauth without `applicationToken` → 403.
  - `post_application` + unauth with valid `applicationToken` → 200.
  - `post_application` + auth `USER` who applied → 200.
  - `post_application` + auth `USER` who did NOT apply → 403.
  - `invited_only` + valid `invite_token` → 200.
  - `invited_only` + missing/expired token → 401.
  - Visibility enforcement happens in the service, NOT the frontend.

**FR-10: Application-confirmation email integration**
- **Description:** When `JobApplication` is created AND the job's `JobInterviewPrep` is published with visibility `post_application`, the existing confirmation email includes a deep link with a `applicationToken` query param.
- **Acceptance Criteria:**
  - Token is a JWT signed by the platform's existing key infra (Wave 22), claims: `app_id`, `job_id`, `tenant_id`, `exp` (default 30 days).
  - Email template gets a new optional block, gated on prep presence.
  - Existing tests for the confirmation email continue to pass; new tests verify the block is included only when the prep is published and visibility-eligible.

**FR-11: Markdown sanitization (XSS prevention)**
- **Description:** All markdown fields (`stages[].topics_md`, `faq[].question_md`, `faq[].answer_md`) are sanitized server-side before persistence and re-sanitized before render.
- **Acceptance Criteria:**
  - Use a maintained library (recommended: OWASP Java HTML Sanitizer, or `jsoup` Safelist). No regex sanitizers.
  - Allowed: standard markdown elements (headings, lists, links, code, blockquote). Block: `<script>`, `<iframe>`, `<style>`, `on*` event attributes, `javascript:` URLs.
  - Test fixture covers `<script>alert(1)</script>` and `<a href="javascript:alert(1)">x</a>` — both are stripped.

**FR-12: Tenant isolation**
- **Description:** All read/write paths enforce `tenant_id` matches the actor's tenant (or, for public reads, matches the resolved job's tenant).
- **Acceptance Criteria:**
  - Cross-tenant write returns 403.
  - Cross-tenant read returns 403 on authenticated paths, 404 on anonymous public paths (per existing convention to avoid leaking tenant boundaries to anonymous users).

### User Interface Requirements

**REQ-UI-1: Admin editor (in COMPANY_ADMIN job edit flow)**
- **Description:** Tab/page added to the existing job-edit UI for authoring the prep document.
- **Acceptance Criteria:**
  - Stages list with reorder via up/down arrows (drag-and-drop is out of scope v1).
  - Markdown editor component (reuse if one exists in the codebase; otherwise a simple `<textarea>` with a live preview pane).
  - Visibility selector (3 radio options with explanatory copy).
  - "Save Draft" and "Publish" buttons with confirmation dialogs.
  - All interactive elements have `data-testid="interview-prep-{stage|faq|publish|...}"`.

**REQ-UI-2: Public viewer page**
- **Description:** Read-only public route at `/jobs/{companySlug}/{jobSlug}/prep` that consumes the public API.
- **Acceptance Criteria:**
  - Subpath-aware: all internal navigation uses `import.meta.env.BASE_URL`.
  - Renders sanitized markdown via the same renderer used elsewhere (e.g., `parseSections()` Wave 5 pattern, or `react-markdown` with DOMPurify).
  - 403/401 states render a friendly page (not a raw error JSON), with CTA to apply / contact recruiter.
  - SEO meta tags for `pre_application` only.

**REQ-UI-3: PublicJobPage cross-link**
- **Description:** When prep exists and is `pre_application` OR the current viewer is post-application-eligible, show a banner/link on the existing PublicJobPage.
- **Acceptance Criteria:**
  - Banner reads: "See the interview process →" (i18n key `interviewPrep.publicJobBanner.cta`).
  - For `post_application`-eligible viewers, copy switches to "Your interview prep is ready →".

### Data Requirements

**REQ-DATA-1: Prep entity schema**
- **Description:** New table `job_interview_prep`.
- **Acceptance Criteria:**
  - Columns:
    - `id BIGSERIAL PRIMARY KEY`
    - `tenant_id BIGINT NOT NULL` (indexed, FK to `tenant.id`)
    - `job_id BIGINT NOT NULL` (FK to `job_posting.id` ON DELETE CASCADE)
    - `visibility VARCHAR(32) NOT NULL DEFAULT 'post_application'`
    - `stages JSONB NOT NULL DEFAULT '[]'`
    - `faq JSONB NOT NULL DEFAULT '[]'`
    - `materials JSONB NOT NULL DEFAULT '[]'`
    - `time_estimate_minutes INT`
    - `hiring_manager_id BIGINT` (FK to `hiring_manager_profile.id` ON DELETE SET NULL — added later if 030 not shipped yet)
    - `published_at TIMESTAMPTZ`
    - `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`
    - `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`
    - `deleted_at TIMESTAMPTZ`
  - Unique partial index `uq_job_interview_prep_job_active(job_id) WHERE deleted_at IS NULL`.
  - Index on `(tenant_id, published_at)` for admin dashboard listings.

---

## Success Criteria

The feature will be considered successful when:

1. **A company can author and publish a prep page in under 5 minutes.**
   - Measurement: Manual UAT walkthrough on DEV with a fresh job. Stopwatch from "click Interview Prep tab" to "page is live with `pre_application` visibility."

2. **Application-confirmation emails for jobs with published `post_application` prep contain a working deep link.**
   - Measurement: E2E test (see Testing Scope) that applies to a Sigma seed job, intercepts the outgoing email content, asserts the link present and resolvable.

3. **Visibility enforcement is strictly server-side: tampering with the frontend cannot leak post-application content.**
   - Measurement: Direct API test hitting `GET /api/public/jobs/{slugs}/interview-prep` as an anonymous user without token for a `post_application` prep — must return 403.

4. **Markdown XSS payloads are neutralized end to end.**
   - Measurement: Test posts `<script>alert(1)</script>` into `topics_md`, retrieves the persisted record, asserts no `<script>` substring; renders the public page in a headless browser, asserts no JS dialog fires.

5. **Anti-Gupy alignment is observable on the candidate side.**
   - Measurement (qualitative, pilot): for the first 10 applications post-launch on Sigma seed, candidates click the prep link in the confirmation email at >= 60% rate. Tracked via existing `data-testid` analytics.

---

## Key Entities

### `JobInterviewPrep` (new)

**Attributes:**
- `id` — BIGSERIAL primary key.
- `tenantId` — non-null FK to `Tenant`. Indexed.
- `jobId` — non-null FK to `JobPosting`. Unique-active.
- `visibility` — enum `{ PRE_APPLICATION, POST_APPLICATION, INVITED_ONLY }`. Default `POST_APPLICATION`.
- `stages` — JSONB array of `Stage` records. Validated structurally on write.
- `faq` — JSONB array of `FaqEntry` records.
- `materials` — JSONB array of `Material` records (process-level materials).
- `timeEstimateMinutes` — nullable integer 0..6000.
- `hiringManagerId` — nullable FK to `HiringManagerProfile` (spec 030).
- `publishedAt` — nullable timestamptz.
- `createdAt` / `updatedAt` / `deletedAt` — standard audit columns.

**Relationships:**
- `JobInterviewPrep` 1 → 1 `JobPosting` (1:0..1, owning side on `JobPosting.id`).
- `JobInterviewPrep` 0..N → 0..1 `HiringManagerProfile` (cross-spec dep on 030).

### `Stage` (embedded JSONB record)

**Attributes:**
- `id` — UUID generated server-side on insert.
- `name` — 1..80 chars.
- `durationMinutes` — 1..600.
- `topicsMd` — markdown, 0..8000 chars after sanitization.
- `materials` — array of `{ label, url }`, max 10.

### `FaqEntry` (embedded JSONB record)

**Attributes:**
- `id` — UUID.
- `questionMd` — markdown, 1..300 chars.
- `answerMd` — markdown, 1..4000 chars.

### `Material` (embedded JSONB record)

**Attributes:**
- `label` — 1..120 chars.
- `url` — must match `^https://` regex.

### `InterviewPrepInviteToken` (only if `invited_only` mode)

**Note:** v1 will use a self-contained signed JWT (no DB row needed), reusing Wave 22's signing infra. A DB-backed token table is deferred to v2 if invite revocation becomes a need. Documented as an explicit decision in plan.md.

---

## Dependencies

### Internal Dependencies

- **Spec 022 (Job URL hierarchy)** — provides `/jobs/{companySlug}/{jobSlug}` routing convention this spec extends with `/prep`.
- **Spec 030 (Hiring Manager Profile)** — `hiring_manager_id` references this entity. **Cross-spec dep**: if 030 has not landed by implementation time, the FK constraint is deferred to a follow-up migration; UI shows hiring-manager picker as disabled.
- **Wave 10 — Application status notification** — extends the existing email pipeline / `ApplicationNotificationListener` to inject the prep deep link.
- **Wave 22 — JWK persistence** — reuses the platform's signing key for `applicationToken` and `invite_token` JWTs.
- **Existing `JobPosting`, `JobApplication`, `Company`, `Tenant` entities.**

### External Dependencies

- **OWASP Java HTML Sanitizer** OR **jsoup Safelist** for markdown sanitization (one of these is likely already in the dep tree; plan.md confirms).
- **`react-markdown` + `rehype-sanitize` + `DOMPurify`** on the frontend (or whichever markdown stack is already used by the existing description renderer — plan.md to verify).

---

## Assumptions

1. The existing `JobPosting` entity is the right anchor (verified — `/var/opt/workspaces/interviewme/src/backend/src/main/java/com/interviewme/model/JobPosting.java`). No need to introduce a separate "Interview" or "Process" entity.
2. The existing application-confirmation email pipeline (Wave 10's `ApplicationNotificationListener` + email service) supports template extension without rewriting from scratch.
3. The platform already has a server-side markdown renderer used elsewhere (e.g., Wave 5's `parseSections()` for structured descriptions). We will identify and reuse it; if absent, plan.md provisions adding one.
4. Spec 030 (Hiring Manager Profile) will land in the same release window or shortly after. If delayed, the FK to `hiring_manager_profile` is deferred.
5. `pre_application` prep pages do **not** count toward the company's plan-tier active-job limit. The prep is metadata on an already-counted job.
6. Candidates do not need to authenticate to view a `pre_application` prep — discovery beats auth friction.

---

## Out of Scope

The following are explicitly excluded from this feature (defer to v2 or separate specs):

1. **AI-assisted stage generation** — "suggest stages from the job description." Tempting, but introduces LLM cost, prompt design, and latency. Human-authored only in v1.
2. **Per-candidate personalized prep** — the page is the same for everyone with access to it. Personalization (e.g., "highlight stages relevant to your fit gaps") is a v2.
3. **Calendaring integration** — no Google/Outlook event creation, no Calendly embed. The page is informational.
4. **Real-time collaborative editing** — last-write-wins on update with `updatedAt` optimistic locking. No CRDT.
5. **Invite-token revocation table** — v1 uses self-contained JWT with expiry. If a recruiter wants to revoke, they republish (rotates the prep `version` claim — also deferred to v2).
6. **Analytics dashboard for prep views** — page-view tracking via existing `data-testid` analytics is enough; a dedicated analytics page is v2.
7. **Multi-language prep content** — UI labels are i18n (en + pt-BR), but the prep content itself stays in whatever language the company writes it in. Auto-translation is v2.
8. **PDF export of the prep page** — out of scope; if asked, candidates print to PDF from the browser.
9. **Mobile-first design overhaul** — the page must be responsive (matches the rest of the app's MUI Theme), but no native mobile app integration.
10. **Prep templates / fork-from-other-job** — every prep starts blank. Cloning UX is v2.

---

## Security & Privacy Considerations

### Security Requirements

- **XSS**: All markdown sanitized server-side at write AND at render. See FR-11.
- **Visibility enforcement**: ALWAYS service-layer; never trust the frontend. Tested via direct API calls bypassing the UI.
- **Tokens**: `applicationToken` and `invite_token` are JWTs signed with the platform's existing key (Wave 22 infra). Expiry MUST be set; default 30 days for both. Tokens carry `tenant_id` claim cross-checked against the resolved job's tenant.
- **Cross-tenant**: Cross-tenant writes return 403. Cross-tenant reads return 403 on authenticated paths, 404 on anonymous paths (existing convention).
- **Rate limiting**: Public read endpoints inherit the existing public rate-limit policy (per IP). Out of scope for this spec to add new buckets.

### Privacy Requirements

- **Public prep pages** are SEO-indexable only when visibility = `pre_application`. `post_application` and `invited_only` pages MUST emit `<meta name="robots" content="noindex,nofollow">` and `X-Robots-Tag: noindex` HTTP header.
- **No PII in the prep page**: the schema does not allow free-text candidate-name fields. Hiring-manager info comes from `HiringManagerProfile` (a separate, opt-in spec).
- **Email link tokens** carry `app_id` and `tenant_id`; if a candidate forwards the email, the recipient sees the post-application page. This is by design for the candidate's prep convenience but documented in the email footer.

---

## Performance Expectations

- **Public read p95 < 200ms** (excluding network) — prep doc is small JSON, single-row query, indexed by `job_id`.
- **Admin save p95 < 400ms** — markdown sanitization is the slowest step; benchmark required.
- **Storage**: max ~50KB per prep row (8KB topics × ~6 stages + FAQ + materials). 10K jobs → ~500MB. Negligible.

---

## Error Handling

### Error Scenarios

**ERROR-1: Cross-tenant write attempt**
- **User Experience:** Toast: "You can't edit this job's interview prep — it belongs to another organization."
- **Recovery Path:** Frontend should never let this happen; if it does, redirect to dashboard.

**ERROR-2: Markdown contains a script tag**
- **User Experience:** Form saves successfully (sanitizer silently strips). On preview, the script content does not render. No user-facing error — sanitization is silent and total.
- **Recovery Path:** Optional v2: surface a "we removed some unsafe HTML" toast.

**ERROR-3: Publish with empty stages**
- **User Experience:** Form-level error: "Add at least one stage before publishing."
- **Recovery Path:** User adds a stage, clicks Publish again.

**ERROR-4: Application token expired (post_application visibility)**
- **User Experience:** Friendly page: "Your prep link has expired. If you're still in process, ask the recruiter for a new link, or sign in to your account."
- **Recovery Path:** "Sign in" CTA, or "Contact recruiter" mailto fallback.

**ERROR-5: Hiring manager picker shows a profile from a different tenant (cross-tenant FK leak attempt)**
- **User Experience:** API returns 400, form shows: "That hiring manager profile is not available."
- **Recovery Path:** Pick a profile from the current tenant.

---

## Testing Scope

### Test Categories

**Functional Testing:**
- Service-layer visibility rules (one test per visibility × auth state combo).
- Markdown sanitization edge cases (script tags, `javascript:` URLs, mixed-case `<ScRiPt>`, nested `<a>`).
- Token validation (valid, expired, wrong-tenant, wrong-app).
- Tenant filter applied on every repository query.
- Email pipeline includes the prep block when conditions met; omits otherwise.

**User Acceptance Testing:**
- Sigma seed company creates a prep page with 4 stages, publishes `post_application`. Walkthrough.
- Candidate applies via Wave 9 `fit-from-profile`, receives email with link, clicks, sees prep. Walkthrough.
- Anonymous candidate browses to a `pre_application` prep, decides to apply.

**Edge Case Testing:**
- Job soft-deleted while prep exists → public 404.
- Visibility flipped from `pre_application` to `post_application` after publish → cache busts within 5 min.
- 20 stages, max-length markdown each → editor remains usable, save < 1s.

**E2E Test (Playwright, in `e2e/` project):**

```
File: e2e/src/tests/interview-prep/interview-prep.spec.ts (new)

1. Login as Sigma COMPANY_ADMIN.
2. Navigate to job senior-fullstack-typescript-sigma edit page.
3. Click "Interview Prep" tab.
4. Add 3 stages (HR Screen / 30min, System Design / 60min, Final / 45min).
5. Add 2 FAQ entries.
6. Set visibility = "post_application".
7. Click Publish; assert published_at toast.
8. Logout.
9. As anonymous, GET /jobs/sigma/senior-fullstack-typescript-sigma/prep → expect 403 page.
10. Apply to the job via the public chat widget (use uniqueEmail()).
11. Intercept outgoing email (DEV mailcatcher or API hook); assert link contains
    /jobs/sigma/senior-fullstack-typescript-sigma/prep?applicationToken=...
12. Visit the link; expect 200 and the 3 stages visible.
13. Click "Apply now" CTA on prep page → confirms idempotent dedup (Wave 3 behavior).
```

---

## Clarifications Needed

[NEEDS CLARIFICATION] — Should `invited_only` use a DB-backed token (revocable) OR signed JWT (stateless, non-revocable until expiry)? **Recommended default**: JWT in v1, DB-backed in v2 if a customer asks for revocation. Documented in plan.md.

---

## Notes

- This spec is the candidate-experience counterpart to the company-side **Lead Inbox** (Waves 7–8). Together they form the "two-way transparency" pillar: company sees ranked leads + transcript; candidate sees stages + topics + interviewers.
- The strategy doc (`Section 4.5 Pricing`) places async prep on the **Growth tier ($699/mo)**. v1 ships the feature available to all paid tenants; tier-gating is a later wave (Wave 30+ pricing enforcement).
- Anti-Gupy framing should appear in marketing copy: "Your candidates won't be left in silence." Strategy Section 4.1 errors #3 and #8 are the explicit pain points.
- Cross-spec dep on **030 (Hiring Manager Profile)**: the FK is the only hard touchpoint. If 030 is delayed, ship without the FK constraint and add it in a follow-up migration. Do not block on 030.

---

## Revision History

| Version | Date       | Changes               | Author        |
|---------|------------|-----------------------|---------------|
| 1.0.0   | 2026-05-06 | Initial specification | Spec author   |
