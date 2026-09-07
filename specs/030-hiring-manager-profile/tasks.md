# Tasks: Hiring Manager Profile (Spec 030)

**Feature ID:** 030-hiring-manager-profile
**Wave target:** 33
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

## Task Priority Tags

- **[DATA]** — Multi-tenant isolation / data sovereignty (Principle 4, 8)
- **[DATABASE]** — Liquibase / schema evolution (Principle 11)
- **[MODULAR]** — Modularity + line-count caps (Principle 10)
- **[JAVA25]** — Modern Java records + DTOs (Principle 3)
- **[SECURITY]** — Bio sanitization, URL allowlist, privacy-by-default (Principle 7)
- **[I18N]** — i18n key parity (en + pt-BR)
- **[OBSERV]** — Logging + audit (Principle 6)
- **[SUBPATH]** — Subpath-aware URLs (constitution rule)
- **[TX]** — Transaction boundary (Spring/JPA rule)
- **[E2E]** — End-to-end tests (Playwright)

---

## Phase 1 — Database + Backend Domain (Estimated: 4h)

### Liquibase Migration

- [ ] **T001** [DATABASE] Create migration file `sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-add-hiring-manager-and-job-fk.xml`
  - Generate timestamp via `date +"%Y%m%d%H%M%S"`.
  - Two changesets: one for `hiring_manager` table, one for `job_posting.hiring_manager_id` ALTER.
  - Include `<rollback>` tags on both.
  - Use raw `<sql>` only for the partial unique index (`WHERE deleted_at IS NULL`) — Liquibase declarative form doesn't support partial indexes.
  - **Estimate: 0.5h**

- [ ] **T002** [DATABASE] Register migration in `sboot/src/main/resources/db/changelog/db.changelog-master.yaml`
  - Append `- include: file: db/changelog/YYYYMMDDHHMMSS-add-hiring-manager-and-job-fk.xml`.
  - **Estimate: 5min**

- [ ] **T003** [DATABASE] Run migration on DEV and verify schema
  - `cd src/others/docker && docker compose down -v && docker compose up -d` (clean DB).
  - Boot app, verify `hiring_manager` table + `job_posting.hiring_manager_id` column exist.
  - Verify partial unique index applies (try inserting two rows with same `tenant_id`+`slug` where `deleted_at IS NULL` — should fail).
  - **Estimate: 0.5h**

### JPA Entity + Repository

- [ ] **T004** [DATA] [MODULAR] Create `backend/src/main/java/com/interviewme/model/HiringManager.java`
  - `@Entity @Table(name="hiring_manager") @Filter(name="tenantFilter", condition="tenant_id = :tenantId")`.
  - All columns per plan §6.3.
  - jsonb columns via `@Type(JsonBinaryType.class)`.
  - `@PrePersist` / `@PreUpdate` for `created_at` / `updated_at`.
  - `accepts_direct_messages` defaults `false` at field declaration.
  - **Estimate: 0.75h**

- [ ] **T005** [DATA] Extend `backend/src/main/java/com/interviewme/model/JobPosting.java`
  - Add `@Column(name="hiring_manager_id") private Long hiringManagerId;` (nullable).
  - **Estimate: 10min**

- [ ] **T006** [DATA] [MODULAR] Create `backend/src/main/java/com/interviewme/repository/HiringManagerRepository.java`
  - Extends `JpaRepository<HiringManager, Long>`.
  - Methods:
    - `Optional<HiringManager> findByIdAndDeletedAtIsNull(Long id)`
    - `Optional<HiringManager> findByTenantIdAndSlugAndDeletedAtIsNull(Long tenantId, String slug)`
    - `List<HiringManager> findByDeletedAtIsNullOrderByNameAsc()` (tenant filter applies)
    - `boolean existsByTenantIdAndSlugAndDeletedAtIsNull(Long tenantId, String slug)`
  - **Estimate: 0.5h**

