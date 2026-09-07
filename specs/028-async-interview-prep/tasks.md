# Tasks: C3 — Async Interview Prep page

**Feature ID:** 028-async-interview-prep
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

## Priority Tags

- `[SIMPLE]` — Simplicity First (Constitution P1)
- `[DOCKER]` — Containerization (P2)
- `[JAVA]` — Modern Java Standards (P3)
- `[DATA]` — Data Sovereignty + Multi-Tenant (P4)
- `[OBSERV]` — Observability (P6)
- `[SECURITY]` — Security + Credential Management (P7)
- `[TENANT]` — Multi-Tenant Architecture (P8)
- `[MODULAR]` — Modularity (P10)
- `[DB]` — Database Schema Evolution (P11)
- `[EVENTS]` — Event-Driven Architecture (P14)
- `[I18N]` — i18n parity (en + pt-BR)
- `[SUBPATH]` — Subpath URL discipline

---

## Phase 0: Discovery & Verification (~4h)

- [ ] **T001** [SIMPLE] Verify markdown sanitizer in current dep tree (jsoup vs OWASP). — **0.5h**
- [ ] **T002** [SIMPLE] Verify email template engine (Thymeleaf/Mustache/raw HTML) and where `ApplicationNotificationListener` builds the body. — **1h**
- [ ] **T003** [SIMPLE] Verify whether a frontend markdown renderer already exists (`react-markdown`, custom). — **0.5h**
- [ ] **T004** [SIMPLE] Confirm spec 022 route convention `/jobs/{companySlug}/{jobSlug}` is in PROD, and `/prep` suffix is unused. — **0.5h**
- [ ] **T005** [SIMPLE] Check whether spec 030 (Hiring Manager Profile) has shipped; flag FK deferral if not. — **0.5h**
- [ ] **T006** [SIMPLE] Update plan.md "New Dependencies" section with confirmed choice. — **0.5h**
- [ ] **T007** [SIMPLE] Identify Wave 22 `JwtDecoder`/`JwtEncoder` beans to reuse for `applicationToken` issuance. — **0.5h**

**Phase 0 subtotal: 4h.**

---

## Phase 1: Backend — Schema, Entity, Repository (~8h)

### Liquibase Migration

- [ ] **T010** [DB] Generate timestamp; create `sboot/src/main/resources/db/changelog/{ts}-job-interview-prep.xml`. — **0.5h**
- [ ] **T011** [DB] Write `<createTable>` for `job_interview_prep` per plan.md schema. Include `<rollback><dropTable/></rollback>`. — **1.5h**
- [ ] **T012** [DB] Add indexes: `idx_job_interview_prep_tenant_id`, `uq_job_interview_prep_job_active` (partial), `idx_job_interview_prep_published`. — **1h**
- [ ] **T013** [DB] Add FK constraints: `tenant_id → tenant(id)`, `job_id → job_posting(id) ON DELETE CASCADE`. (Defer `hiring_manager_id` FK if 030 not shipped.) — **0.5h**
- [ ] **T014** [DB] Append include line to `db.changelog-master.yaml`. — **0.25h**
- [ ] **T015** [DB] Verify migration on fresh DEV DB: `docker compose down -v && docker compose up -d`. — **0.5h**

### Entity + Enums + Embedded Records

- [ ] **T020** [JAVA][TENANT] Create `JobInterviewPrep.java` entity with `@Filter(name="tenantFilter")` and JSONB columns (mirror `JobPosting` pattern). — **1h**
- [ ] **T021** [JAVA] Create enum `InterviewPrepVisibility { PRE_APPLICATION, POST_APPLICATION, INVITED_ONLY }`. — **0.25h**
- [ ] **T022** [JAVA] Create JSONB-backed records: `Stage`, `FaqEntry`, `Material` (Java 25 records, Jackson-annotated). — **0.75h**
- [ ] **T023** [JAVA] Create `InterviewPrepRepository extends JpaRepository<JobInterviewPrep, Long>` with `findByJobIdAndDeletedAtIsNull(Long jobId)`. — **0.5h**

### Smoke

- [ ] **T030** [SIMPLE] Boot the app with `./gradlew :sboot:bootRun`, assert no JPA mapping errors. Inspect `\d job_interview_prep` in psql. — **0.75h**

**Phase 1 subtotal: 7.5h.**

---

## Phase 2: Backend — DTOs + Service Layer (~12h)

### DTOs

- [ ] **T040** [JAVA] Create `StageDto`, `FaqEntryDto`, `MaterialDto` records with `jakarta.validation` annotations. — **1h**
- [ ] **T041** [JAVA] Create `InterviewPrepWriteDto` with cross-field constraints (length, count caps from FR-3..FR-6). — **1h**
- [ ] **T042** [JAVA] Create `InterviewPrepAdminReadDto` (includes `publishedAt`, `createdAt`, `updatedAt`). — **0.5h**
- [ ] **T043** [JAVA] Create `InterviewPrepPublicReadDto` (omits tenant + audit fields). — **0.5h**

