# Implementation Plan: C3 — Async Interview Prep page

**Feature ID:** 028-async-interview-prep
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Executive Summary

Add a per-job async interview-prep document authored by `COMPANY_ADMIN`, rendered as a public route at `/jobs/{companySlug}/{jobSlug}/prep` with three visibility modes. The implementation is a single new aggregate (`JobInterviewPrep`) attached 1:0..1 to the existing `JobPosting`, a new admin editor in the existing job-edit UI, a new public viewer page, and a hook into the existing application-confirmation email pipeline (Wave 10) to deep-link the prep document for `post_application` visibility.

The visibility enforcement lives entirely in the service layer; the frontend is allowed to be pessimistic (hide things) but is never trusted (the API is the boundary). Markdown content is sanitized server-side at write and render. The 1:1 cardinality with `JobPosting` keeps the data model trivially simple — no separate "process" or "interview" entity needed.

**Key Deliverables:**
- New backend domain package `com.interviewme.interviewprep` (entity, repo, service, controller, DTOs).
- One Liquibase migration creating `job_interview_prep` table with indexes and `<rollback>`.
- New admin editor UI under the existing job-edit flow ("Interview Prep" tab).
- New public viewer page `InterviewPrepPage.tsx`.
- Banner / cross-link injected into existing `PublicJobPage`.
- Email-template extension hooked into `ApplicationNotificationListener` (Wave 10).
- i18n keys added in `en.json` and `pt-BR.json` under namespace `interviewPrep`.
- E2E test in `e2e/src/tests/interview-prep/`.

**Timeline:** 5–6 working days for one full-stack engineer.
**Complexity:** Medium.

---

## Constitution Check

### Applicable Principles Validation

**Principle 1: Simplicity First** — PASSED.
- Single new aggregate, one new table, JSONB for stages/faq/materials avoids a 4-table schema explosion. No new auth flow.

**Principle 2: Containerization as First-Class Citizen** — PASSED.
- No new infrastructure dependencies. Sanitizer library bundles into the existing JAR. No new Docker services.

**Principle 3: Modern Java Standards** — PASSED.
- DTOs as Java records (Java 25). Use `Optional<HiringManagerProfile>` returns. Pattern-matching switch over `Visibility` enum.

**Principle 4: Data Sovereignty and Multi-Tenant Isolation** — PASSED.
- `tenant_id` non-null on `job_interview_prep`. Hibernate `@Filter(name = "tenantFilter", ...)` on the entity. Service-layer cross-tenant assertions. Indexed.

**Principle 5: AI Integration and LLM Management** — N/A.
- No LLM in v1. All content is human-authored markdown.

**Principle 6: Observability and Debugging** — PASSED.
- `@Slf4j` on service. Log key decisions: publish, unpublish, visibility-rejection (anonymized — no candidate email in logs). Metric counters for prep views per visibility mode.

**Principle 7: Security, Privacy, and Credential Management** — PASSED.
- Markdown sanitization at write + render (defense in depth). JWT tokens for `applicationToken` and `invite_token` reuse Wave 22 signing infra. `noindex` headers on non-public visibility modes.

**Principle 8: Multi-Tenant Architecture** — PASSED.
- All queries filter by `tenant_id`. Cross-tenant FK validation on `hiring_manager_id` write.

**Principle 9: Freemium / Coin-based Monetization** — N/A.
- No coin gating in v1. Tier-gating to Growth plan ($699) is a later wave.

**Principle 10: Full-Stack Modularity and Separation of Concerns** — PASSED.
- New backend domain package. Service ≤ 500 lines (split into `InterviewPrepService` + `InterviewPrepVisibilityService` if it grows). Frontend page ≤ 300 lines; markdown editor extracted.

**Principle 11: Database Schema Evolution** — PASSED.
- Single Liquibase changeset, timestamp-named, declarative XML, `<rollback>` included.

**Principle 12: Async Job Processing and Background Tasks** — PASSED.
- Email send already happens via existing pipeline. No new async jobs needed.

**Principle 13: LinkedIn Compliance** — N/A.

**Principle 14: Event-Driven Architecture** — PASSED.
- New `InterviewPrepPublishedEvent(tenantId, jobId, prepId, visibility, publishedAt)`. Listener hooks the email-template extension. Event is immutable (Java record).

### Overall Constitution Compliance: PASSED

---

## Technical Architecture

### Component Diagram