- [ ] **T007** [DATA] Extend `backend/src/main/java/com/interviewme/repository/JobPostingRepository.java`
  - Add `List<JobPosting> findByHiringManagerIdAndStatusAndDeletedAtIsNullOrderByCreatedAtDesc(Long hmId, JobPostingStatus status)`.
  - Add bulk-update query: `@Modifying @Query("UPDATE JobPosting j SET j.hiringManagerId = NULL WHERE j.hiringManagerId = :hmId") int clearHiringManager(Long hmId);`
  - **Estimate: 0.5h**

- [ ] **T008** Build verification
  - `cd src && ./gradlew :sboot:bootJar -x test` succeeds.
  - **Estimate: 15min**

---

## Phase 2 — Backend Service + Controllers + Validation (Estimated: 4h)

### Sanitizer + Service Layer

- [ ] **T009** [SECURITY] [MODULAR] Create `backend/src/main/java/com/interviewme/service/HiringManagerSanitizer.java`
  - `sanitizeBio(String md)` — rejects raw HTML tags (`<script>`, `<iframe>`, `<style>`, `<object>`, `<embed>`), `on*=` attribute patterns, `javascript:` and `data:` URL schemes within markdown link/image syntax.
  - `validateUrlScheme(String url)` — returns true iff `url` starts with `https://` (case-insensitive).
  - Throws `BioContainsHtmlException` (extends `IllegalArgumentException`) on rejection.
  - **Estimate: 0.75h**

- [ ] **T010** [DATA] [TX] [MODULAR] Create `backend/src/main/java/com/interviewme/service/HiringManagerService.java`
  - Methods:
    - `@Transactional create(HiringManagerCreateRequest req)`
    - `@Transactional(readOnly=true) findAll()`
    - `@Transactional(readOnly=true) findById(Long id)`
    - `@Transactional update(Long id, HiringManagerUpdateRequest req)`
    - `@Transactional delete(Long id)` — sets `deletedAt = now()` + calls `jobPostingRepository.clearHiringManager(id)`
  - Slug uniqueness check via `existsByTenantIdAndSlug...`.
  - All DB ops respect tenantFilter (TenantContext.getTenantId()).
  - SLF4J logging on create/update/delete.
  - Cap at ≤ 240 lines.
  - **Estimate: 1h**

- [ ] **T011** [DATA] [TX] [MODULAR] Create `backend/src/main/java/com/interviewme/service/PublicHiringManagerService.java`
  - Method `@Transactional(readOnly=true) PublicHiringManagerResponse getBySlugs(String tenantSlug, String hmSlug)`.
  - Resolves `tenantSlug` via `companyRepository.findBySlug(tenantSlug)` → reads `tenantId`.
  - Looks up `hiringManagerRepository.findByTenantIdAndSlugAndDeletedAtIsNull(tenantId, hmSlug)` (bypasses JPA filter via repo method that takes explicit tenantId).
  - Loads open jobs; assembles DTO.
  - Throws `NotFoundException` (mapped to 404 by global handler).
  - Cap at ≤ 120 lines.
  - **Estimate: 0.75h**

- [ ] **T012** [DATA] Extend `backend/src/main/java/com/interviewme/service/JobPostingService.java`
  - Add `linkHiringManager(Long jobId, Long hmId)` — validates both belong to current tenant; persists.
  - Add `unlinkHiringManager(Long jobId)` — clears FK.
  - Update existing `update(...)` flow to accept new `hiringManagerId` field from `JobPostingUpdateRequest`.
  - **Estimate: 0.5h**

### DTOs

- [ ] **T013** [JAVA25] Create DTOs under `backend/src/main/java/com/interviewme/dto/hiringmanager/`
  - `HiringManagerCreateRequest` (record with validation per plan).
  - `HiringManagerUpdateRequest` (record).
  - `HiringManagerResponse` (record — admin view).
  - `PublicHiringManagerResponse` (record — public view, no internal fields). Includes nested `CompanyPreview` and `OpenJobPreview` records.
  - `HiringManagerPreview` (record — used as embed in `JobPostingDto`).
  - **Estimate: 0.5h**