### Markdown Sanitizer

- [ ] **T050** [SECURITY] Create `MarkdownSanitizer` class wrapping chosen lib (jsoup/OWASP). — **1h**
- [ ] **T051** [SECURITY] Strip rules: `<script>`, `<iframe>`, `<style>`, `on*` event attrs, `javascript:`/`data:` URLs. — **1h**
- [ ] **T052** [SECURITY] Unit test `MarkdownSanitizerTest`: 6+ cases (script, javascript: URL, mixed-case, nested anchors, valid markdown survives, empty input). — **1.5h**

### Visibility Service

- [ ] **T060** [JAVA][SECURITY] Create sealed `Decision` type: `Allowed | DeniedAuthRequired | DeniedNoApplication | DeniedTokenExpired | DeniedTokenInvalid`. — **0.5h**
- [ ] **T061** [SECURITY] Create `InterviewPrepVisibilityService` with `allowsRead(prep, ctx)` and `validateApplicationToken(...)`, `validateInviteToken(...)`. — **2h**
- [ ] **T062** [SECURITY] Wire `JwtDecoder` (Wave 22) for `applicationToken`/`inviteToken` validation. — **1h**
- [ ] **T063** [SECURITY] Unit test: full visibility × auth-state matrix (12 cases). — **2h**

### Main Service

- [ ] **T070** [TENANT][JAVA] Create `InterviewPrepService` skeleton with all public methods + `@Transactional` annotations per CLAUDE.md rules. — **0.5h**
- [ ] **T071** [TENANT] Implement `create(jobId, dto)`: load job, assert `job.tenantId == currentTenant`, sanitize markdown, persist with `visibility=POST_APPLICATION` default. — **1h**
- [ ] **T072** [TENANT] Implement `update(jobId, dto)`: load existing prep, sanitize, save. Validate cross-tenant `hiring_manager_id` (reject 400). — **1h**
- [ ] **T073** [TENANT][EVENTS] Implement `publish(jobId)`: validate stages non-empty, set `publishedAt = now()`, publish `InterviewPrepPublishedEvent`. — **0.75h**
- [ ] **T074** [TENANT] Implement `unpublish(jobId)`, `softDelete(jobId)`. — **0.5h**
- [ ] **T075** [TENANT] Implement `findForAdmin(jobId)` — admin view including draft state. — **0.25h**
- [ ] **T076** [TENANT][SECURITY] Implement `findForPublic(companySlug, jobSlug, ctx)` — delegates to visibility service, re-sanitizes markdown on read (defense in depth). — **1h**
- [ ] **T077** [JAVA] Define `InterviewPrepPublishedEvent(Long tenantId, Long jobId, Long prepId, InterviewPrepVisibility visibility, OffsetDateTime publishedAt)` record. — **0.25h**
- [ ] **T078** [OBSERV] Add `@Slf4j` logging on key decisions (publish/unpublish/visibility-deny). Never log markdown content. — **0.5h**
- [ ] **T079** [JAVA] Unit-test `InterviewPrepService`: ~8 cases (create, update, publish, empty-stages reject, cross-tenant HM reject, soft-delete, double-create reject, unpublish). — **2h**

**Phase 2 subtotal: 17h.**

---

## Phase 3: Backend — Controllers + Public Read (~6h)

- [ ] **T100** [MODULAR] Create `InterviewPrepController` (`/api/v1/jobs/{jobId}/interview-prep`) with all 6 admin routes from plan.md. — **1.5h**
- [ ] **T101** [SECURITY] Add `@PreAuthorize("hasRole('COMPANY_ADMIN')")` on all admin endpoints. — **0.25h**
- [ ] **T102** [JAVA] Add `@Valid` + `@RequestBody` validation on write endpoints. Map validation errors to RFC 7807 Problem JSON (existing helper from Wave 21). — **0.5h**
- [ ] **T103** [MODULAR] Create `PublicInterviewPrepController` (`/api/public/jobs/{companySlug}/{jobSlug}/interview-prep`). — **1h**
- [ ] **T104** [SECURITY] Add response header `X-Robots-Tag: noindex` when `visibility != PRE_APPLICATION`. — **0.5h**
- [ ] **T105** [SECURITY] Wire Spring Security: public route is `permitAll()`; visibility enforced in service. — **0.5h**
- [ ] **T106** [JAVA] Integration test `InterviewPrepControllerIT`: create, publish, cross-tenant 403. — **1h**
- [ ] **T107** [JAVA] Integration test `PublicInterviewPrepControllerIT`: visibility matrix happy paths (PRE/POST/INVITED with correct token). — **1.5h**