```
┌─────────────────────────────────────────────────────────────────┐
│  User's Browser (React SPA, subpath /interviewme-app/)          │
│                                                                  │
│  ┌──────────────────────────┐    ┌────────────────────────────┐ │
│  │ InterviewPrepEditor.tsx  │    │ InterviewPrepPage.tsx      │ │
│  │  (admin tab)             │    │  (public viewer)           │ │
│  │  - StagesEditor          │    │  - StagesView              │ │
│  │  - FaqEditor             │    │  - FaqView                 │ │
│  │  - MarkdownEditor        │    │  - HiringManagerCard (030) │ │
│  │  - VisibilitySelector    │    │  - 403/401 friendly states │ │
│  └──────────┬───────────────┘    └────────────┬───────────────┘ │
└─────────────┼──────────────────────────────────┼─────────────────┘
              │ /api/v1/jobs/{jobId}/interview-prep      │
              │                                          │ /api/public/jobs/{cSlug}/{jSlug}/interview-prep
              ▼                                          ▼
┌─────────────────────────────────────────────────────────────────┐
│  Spring Boot Backend                                             │
│                                                                  │
│  ┌────────────────────────┐    ┌────────────────────────────┐  │
│  │ InterviewPrepController│    │ PublicInterviewPrepCtrl    │  │
│  │  (auth: COMPANY_ADMIN) │    │  (anonymous + token paths) │  │
│  └──────────┬─────────────┘    └────────────┬───────────────┘  │
│             │                                 │                  │
│             ▼                                 ▼                  │
│  ┌──────────────────────────────────────────────────────────┐  │
│  │ InterviewPrepService                                      │  │
│  │  - create/update/publish/unpublish                       │  │
│  │  - findForAdmin(jobId)                                   │  │
│  │  - findForPublic(companySlug, jobSlug, ctx)              │  │
│  │  - delegates to InterviewPrepVisibilityService           │  │
│  └──────────┬─────────────────────┬─────────────────────────┘  │
│             │                     │                              │
│             ▼                     ▼                              │
│  ┌─────────────────────┐  ┌───────────────────────────────┐    │
│  │ MarkdownSanitizer   │  │ InterviewPrepVisibilityService│    │
│  │ (OWASP/jsoup)       │  │  - allowsRead(prep, ctx)      │    │
│  └─────────────────────┘  │  - validateApplicationToken() │    │
│                            │  - validateInviteToken()      │    │
│                            └───────────────────────────────┘    │
│                                                                  │
│  ┌──────────────────────────────────────────────────────────┐  │
│  │ InterviewPrepRepository (Spring Data JPA)                │  │
│  │  - findByJobIdAndDeletedAtIsNull                         │  │
│  │  - tenant filter applied via Hibernate @Filter           │  │
│  └──────────────────────────────────────────────────────────┘  │
│                                                                  │
│  Event listeners:                                                │
│  - ApplicationNotificationListener (existing, Wave 10)           │
│       extended to inject prep deep-link block when applicable    │
│  - InterviewPrepPublishedEventListener (new, optional metrics)   │
└─────────────────────────────────────────────────────────────────┘
                                │
                                ▼
                      ┌──────────────────────┐
                      │  PostgreSQL          │
                      │  job_interview_prep  │
                      └──────────────────────┘
```

### Request Flow: Candidate views post_application prep via email link

```
1. Candidate clicks email link:
   GET /interviewme-app/jobs/sigma/senior-fullstack-typescript-sigma/prep?applicationToken=eyJ...

2. React Router resolves to InterviewPrepPage. useEffect fires:
   GET /api/public/jobs/sigma/senior-fullstack-typescript-sigma/interview-prep?applicationToken=eyJ...

3. PublicInterviewPrepController:
   a. Resolve (companySlug, jobSlug) → JobPosting (tenant T1).
   b. Load JobInterviewPrep by job_id, ensuring tenant T1.
   c. Delegate to InterviewPrepVisibilityService.allowsRead(prep, requestCtx).

4. InterviewPrepVisibilityService:
   a. visibility == POST_APPLICATION.
   b. requestCtx has applicationToken. Validate JWT signature (Wave 22 keys).
   c. Decode claims: app_id=42, tenant_id=T1, exp in future. ✓
   d. Cross-check JobApplication 42 belongs to job_id and tenant T1. ✓
   e. Return allowed.

5. InterviewPrepService:
   a. Re-sanitize markdown fields (defense in depth).
   b. Map to InterviewPrepPublicDto.
   c. Return 200.

6. React renders. emit X-Robots-Tag: noindex header (visibility != PRE_APPLICATION).
```

---

## Technology Stack

### Core Framework

- **Spring Boot 4.x**, Java 25 (existing).
- **PostgreSQL 18** with JSONB (existing).
- **Liquibase 4.25.0+** (existing).
- **Hibernate** with `JsonBinaryType` (already used by `JobPosting`).

### New Dependencies

```kotlin
dependencies {
    // Markdown sanitization (verify if already present; fall back to OWASP)
    implementation("com.googlecode.owasp-java-html-sanitizer:owasp-java-html-sanitizer:20240325.1")

    // Markdown -> HTML rendering (server-side, used by sanitizer pipeline if needed)
    // CommonMark is the maintained, standard-compliant choice.
    implementation("org.commonmark:commonmark:0.22.0")
}
```

If the codebase already uses jsoup (likely, for description scraping), prefer `org.jsoup.safety.Safelist` and skip OWASP. Verify in Phase 0.

**Frontend:**
- `react-markdown` + `rehype-sanitize` (or existing markdown stack used by `parseSections()` from Wave 5). Verify in Phase 0.
- No new MUI components required.