- [ ] **T014** Extend `JobPostingDto` to include `hiringManager: HiringManagerPreview` (nullable).
  - Update `JobPostingMapper` to populate from `JobPosting.hiringManagerId` → `HiringManager` lookup.
  - **Estimate: 0.25h**

### Controllers

- [ ] **T015** [MODULAR] [SECURITY] [TX] Create `backend/src/main/java/com/interviewme/controller/HiringManagerController.java`
  - `@RestController @RequestMapping("/api/v1/hiring-managers") @PreAuthorize("hasRole('COMPANY_ADMIN')")`.
  - 5 endpoints: POST/GET-list/GET-by-id/PUT/DELETE.
  - Per-method `@Transactional` annotations.
  - Validation via `@Valid`.
  - Cap ≤ 150 lines.
  - **Estimate: 0.5h**

- [ ] **T016** [MODULAR] [SECURITY] [TX] Create `backend/src/main/java/com/interviewme/controller/PublicHiringManagerController.java`
  - `@RestController @RequestMapping("/api/public/hiring-managers")`.
  - GET `/{tenantSlug}/{hmSlug}` only.
  - `@Transactional(readOnly=true)`.
  - Cap ≤ 80 lines.
  - **Estimate: 0.25h**

- [ ] **T017** Verify SecurityConfig already permits `/api/public/hiring-managers/**` via `/api/public/**` wildcard
  - If wildcard absent for hiring-managers, add explicit permitAll rule.
  - **Estimate: 10min**

### Backend Test

- [ ] **T018** [SECURITY] Manual curl verification on DEV
  - POST a HM as Sigma admin → 201.
  - POST with `<script>` in bio → 400 with code `BIO_HTML_NOT_ALLOWED`.
  - POST with `http://photo.example` → 400.
  - GET `/api/public/hiring-managers/sigma-software-group/{slug}` (logged-out) → 200.
  - GET cross-tenant slug → 404.
  - **Estimate: 0.25h**

---

## Phase 3 — Frontend Admin (Estimated: 3h)

### API Clients + Types

- [ ] **T019** [SUBPATH] Create `frontend/src/types/hiringManager.ts`
  - Types: `HiringManager`, `HiringManagerCreateRequest`, `HiringManagerUpdateRequest`, `PublicHiringManager`, `HiringManagerPreview`.
  - **Estimate: 0.25h**

- [ ] **T020** [SUBPATH] Create `frontend/src/api/hiringManagerApi.ts`
  - `createHM`, `listHMs`, `getHM`, `updateHM`, `deleteHM`.
  - Use existing axios `apiClient` with `${import.meta.env.BASE_URL}api` baseURL.
  - **Estimate: 0.25h**

- [ ] **T021** Extend `frontend/src/types/jobPosting.ts`
  - Add `hiringManagerId?: number` on update request.
  - Add `hiringManager?: HiringManagerPreview | null` on response.
  - **Estimate: 10min**

### Admin Pages

- [ ] **T022** [MODULAR] [I18N] Create `frontend/src/pages/company/HiringManagersListPage.tsx`
  - Table with columns: photo (Avatar), name, role, accepts DM (chip), edit, delete.
  - "Add hiring manager" CTA → navigates to `/company/hiring-managers/new`.
  - Confirm-dialog before delete.
  - Empty state: "No hiring managers yet — add the first one to humanize your job listings."
  - All strings via `useTranslation('hiringManager')`.
  - Cap ≤ 150 lines.
  - **Estimate: 0.5h**