**Phase 3 subtotal: 6.25h.**

---

## Phase 4: Backend — Email Pipeline Integration (~4h)

- [ ] **T120** [MODULAR] Add `Optional<String> buildEmailBlock(applicationId)` to `InterviewPrepService`. — **0.5h**
- [ ] **T121** [SECURITY] Issue `applicationToken` JWT (claims: `app_id`, `job_id`, `tenant_id`, `exp`) using Wave 22 signing key. — **1h**
- [ ] **T122** [MODULAR] Locate existing `ApplicationNotificationListener` template path; add prep-block include. — **1h**
- [ ] **T123** [I18N] Add email-block i18n keys (`interviewPrep.email.block.heading`, `.cta`, `.disclaimerForwarded`) in en + pt-BR. — **0.5h**
- [ ] **T124** [JAVA] Integration test `EmailPipelineWithPrepIT`: apply triggers email containing `applicationToken=...` link. — **1h**

**Phase 4 subtotal: 4h.**

---

## Phase 5: Frontend — Admin Editor (~12h)

### API Client

- [ ] **T200** [SUBPATH] Create `frontend/src/api/interviewPrepApi.ts` with all CRUD + publish methods. URLs use `${import.meta.env.BASE_URL}api/v1/...`. — **1h**

### Components

- [ ] **T210** [MODULAR] Create `InterviewPrepEditorPage.tsx` (≤300 lines) — top-level page with React Query queries + mutations. — **2h**
- [ ] **T211** [MODULAR] Create `StagesEditor.tsx` (≤200 lines) — add/remove/reorder via up/down arrows. — **2h**
- [ ] **T212** [MODULAR] Create `FaqEditor.tsx` (≤150 lines). — **1h**
- [ ] **T213** [MODULAR] Create `MaterialsEditor.tsx` (≤100 lines) — flat label+url list. — **0.75h**
- [ ] **T214** [MODULAR] Create `VisibilitySelector.tsx` (≤80 lines) — radio with i18n explanatory copy. — **0.5h**
- [ ] **T215** [MODULAR] Create `HiringManagerPicker.tsx` (≤120 lines) — autocomplete on profiles in current tenant. Disabled if spec 030 not shipped (feature flag). — **1h**

### Integration

- [ ] **T220** [MODULAR] Add new "Interview Prep" tab to existing `JobPostingFormPage.tsx`. — **0.75h**
- [ ] **T221** [SIMPLE] Wire mutations with `useToast` for success/error feedback (Wave 30.1 pattern). — **0.5h**
- [ ] **T222** [SIMPLE] Add `data-testid="interview-prep-{action}"` to all interactive elements. — **0.5h**
- [ ] **T223** [SIMPLE] Manual smoke test on DEV: create + publish + unpublish flow. — **0.5h**

**Phase 5 subtotal: 10.5h.**

---

## Phase 6: Frontend — Public Viewer + Banner (~7h)

- [ ] **T240** [SUBPATH] Add public route `/jobs/:companySlug/:jobSlug/prep` to React Router config (subpath-aware). — **0.5h**
- [ ] **T241** [MODULAR] Create `InterviewPrepPage.tsx` (≤300 lines): consume public API, render markdown via `react-markdown` + `rehype-sanitize`. — **2h**
- [ ] **T242** [MODULAR] Create `StagesView.tsx`, `FaqView.tsx`, `HiringManagerCard.tsx` (≤150 lines each). — **2h**
- [ ] **T243** [SIMPLE] Friendly 403/401 states (NOT raw error JSON). Include "Sign in" / "Apply" / "Contact recruiter" CTAs. — **1h**
- [ ] **T244** [MODULAR] Create `InterviewPrepBanner.tsx` and inject into `PublicJobPage.tsx`. Copy switches by visibility/auth. — **1h**
- [ ] **T245** [SIMPLE] Read `applicationToken` from `useSearchParams`, pass to API client. — **0.25h**

**Phase 6 subtotal: 6.75h.**

---

## Phase 7: i18n + Subpath Polish (~3h)

- [ ] **T260** [I18N] Create `frontend/src/locales/en/interviewPrep.json` with all keys per plan.md Phase 7. — **1h**
- [ ] **T261** [I18N] Create `frontend/src/locales/pt-BR/interviewPrep.json` with parity. — **1h**
- [ ] **T262** [SUBPATH] Audit all new code for hardcoded `/api/...` or `/jobs/...` URLs. Replace with `${import.meta.env.BASE_URL}` prefix. — **0.5h**
- [ ] **T263** [I18N] Smoke-test pt-BR toggle on DEV — every label translates. — **0.5h**

**Phase 7 subtotal: 3h.**

---