### Frontend Technologies

**New TypeScript Modules:**
- `frontend/src/api/interviewPrepApi.ts` — typed REST client.
- `frontend/src/pages/admin/InterviewPrepEditorPage.tsx` — admin editor (≤ 300 lines).
- `frontend/src/pages/public/InterviewPrepPage.tsx` — public viewer (≤ 300 lines).
- `frontend/src/components/interview-prep/StagesEditor.tsx` — sub-component.
- `frontend/src/components/interview-prep/FaqEditor.tsx` — sub-component.
- `frontend/src/components/interview-prep/InterviewPrepBanner.tsx` — banner injected into PublicJobPage.

**Updated Modules:**
- `frontend/src/pages/admin/JobPostingFormPage.tsx` — add new "Interview Prep" tab.
- `frontend/src/pages/public/PublicJobPage.tsx` — render `InterviewPrepBanner` when prep exists.
- `frontend/src/locales/en/interviewPrep.json` — new namespace.
- `frontend/src/locales/pt-BR/interviewPrep.json` — new namespace.

### External Services/Tools

- **No new external services.**
- Email pipeline reuses existing infra (Wave 10's `ApplicationNotificationListener` and template engine).

---

## Service Decomposition

### Backend Services (Java, package `com.interviewme.interviewprep`)

**`InterviewPrepService`** — main orchestrator.
- Line count estimate: ~350.
- Dependencies: `InterviewPrepRepository`, `JobPostingRepository`, `MarkdownSanitizer`, `InterviewPrepVisibilityService`, `ApplicationEventPublisher`.
- Public methods: `create(jobId, dto)`, `update(jobId, dto)`, `publish(jobId)`, `unpublish(jobId)`, `findForAdmin(jobId)`, `findForPublic(companySlug, jobSlug, ctx)`, `softDelete(jobId)`.
- Apply `@Transactional` on writes, `@Transactional(readOnly = true)` on reads.

**`InterviewPrepVisibilityService`** — pure visibility logic.
- Line count estimate: ~150.
- Dependencies: `JwtDecoder` (Wave 22), `JobApplicationRepository`.
- Public methods: `allowsRead(prep, ctx) → Decision`, `validateApplicationToken(token, jobId) → Optional<Long>` (returns appId), `validateInviteToken(token, prepId) → boolean`.
- `Decision` is a sealed type (Java 25): `Allowed | DeniedAuthRequired | DeniedNoApplication | DeniedTokenExpired | DeniedTokenInvalid`.

**`MarkdownSanitizer`** — thin wrapper around chosen lib.
- Line count estimate: ~80.
- Public methods: `sanitize(rawMarkdown) → String`.
- Strips: `<script>`, `<iframe>`, `<style>`, `on*` event attrs, `javascript:`/`data:` URLs.

**`InterviewPrepPublishedEventListener`** — optional, for metrics + extends application-confirmation email.
- Line count estimate: ~60.
- Hooks `ApplicationCreatedEvent` (existing): when a `JobApplication` is created and the job has a published `post_application` prep, generate the `applicationToken` JWT and inject it into the email model.

### Backend Controllers

**`InterviewPrepController`** (auth required, `COMPANY_ADMIN`).
- Routes:
  - `POST /api/v1/jobs/{jobId}/interview-prep` → 201
  - `PUT  /api/v1/jobs/{jobId}/interview-prep` → 200
  - `GET  /api/v1/jobs/{jobId}/interview-prep` → 200 (admin view, includes draft state)
  - `POST /api/v1/jobs/{jobId}/interview-prep/publish` → 200
  - `DELETE /api/v1/jobs/{jobId}/interview-prep/publish` → 200 (unpublish)
  - `DELETE /api/v1/jobs/{jobId}/interview-prep` → 204 (soft delete)
- Line count estimate: ~150.

**`PublicInterviewPrepController`** (no auth required for `pre_application`; token-aware for others).
- Route: `GET /api/public/jobs/{companySlug}/{jobSlug}/interview-prep` → 200/401/403.
- Optional query params: `applicationToken`, `inviteToken`.
- Adds response header `X-Robots-Tag: noindex` when `visibility != PRE_APPLICATION`.
- Line count estimate: ~80.

### Frontend Modules

See "Frontend Technologies" above. Key constraints:
- Each page ≤ 300 lines (Constitution Principle 10).
- Each component ≤ 200 lines.
- React Query for all server state.
- TypeScript strict mode.
- All internal URLs prefixed with `import.meta.env.BASE_URL`.

---

## Implementation Phases

### Phase 0: Discovery & Verification (~0.5 day)

**Tasks:**
1. Verify which markdown sanitizer is already in the dep tree (jsoup vs OWASP). Decide.
2. Verify the existing email pipeline structure (`ApplicationNotificationListener`, template engine, where to inject new content).
3. Verify if a markdown rendering component exists on the frontend (`parseSections()` from Wave 5 was sectional, not full markdown — likely need to add `react-markdown`).
4. Confirm the route shape `/jobs/{companySlug}/{jobSlug}` is the spec-022 convention; confirm `/prep` suffix is free.
5. Check if `HiringManagerProfile` (spec 030) has shipped; if not, plan FK deferral.

**Deliverables:**
- Updated dependency list in this plan.
- Confirmed integration points in email pipeline.

**Validation:**
- [ ] Dep choice committed in plan.md (this file).
- [ ] No surprises ahead of Phase 1.

---

### Phase 1: Backend — Schema, Entity, Repository (~1 day)

**Tasks:**
1. Create Liquibase migration `yyyyMMddHHmmss-job-interview-prep.xml`:
   - Create `job_interview_prep` table with all columns from REQ-DATA-1.
   - Index `idx_job_interview_prep_tenant_id` on `(tenant_id)`.
   - Unique partial index `uq_job_interview_prep_job_active` on `(job_id) WHERE deleted_at IS NULL`.
   - Index `idx_job_interview_prep_published` on `(tenant_id, published_at)`.
   - FK to `job_posting(id) ON DELETE CASCADE`.
   - FK to `tenant(id)`.
   - `<rollback><dropTable tableName="job_interview_prep"/></rollback>`.
2. Add include to `db.changelog-master.yaml`.
3. Create JPA entity `JobInterviewPrep.java` with `@Filter(name = "tenantFilter", ...)`.
4. Create enum `InterviewPrepVisibility { PRE_APPLICATION, POST_APPLICATION, INVITED_ONLY }`.
5. Create JSONB-backed embedded records: `Stage`, `FaqEntry`, `Material` (use `@Type(JsonBinaryType.class)` like `JobPosting.requiredSkills`).
6. Create `InterviewPrepRepository extends JpaRepository<JobInterviewPrep, Long>` with method `Optional<JobInterviewPrep> findByJobIdAndDeletedAtIsNull(Long jobId)`.

**Deliverables:**
- Migration file + master include.
- Entity + enum + embedded record types.
- Repository interface.

**Validation:**
- [ ] `./gradlew :sboot:bootRun` boots without errors on a fresh DEV DB.
- [ ] Manual `\d job_interview_prep` in psql shows the expected columns and indexes.

---

### Phase 2: Backend — Service Layer + DTOs (~1.5 days)

**Tasks:**
1. Create DTOs (Java 25 records):
   - `StageDto(String id, String name, int durationMinutes, String topicsMd, List<MaterialDto> materials)`
   - `FaqEntryDto(String id, String questionMd, String answerMd)`
   - `MaterialDto(String label, String url)`
   - `InterviewPrepWriteDto(String visibility, List<StageDto> stages, List<FaqEntryDto> faq, List<MaterialDto> materials, Integer timeEstimateMinutes, Long hiringManagerId)`
   - `InterviewPrepAdminReadDto` (includes `publishedAt`, `createdAt`, `updatedAt`).
   - `InterviewPrepPublicReadDto` (omits `tenantId`, includes only sanitized rendered HTML if we render server-side; otherwise raw sanitized markdown).
2. Create `MarkdownSanitizer` wrapping chosen library.
3. Create `InterviewPrepVisibilityService` with sealed `Decision` type.
4. Create `InterviewPrepService` with all CRUD + publish + visibility-routed read.
5. Define `InterviewPrepPublishedEvent` record.
6. Validation:
   - Use `jakarta.validation` annotations on DTOs.
   - Cross-tenant `hiring_manager_id` validated in service: `if (hm.tenantId != currentTenantId) throw new BadRequestException(...)`.
7. Markdown sanitization at write: every `topicsMd`, `questionMd`, `answerMd` passes through `MarkdownSanitizer.sanitize()` before persistence.

**Deliverables:**
- Service classes + DTOs.
- Event class.

**Validation:**
- [ ] Unit tests for `MarkdownSanitizer` (script tag, javascript: URL, mixed-case, valid markdown survives).
- [ ] Unit tests for `InterviewPrepVisibilityService.Decision` table (visibility × auth state matrix).

---

### Phase 3: Backend — Controllers + Public Read (~1 day)

**Tasks:**
1. Create `InterviewPrepController` with all admin routes from "Service Decomposition" above.
2. Create `PublicInterviewPrepController` for the public read.
3. Token-handling in public controller: extract `applicationToken` / `inviteToken` from query params, pass to `InterviewPrepVisibilityService`.
4. Add response header `X-Robots-Tag: noindex` for `visibility != PRE_APPLICATION`.
5. Apply `@Transactional(readOnly = true)` and `@Transactional` on the methods.
6. Spring Security: `COMPANY_ADMIN` required for write paths. Public path is `permitAll()` but token validation is in service.
7. Add to existing `OpenAPI` spec metadata.

**Deliverables:**
- Two controllers, fully wired.

**Validation:**
- [ ] Curl walkthrough on DEV: create, update, publish, public GET in each visibility mode.
- [ ] Cross-tenant attempt returns 403.

---

### Phase 4: Backend — Email Pipeline Integration (~0.5 day)

**Tasks:**
1. Locate the existing `ApplicationNotificationListener` and email template (Wave 10).
2. Add a method on `InterviewPrepService`: `Optional<String> buildEmailBlock(applicationId)` returning a rendered HTML block with the deep link OR `Optional.empty()` if no published `post_application` prep.
3. Generate `applicationToken` JWT using Wave 22 `JwkRotationScheduler`'s active key. Claims: `app_id`, `job_id`, `tenant_id`, `exp` (default 30 days).
4. Inject the block into the existing email template (likely Thymeleaf or Mustache — confirm in Phase 0).

**Deliverables:**
- Updated email template.
- New helper on `InterviewPrepService`.

**Validation:**
- [ ] Apply to a Sigma seed job with published prep; intercept outgoing email on DEV; assert link present, decodable, not expired.

---

### Phase 5: Frontend — Admin Editor (~1.5 days)

**Tasks:**
1. Add "Interview Prep" tab to `JobPostingFormPage.tsx` (existing) — only for jobs in non-draft state.
2. Create `InterviewPrepEditorPage.tsx`:
   - Visibility radio group with explanatory copy.
   - `StagesEditor` (add/remove/reorder via up/down arrows).
   - `FaqEditor`.
   - Top-level materials editor.
   - Time estimate field (auto-computed display + manual override).
   - Hiring manager picker (autocomplete of `HiringManagerProfile`s in current tenant; disabled if spec 030 not yet shipped).
   - Save Draft / Publish / Unpublish / Delete buttons.
3. Create `interviewPrepApi.ts`:
   - `createPrep(jobId, dto)`, `updatePrep(jobId, dto)`, `publishPrep(jobId)`, `unpublishPrep(jobId)`, `getPrepForAdmin(jobId)`, `softDeletePrep(jobId)`.
   - All URLs use `${import.meta.env.BASE_URL}api/v1/...`.
4. Use React Query mutations + invalidations.
5. Use existing toast (`useToast` hook from Wave 30.1) for success/error feedback.

**Deliverables:**
- Editor UI + API client.

**Validation:**
- [ ] Create a prep on DEV via UI; verify DB row.
- [ ] Publish; verify `published_at` set; toast appears.
- [ ] All buttons have `data-testid="interview-prep-{action}"`.

---

### Phase 6: Frontend — Public Viewer + Banner (~1 day)

**Tasks:**
1. Create `InterviewPrepPage.tsx` rendered at route `/jobs/:companySlug/:jobSlug/prep` (subpath-aware via React Router `basename`).
2. Use `react-markdown` + `rehype-sanitize` to render markdown content (defense in depth on top of server-side sanitization).
3. Friendly 403/401 states (not raw error JSONs).
4. Apply CTA on the page (links back to `/jobs/{slugs}` apply flow).
5. Add `InterviewPrepBanner` to `PublicJobPage.tsx`:
   - Renders only if prep exists and is reachable for the current viewer.
   - Copy switches between "See the interview process →" (pre-application) and "Your interview prep is ready →" (post-application).
6. Add public API client method `getPrepPublic(companySlug, jobSlug, tokenOpts)`.
7. Read `applicationToken` from `useSearchParams`, pass to API.

**Deliverables:**
- Public viewer page + banner integration.

**Validation:**
- [ ] Anonymous browse to a `pre_application` prep on DEV → renders.
- [ ] Anonymous browse without token to `post_application` prep → friendly 403 page.
- [ ] Same URL with `?applicationToken=...` → renders.

---

### Phase 7: i18n + Subpath Polish (~0.5 day)

**Tasks:**
1. Create `frontend/src/locales/en/interviewPrep.json` and `frontend/src/locales/pt-BR/interviewPrep.json`.
2. Keys (minimum):
   - `interviewPrep.editor.tabLabel`
   - `interviewPrep.editor.visibility.preApplication.label` / `.description`
   - `interviewPrep.editor.visibility.postApplication.label` / `.description`
   - `interviewPrep.editor.visibility.invitedOnly.label` / `.description`
   - `interviewPrep.editor.stage.add` / `.remove` / `.duration`
   - `interviewPrep.editor.faq.add` / `.remove`
   - `interviewPrep.editor.publish` / `.unpublish` / `.saveDraft`
   - `interviewPrep.editor.errors.emptyStages` / `.crossTenantHm`
   - `interviewPrep.publicJobBanner.cta.preApplication` / `.postApplication`
   - `interviewPrep.publicPage.deniedNoApplication.title` / `.body` / `.applyCta`
   - `interviewPrep.publicPage.deniedTokenExpired.title` / `.body`
   - `interviewPrep.publicPage.heading` / `.totalTime` / `.materialsHeading` / `.faqHeading`
   - `interviewPrep.email.block.heading` / `.cta` / `.disclaimerForwarded`
3. Verify all paths in code use `import.meta.env.BASE_URL`.

**Deliverables:**
- Two locale files, complete parity.

**Validation:**
- [ ] Toggle language to pt-BR on DEV; all labels translate.

---

### Phase 8: Testing (~1 day)

**Tasks:**
1. Backend unit tests:
   - `MarkdownSanitizerTest` — script tags, javascript: URLs, mixed-case, valid markdown survives.
   - `InterviewPrepVisibilityServiceTest` — full matrix (3 visibilities × 4 auth states).
   - `InterviewPrepServiceTest` — create/update/publish lifecycle, cross-tenant rejection, empty-stages rejection on publish.
2. Backend integration tests:
   - `InterviewPrepControllerIT` — happy path + 403 cross-tenant.
   - `PublicInterviewPrepControllerIT` — `pre_application` anonymous OK, `post_application` anonymous denied, with valid token OK.
3. E2E (Playwright, in `e2e/`):
   - File: `e2e/src/tests/interview-prep/interview-prep.spec.ts`.
   - Scenario: company creates + publishes prep `post_application`, candidate applies, candidate receives email link, candidate views prep.
   - Use `uniqueEmail()` for isolation.
   - Page Object: `InterviewPrepEditorPO`, `InterviewPrepPublicPO`.

**Deliverables:**
- Unit + integration + E2E suites passing.

**Validation:**
- [ ] `./gradlew test` green for new suite.
- [ ] `cd e2e && npx playwright test interview-prep` green against DEV.

---

### Phase 9: Deploy + Verify (~0.5 day)

**Tasks:**
1. Bump versions (`gradle.properties` + `frontend/package.json`) — likely MINOR (`X.Y+1.0`).
2. `cd src && bash buildImage.sh`.
3. `cd src/others/docker && docker compose up -d` (DEV).
4. Smoke-test on DEV: Sigma seed job — create prep, publish, apply as anonymous, click email link.
5. Commit + push.
6. Ask permission to deploy PROD per workspace policy.

**Deliverables:**
- DEV deployed + verified.
- PROD pending approval.

**Validation:**
- [ ] All Phase 8 tests pass against DEV.
- [ ] Manual happy path smoke-tested on DEV.

---

## Data Model Implementation

### Database Schema

```sql
-- Liquibase XML equivalent; this SQL is for reference only.
CREATE TABLE job_interview_prep (
    id                    BIGSERIAL PRIMARY KEY,
    tenant_id             BIGINT NOT NULL REFERENCES tenant(id),
    job_id                BIGINT NOT NULL REFERENCES job_posting(id) ON DELETE CASCADE,
    visibility            VARCHAR(32) NOT NULL DEFAULT 'POST_APPLICATION',
    stages                JSONB NOT NULL DEFAULT '[]'::jsonb,
    faq                   JSONB NOT NULL DEFAULT '[]'::jsonb,
    materials             JSONB NOT NULL DEFAULT '[]'::jsonb,
    time_estimate_minutes INT,
    hiring_manager_id     BIGINT,  -- FK added when spec 030 lands
    published_at          TIMESTAMPTZ,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at            TIMESTAMPTZ
);

CREATE INDEX idx_job_interview_prep_tenant_id ON job_interview_prep(tenant_id);
CREATE UNIQUE INDEX uq_job_interview_prep_job_active
    ON job_interview_prep(job_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_job_interview_prep_published
    ON job_interview_prep(tenant_id, published_at) WHERE published_at IS NOT NULL;
```

### Java Entities

```java
// JobInterviewPrep.java (sketch — not implementation)
@Entity
@Table(name = "job_interview_prep")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class JobInterviewPrep {
    @Id @GeneratedValue Long id;
    @Column(name="tenant_id") Long tenantId;
    @Column(name="job_id") Long jobId;
    @Enumerated(EnumType.STRING) InterviewPrepVisibility visibility;
    @Type(JsonBinaryType.class) @Column(columnDefinition="jsonb") List<Stage> stages;
    @Type(JsonBinaryType.class) @Column(columnDefinition="jsonb") List<FaqEntry> faq;
    @Type(JsonBinaryType.class) @Column(columnDefinition="jsonb") List<Material> materials;
    Integer timeEstimateMinutes;
    Long hiringManagerId;
    OffsetDateTime publishedAt;
    OffsetDateTime createdAt;
    OffsetDateTime updatedAt;
    OffsetDateTime deletedAt;
}
```

### DTOs

See "Phase 2 — Service Layer + DTOs" above.

---

## API Implementation

### New Endpoints

| Method | Path                                                                | Description                                              | Auth Required          | Request Body              | Response                          |
|--------|---------------------------------------------------------------------|----------------------------------------------------------|------------------------|---------------------------|-----------------------------------|
| POST   | `/api/v1/jobs/{jobId}/interview-prep`                               | Create draft                                             | COMPANY_ADMIN          | `InterviewPrepWriteDto`   | `InterviewPrepAdminReadDto` (201) |
| PUT    | `/api/v1/jobs/{jobId}/interview-prep`                               | Update draft                                             | COMPANY_ADMIN          | `InterviewPrepWriteDto`   | `InterviewPrepAdminReadDto`       |
| GET    | `/api/v1/jobs/{jobId}/interview-prep`                               | Admin read (includes draft)                              | COMPANY_ADMIN          | —                         | `InterviewPrepAdminReadDto`       |
| POST   | `/api/v1/jobs/{jobId}/interview-prep/publish`                       | Publish                                                  | COMPANY_ADMIN          | —                         | `InterviewPrepAdminReadDto`       |
| DELETE | `/api/v1/jobs/{jobId}/interview-prep/publish`                       | Unpublish                                                | COMPANY_ADMIN          | —                         | `InterviewPrepAdminReadDto`       |
| DELETE | `/api/v1/jobs/{jobId}/interview-prep`                               | Soft delete                                              | COMPANY_ADMIN          | —                         | 204                               |
| GET    | `/api/public/jobs/{companySlug}/{jobSlug}/interview-prep`           | Public read (visibility-aware)                           | None (token-aware)     | —                         | `InterviewPrepPublicReadDto`      |

### Updated Endpoints

- **None** (the application-confirmation email body is templated; the change is in the template + listener, not in any endpoint).

---

## Security Implementation

### Authentication/Authorization Changes

- New routes added to existing Spring Security chain.
- `/api/v1/jobs/*/interview-prep/**` requires `COMPANY_ADMIN` role.
- `/api/public/jobs/*/*/interview-prep` is `permitAll()` (visibility enforced in service).

### Data Protection Measures

- **Markdown sanitization**: server-side at write AND at render. See `MarkdownSanitizer`.
- **Token signing**: `applicationToken` and `invite_token` JWTs use Wave 22's existing key infra (`JwkRotationScheduler`, AES-256-GCM at rest, quarterly rotation).
- **No PII in logs**: log `prepId`, `jobId`, `tenantId`. Never log markdown content. Never log token payloads.
- **noindex headers**: `X-Robots-Tag: noindex` and `<meta name="robots" content="noindex,nofollow">` for non-`PRE_APPLICATION` visibility.

### Security Testing

- [ ] Cross-tenant write returns 403 (integration test).
- [ ] Cross-tenant read returns 403/404 per convention (integration test).
- [ ] XSS payload neutralized end-to-end (integration + headless E2E).
- [ ] Expired `applicationToken` returns 401 (unit test on `InterviewPrepVisibilityService`).
- [ ] Wrong-tenant `applicationToken` returns 403 (unit + integration).

---

## Performance Targets

| Metric                                  | Target  | Measurement Method                              |
|-----------------------------------------|---------|-------------------------------------------------|
| Public GET p95 (warm, no token)         | <200ms  | Apache Bench / k6 against DEV                   |
| Public GET p95 (with token validation)  | <250ms  | Same                                            |
| Admin POST/PUT p95                      | <400ms  | Same                                            |
| Sanitization cost per stage (8KB md)    | <20ms   | Benchmark in `MarkdownSanitizerTest`            |
| Email send latency overhead (new block) | <50ms   | Compare email pipeline timing pre/post change   |

---

## Testing Strategy

### Test Pyramid

```
                    E2E (~1 test, ~10%)
                   /                   \
              Integration (~5 tests, ~30%)
             /                            \
        Unit (~12 tests, ~60%)
```

### Test Coverage Breakdown

**Unit Tests:**
- `MarkdownSanitizer`: ~6 cases.
- `InterviewPrepVisibilityService`: ~12 cases (matrix).
- `InterviewPrepService`: ~8 cases (create, update, publish, empty stages reject, cross-tenant HM reject, soft delete, double-create reject, unpublish).
- DTO validation: ~5 cases.

**Integration Tests:**
- `InterviewPrepControllerIT`: 3 cases.
- `PublicInterviewPrepControllerIT`: 4 cases (visibility matrix).
- `EmailPipelineWithPrepIT`: 1 case (apply triggers email with link).

**E2E (Playwright):**
- `interview-prep.spec.ts`: end-to-end Sigma walkthrough.

**Target Coverage:** ≥85% for the new package.

---

## Deployment Strategy

### Local Development

```bash
cd src
./gradlew :sboot:bootRun  # starts on port 8080 with embedded frontend
# OR
cd frontend && npm run dev  # Vite dev server with proxy
```

### Docker Deployment

```bash
# DEV
cd src && bash buildImage.sh
cd src/others/docker && docker compose up -d

# PROD (after approval)
cd src && docker compose up -d
```

### Environment Variables

No new env vars. Token signing reuses `OAUTH2_JWK_MASTER_KEY_B64` from Wave 22.

---

## Risk Assessment

| Risk                                                                   | Probability | Impact | Mitigation                                                                                              |
|------------------------------------------------------------------------|-------------|--------|---------------------------------------------------------------------------------------------------------|
| Spec 030 (Hiring Manager Profile) not yet shipped                      | Medium      | Low    | Ship column without FK; add FK in follow-up migration. UI shows picker disabled.                        |
| Markdown sanitizer false-positives strip valid content                 | Low         | Medium | Use a maintained library (OWASP/jsoup), test fixtures cover common markdown.                            |
| `applicationToken` JWT key rotation invalidates active links           | Low         | Medium | Wave 22's 14-day overlap window covers it. Document expectation that links are re-issuable on demand.   |
| Email template engine integration is more invasive than expected       | Medium      | Low    | Phase 0 verifies the template engine before implementation starts.                                      |
| Visibility enforcement bug leaks `post_application` content            | Low         | High   | Service-layer enforcement + integration test covering the full visibility matrix.                       |
| `pre_application` prep gets indexed before company intends to publish  | Low         | Low    | `published_at` gates ALL public reads regardless of visibility.                                         |
| 403 vs 404 confusion on anonymous post_application path                | Medium      | Low    | Convention: 404 to anonymous (no leak); 403 to authenticated wrong-state.                               |

---

## Success Criteria Verification

### From Specification

1. **5-minute author flow.**
   - Test: Manual UAT walkthrough on DEV.
   - Target: ≤5min from "click Interview Prep tab" → "page is live."
   - Status: TBD.

2. **Confirmation email contains working deep link.**
   - Test: E2E `interview-prep.spec.ts` step that intercepts email content.
   - Target: Link present, decodable, returns 200 when followed.
   - Status: TBD.

3. **Server-side visibility enforcement.**
   - Test: Direct API integration test bypassing UI.
   - Target: Anonymous GET on `post_application` returns 403.
   - Status: TBD.

4. **XSS neutralization.**
   - Test: `MarkdownSanitizerTest` + headless browser assertion.
   - Target: No `<script>` substring in DB; no JS dialog fires in render.
   - Status: TBD.

5. **Anti-Gupy email click rate ≥60%.**
   - Test: Pilot tracking on Sigma seed for first 10 applications.
   - Target: ≥6/10 click prep link from email.
   - Status: TBD (post-launch metric).

---

## Migration Path (Future Features)

### To Spec 030 (Hiring Manager Profile)

1. After 030 lands, create a follow-up migration adding the FK constraint:
   ```xml
   <addForeignKeyConstraint
       baseTableName="job_interview_prep"
       baseColumnNames="hiring_manager_id"
       constraintName="fk_jip_hiring_manager"
       referencedTableName="hiring_manager_profile"
       referencedColumnNames="id"
       onDelete="SET NULL"/>
   ```
2. Enable hiring-manager picker in admin UI (remove `disabled` flag).
3. Backfill any existing prep rows where `hiring_manager_id` was set without enforcement (validate cross-tenant references; null out invalid ones).

### To "AI-suggest stages" (v2)

1. Add `POST /api/v1/jobs/{jobId}/interview-prep/suggest` endpoint.
2. Use existing `LlmClient` infra; prompt template lives in `InterviewPrepPromptService`.
3. Return draft stages — user can edit before save. No auto-save.

**Backward Compatibility:**
- v1 prep documents work unchanged.
- AI suggestion is additive UX, not a schema change.

---

## Open Questions / Deferred Decisions

**Resolved During Planning:**
- [x] One prep per job (1:0..1) — yes, simpler.
- [x] Visibility enforcement is service-layer — yes, defense in depth.
- [x] Token type for `invited_only` — JWT in v1 (no DB row), DB-backed in v2 if revocation requested.
- [x] Default visibility — `POST_APPLICATION` (matches the strategy doc framing).

**Deferred to Future Features:**
- [ ] AI-assisted stage generation → v2 separate spec.
- [ ] Per-candidate personalization → v2.
- [ ] Tier-gating to Growth ($699) plan → Wave 30+ pricing wave.
- [ ] Calendar integration → out of scope for this product line v1.
- [ ] Analytics dashboard for prep views → v2 (basic `data-testid` covers initial measurement).

---

## References

- [Feature Specification](./spec.md)
- [Project Constitution](../../.specify/memory/constitution.md) v2.4.0
- [Project Overview](../../.specify/memory/project-overview.md) v2.3.0
- Strategy: `/home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/strategy/2026-05-06-positioning-icp-narrative.md` Sections 4.1, 4.4, 4.5
- Spec 022 — Job URL hierarchy and location
- Spec 030 — Hiring Manager Profile (cross-spec dep)
- Existing entity: `src/backend/src/main/java/com/interviewme/model/JobPosting.java`
- Wave 10 — Application status notification (existing pipeline)
- Wave 22 — JWK persistence (token signing infra)

---

## Sign-Off

**Planning Complete:** Yes
**Constitution Validated:** All applicable principles satisfied
**Ready for Implementation:** Yes (pending Phase 0 verification)

**Recommended Next Command:** `/speckit.tasks` to generate actionable task breakdown — already generated in this spec dir as `tasks.md`.

---

**Plan Version:** 1.0.0
**Last Updated:** 2026-05-06
**Estimated Implementation Time:** 5–6 working days