- [ ] **T023** [MODULAR] [SECURITY] [I18N] Create `frontend/src/pages/company/HiringManagerFormPage.tsx`
  - Single component, `mode: 'create' | 'edit'` from route.
  - Fields: name, slug (auto-gen from name + manual override), photoUrl (with helper "must be https"), bioMd (textarea + live preview pane), role, yearsInCompany (number), techStack (Autocomplete chip input — reuse skill-tag input), 5 link inputs (linkedin/github/twitter/mastodon/website), `acceptsDirectMessages` toggle (default OFF; helper text "Lets candidates send direct messages — feature ships in Wave 33").
  - react-hook-form + zod validators mirroring server.
  - On submit: create or update via API; navigate back to list with toast.
  - Cap ≤ 280 lines.
  - **Estimate: 1h**

- [ ] **T024** [SUBPATH] Add routes to `frontend/src/App.tsx`
  - `/company/hiring-managers` → `<HiringManagersListPage>` (auth: COMPANY_ADMIN).
  - `/company/hiring-managers/new` → `<HiringManagerFormPage mode="create">`.
  - `/company/hiring-managers/:id/edit` → `<HiringManagerFormPage mode="edit">`.
  - **Estimate: 10min**

- [ ] **T025** [I18N] Add sidebar entry in `frontend/src/components/layout/Sidebar.tsx`
  - "Hiring Managers" item under Company section, role-gated to COMPANY_ADMIN.
  - **Estimate: 10min**

### Job Form Integration

- [ ] **T026** Extend `frontend/src/pages/company/JobPostingFormPage.tsx`
  - Add Autocomplete "Hiring manager" field (optional).
  - Fetches `listHMs()` on mount.
  - Renders MUI Autocomplete with avatar + name in option label.
  - Persists `hiringManagerId` on save.
  - **Estimate: 0.5h**

### i18n

- [ ] **T027** [I18N] Create `frontend/src/locales/en/hiringManager.json` + `frontend/src/locales/pt-BR/hiringManager.json`
  - Keys: `list.title`, `list.addCta`, `list.empty`, `form.title.create`, `form.title.edit`, `form.fields.name`, `form.fields.slug`, `form.fields.photoUrl`, `form.fields.bioMd`, `form.fields.role`, `form.fields.yearsInCompany`, `form.fields.techStack`, `form.fields.links.linkedin`, `form.fields.links.github`, etc., `form.fields.acceptsDirectMessages`, `form.fields.acceptsDirectMessages.helper`, `form.validation.slug.unique`, `form.validation.bio.html`, `form.validation.url.https`, `form.save`, `form.cancel`, `delete.confirm`, `delete.success`, `card.heading`, `card.readMore`, `public.openJobs`, `public.openJobs.empty`, `public.directMessage.cta`, `public.directMessage.modal.title`, `public.directMessage.modal.body`.
  - Register namespace in `frontend/src/i18n.ts`.
  - **Estimate: 0.25h**

---

## Phase 4 — Frontend Public + SEO + Branding (Estimated: 3h)

### API Client

- [ ] **T028** [SUBPATH] Create `frontend/src/api/publicHiringManagerApi.ts`
  - `getPublicHM(tenantSlug, hmSlug): Promise<PublicHiringManager>`.
  - Uses public-axios (no auth interceptor).
  - **Estimate: 10min**

### Public Page

- [ ] **T029** [MODULAR] [SUBPATH] [I18N] [SECURITY] Create `frontend/src/pages/public/PublicHiringManagerPage.tsx`
  - Route params: `tenantSlug`, `hmSlug` from `useParams`.
  - React Query fetch.
  - Layout (within `BrandedThemeProvider` wrap, fallback to MUI primary):
    1. Hero: photo (MUI Avatar with initials fallback), name, role, years, tech-stack chips.
    2. Bio section (rendered via `react-markdown` with strict allow-list and DOMPurify-sanitized HTML output).
    3. Public links row (icon + URL, hidden if no links).
    4. Open jobs section (cards link to `${import.meta.env.BASE_URL}jobs/{companySlug}/{slug}`).
    5. Direct-message CTA (only if `acceptsDirectMessages === true`).
  - 404 component if API returns 404.
  - Cap ≤ 250 lines.
  - **Estimate: 1h**