## Phase 8: Testing (~10h)

### Backend

- [ ] **T300** [JAVA] Run full `./gradlew :backend:test :sboot:test` — assert all green. — **0.5h**
- [ ] **T301** [SECURITY] Add direct API test: anonymous GET on `post_application` returns 403. — **0.5h**
- [ ] **T302** [SECURITY] Headless XSS verification: render a prep page with `<script>` payload in `topicsMd`, assert no JS dialog fires. — **1h**

### E2E (Playwright, in `e2e/` project)

- [ ] **T310** [SIMPLE] Create `e2e/src/pages/InterviewPrepEditorPO.ts` (Page Object, ≤150 lines) with typed locators per `e2e/CLAUDE.md` POM rules. — **1.5h**
- [ ] **T311** [SIMPLE] Create `e2e/src/pages/InterviewPrepPublicPO.ts`. — **1h**
- [ ] **T312** [SIMPLE] Create `e2e/src/tests/interview-prep/interview-prep.spec.ts` with full Sigma walkthrough (login, create, publish, apply, intercept email, click link, see prep). — **3h**
- [ ] **T313** [SIMPLE] Use `uniqueEmail()` and relative paths (`page.goto('jobs/sigma/...')`, no leading slash). — **0.5h**
- [ ] **T314** [SIMPLE] Run `cd e2e && TEST_ENV=dev npx playwright test interview-prep` — assert green. — **0.5h**

### Final pre-deploy

- [ ] **T320** [SIMPLE] Verify TypeScript: `cd e2e && npx tsc --noEmit` and `cd src/frontend && npx tsc --noEmit`. — **0.5h**
- [ ] **T321** [SIMPLE] Verify build: `cd src && ./gradlew :sboot:bootJar -x test`. — **1h**

**Phase 8 subtotal: 9.5h.**

---

## Phase 9: Deploy + Verify (~3h)

- [ ] **T400** [SIMPLE] Bump version: `src/gradle.properties` and `src/frontend/package.json` (MINOR — new feature). — **0.25h**
- [ ] **T401** [DOCKER] Build image: `cd src && bash buildImage.sh`. — **0.5h**
- [ ] **T402** [DOCKER] Deploy DEV: `cd src/others/docker && docker compose up -d`. — **0.25h**
- [ ] **T403** [SIMPLE] Smoke-test on DEV (Sigma seed walkthrough). — **0.5h**
- [ ] **T404** [SIMPLE] Commit (version + code) per workspace policy. — **0.25h**
- [ ] **T405** [SIMPLE] Push to remote. — **0.25h**
- [ ] **T406** [SIMPLE] Ask permission for PROD deploy; if approved: `cd src && docker compose up -d`. — **1h**

**Phase 9 subtotal: 3h.**

---

## Cross-cutting Reminders

- **CLAUDE.md (workspace)** — bump version BEFORE building, deploy DEV first, ask before PROD. Always commit version bump WITH code changes.
- **Liquibase Guidelines** — timestamp naming, `<rollback>`, declarative XML, master changelog include.
- **Constitution P10 (Modularity)** — backend services ≤500 lines (split if larger), frontend pages ≤300 lines, frontend components ≤200 lines.
- **Constitution P7 (Security)** — server-side sanitization, never trust the frontend, JWTs reuse Wave 22 keys.
- **Subpath rules** — every internal URL prefixed with `import.meta.env.BASE_URL`.
- **Cross-spec dep on 030** — if not shipped, ship `hiring_manager_id` column WITHOUT FK; add FK in follow-up migration.

---

## Phase Totals

| Phase | Description                              | Hours |
|-------|------------------------------------------|-------|
| 0     | Discovery & Verification                 | 4.0   |
| 1     | Backend — Schema, Entity, Repository     | 7.5   |
| 2     | Backend — DTOs + Service Layer           | 17.0  |
| 3     | Backend — Controllers + Public Read      | 6.25  |
| 4     | Backend — Email Pipeline Integration     | 4.0   |
| 5     | Frontend — Admin Editor                  | 10.5  |
| 6     | Frontend — Public Viewer + Banner        | 6.75  |
| 7     | i18n + Subpath Polish                    | 3.0   |
| 8     | Testing                                  | 9.5   |
| 9     | Deploy + Verify                          | 3.0   |
| **TOTAL** |                                      | **71.5** |

**Estimated total: ~71.5h ≈ 5–6 working days for one full-stack engineer at sustained focus, or 2 weeks at typical sprint pace with reviews + integration interruptions.**

---

## Progress Summary

**Total Tasks:** 64
**Completed:** 0
**In Progress:** 0
**Blocked:** 0
**Skipped:** 0
**Completion:** 0%

---

**Last Updated:** 2026-05-06
**Next Review:** at end of Phase 0 (verification gate)