- [ ] **T030** [SECURITY] Add SEO meta tags via React Helmet
  - `<title>` = `"{name} — Hiring Manager at {company.name} | Interview Me"`.
  - `<meta name="description">` = first 160 chars of bio (markdown stripped to plain text).
  - `og:title`, `og:description`, `og:image` (photo URL or company logo fallback), `og:url` (canonical), `og:type="profile"`.
  - `twitter:card="summary_large_image"`, `twitter:title`, `twitter:description`, `twitter:image`.
  - **Estimate: 0.25h**

- [ ] **T031** [MODULAR] [I18N] Create direct-message stub modal/component
  - MUI Dialog with title "Direct messages — coming soon" and body i18n key `public.directMessage.modal.body`.
  - Close button; no DB write.
  - `data-testid="hm-direct-message-cta"` on the trigger button + `data-testid="hm-direct-message-modal"` on the modal.
  - **Estimate: 0.25h**

### Job Page Integration

- [ ] **T032** [MODULAR] [SUBPATH] [I18N] Create `frontend/src/components/job/HiringManagerCard.tsx`
  - Renders Avatar + name + role + "Read more →" link to `${import.meta.env.BASE_URL}m/{tenantSlug}/{hmSlug}`.
  - Hidden if input prop is null/undefined.
  - `data-testid="job-hiring-manager-card"`.
  - Cap ≤ 80 lines.
  - **Estimate: 0.25h**

- [ ] **T033** Embed `<HiringManagerCard>` on `frontend/src/pages/public/PublicJobPage.tsx`
  - Render in hero or right rail (consistent with existing layout).
  - **Estimate: 15min**

### Routing

- [ ] **T034** [SUBPATH] Add public route `/m/:tenantSlug/:hmSlug` to `frontend/src/App.tsx`
  - Use Router `basename="/interviewme-app"` (already configured).
  - **Estimate: 5min**

### Manual Verification

- [ ] **T035** Manual UAT on DEV
  - Visit `/m/sigma-software-group/{slug}` → renders correctly.
  - View page source / inspect `<head>` → confirms OG tags + title.
  - Run https://cards-dev.twitter.com/validator on the URL → green.
  - Toggle `acceptsDirectMessages` true → verify CTA renders.
  - Toggle false → verify CTA hidden.
  - **Estimate: 0.25h**

---

## Phase 5 — E2E + Polish (Estimated: 2h)

### POMs

- [ ] **T036** [E2E] Create `e2e/src/pages/HiringManagerAdminPage.ts`
  - Locators: `addCta`, `nameInput`, `slugInput`, `photoUrlInput`, `bioInput`, `roleInput`, `yearsInput`, `techStackInput`, `linkedinInput`, `githubInput`, `acceptsDmToggle`, `saveButton`, `tableRows`.
  - Actions: `goto()`, `clickAdd()`, `fillForm(data)`, `save()`, `editRow(slug)`, `deleteRow(slug)`.
  - Cap ≤ 150 lines.
  - **Estimate: 0.5h**

- [ ] **T037** [E2E] Create `e2e/src/pages/HiringManagerPublicPage.ts`
  - Locators: `heroName`, `heroRole`, `bio`, `techChips`, `linksRow`, `openJobsList`, `directMessageCta`, `directMessageModal`.
  - Actions: `goto(tenantSlug, hmSlug)`, `expectVisible()`, `clickDirectMessage()`, `expectModalOpen()`.
  - **Estimate: 0.25h**

### Test Data + Spec

- [ ] **T038** [E2E] Extend `e2e/src/fixtures/test-data.ts` with `hiringManagerSeed` (name, slug, bio MD, role, years, tech tags, LinkedIn URL).
  - Use `uniqueEmail()` style to generate unique slugs per test run.
  - **Estimate: 10min**

- [ ] **T039** [E2E] [I18N] Create `e2e/src/tests/hiring-manager/hiring-manager-flow.spec.ts`
  - **Test 1 — Admin CRUD:** login as Sigma admin → goto admin page → add HM → save → verify row in list.
  - **Test 2 — Link to job:** edit a seeded job → select HM → save → goto public job page (logged out) → verify HM card.
  - **Test 3 — Public profile:** click HM card → land on `/m/sigma-software-group/{slug}` → verify hero + bio + open-jobs.
  - **Test 4 — Direct-message stub OFF:** with `acceptsDirectMessages=false` → assert `hm-direct-message-cta` is NOT in DOM.
  - **Test 5 — Direct-message stub ON:** flip toggle on → reload public page → assert CTA visible → click → assert modal opens.
  - **Test 6 — Cross-tenant 404:** visit `/m/wrong-tenant/{slug}` → expect 404.
  - All `page.goto()` calls use relative paths (no leading `/`).
  - URL assertions match `/\/interviewme-app\/m\/.../`.
  - **Estimate: 0.75h**

- [ ] **T040** [E2E] Run full E2E suite on DEV
  - `cd e2e && TEST_ENV=dev npx playwright test hiring-manager`.
  - Fix any flakes; tighten waits to `domcontentloaded` not `networkidle`.
  - **Estimate: 0.25h**

### Polish

- [ ] **T041** [I18N] i18n parity audit — confirm zero string literals in JSX for new pages.
  - Run `grep -rE '>[A-Za-z]{3,}.*<' frontend/src/pages/company/HiringManager*.tsx frontend/src/pages/public/PublicHiringManagerPage.tsx frontend/src/components/job/HiringManagerCard.tsx`.
  - Each match must be a translation call or static brand name.
  - **Estimate: 10min**

- [ ] **T042** [OBSERV] Logging audit
  - Verify `HiringManagerService.create/update/delete` log entity ID + tenant ID + user ID via SLF4J.
  - No bio content / photo URLs / personal data in logs.
  - **Estimate: 10min**

- [ ] **T043** Build + deploy to DEV
  - Bump `src/gradle.properties` `appVersion=X.Y.Z` (MINOR — new feature).
  - Bump `src/frontend/package.json` `"version": "X.Y.Z"` (same).
  - `cd src && bash buildImage.sh`.
  - `cd src/others/docker && docker compose up -d`.
  - Smoke test on https://dev-apps.fhgomes.com/interviewme-app/.
  - **Estimate: 0.25h**

---

## Phase 6 — Documentation (deferred / optional, est: 0.5h)

- [ ] **T044** Update `.specify/memory/project-overview.md` "Shipped marketplace surfaces" with Wave 33 entry once shipped to PROD.
- [ ] **T045** Add ADR note (optional) on the `tenant-slug=Company.slug` decision (if any team member challenges it later).

---

## Total Estimate

| Phase | Hours |
|-------|-------|
| Phase 1 — Database + Backend Domain | 4 |
| Phase 2 — Backend Service + Controllers | 4 |
| Phase 3 — Frontend Admin | 3 |
| Phase 4 — Frontend Public + SEO + Branding | 3 |
| Phase 5 — E2E + Polish | 2 |
| **Total tasks: 43** | **16 hours (~2 working days)** |

---

## Blocked Tasks

(none at draft time)

---

## Skipped Tasks

(none at draft time)

---

## Dependencies for parallel execution

- **T009** → **T010** → **T015** (sanitizer → service → controller) is the backend critical path.
- **T019/T020** can run in parallel with T009-T018 (frontend types/clients independent of backend impl).
- **T022/T023** depend on T020 (api client).
- **T029** depends on T028 (public api client).
- **T036-T040** depend on the full app being deployed to DEV (T043 should run before T040 for the green-on-DEV check).

---

## Progress Summary

**Total Tasks:** 43 (+ 2 optional doc tasks = 45)
**Completed:** 0
**In Progress:** 0
**Blocked:** 0
**Skipped:** 0
**Completion:** 0%

---

**Last Updated:** 2026-05-06
**Next Review:** when implementation starts
