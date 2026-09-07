# Tasks: Tenant Branding & Custom AI Agent Name

**Feature ID:** 019
**Created:** 2026-05-06
**Spec:** `specs/019-tenant-branding-and-custom-agent-name/spec.md`
**Plan:** `specs/019-tenant-branding-and-custom-agent-name/plan.md`
**Target wave:** Wave 27 (v1.45.0)

---

## Task List

Phases are dependency-ordered. Tasks within a phase marked `[parallel]` can run concurrently. Complexity: **S** (≤2h), **M** (2-6h), **L** (6h+).

---

### Phase 0 — Word lists & validators foundation

#### TASK-1 [parallel] — Curate `en.txt` profanity word list
- **Files:** `backend/src/main/resources/moderation/profanity/en.txt`
- **Complexity:** S
- **Dependencies:** None
- **Description:** Curate ~200 English profanity terms. Source: subset of `bad-words/lib/lang.json` (https://github.com/web-mech/badwords). Drop genuinely-ambiguous terms (`ass`, `damn`, `hell`) that produce too many false positives ("passionate", "Damnati", "hello"). One word per line, lowercase, no comments. Commit-message reference the source.

#### TASK-2 [parallel] — Curate `pt-BR.txt` profanity word list
- **Files:** `backend/src/main/resources/moderation/profanity/pt-BR.txt`
- **Complexity:** S
- **Dependencies:** None
- **Description:** ~150 Portuguese (pt-BR) profanity terms. Source: community-maintained lists (e.g. `pt-br-bad-words`, https://github.com/PreOMSpe/portuguese-curse-words; cite in commit). Drop ambiguous terms. One word per line, lowercase. Cover the obvious (`merda`, `caralho`, `porra`, `bosta`, etc.) without going overboard.

#### TASK-3 — `Levenshtein` utility
- **Files:** `backend/src/main/java/com/interviewme/moderation/profanity/Levenshtein.java`
- **Complexity:** S
- **Dependencies:** None
- **Description:** Static `int distance(String a, String b, int cap)` — Damerau-Levenshtein with early termination at `cap` (we only care about ≤1). Length-difference shortcut: if `|a.length - b.length| > cap`, return `cap + 1`. Unit-test edge cases inside the class via doc comments — full tests in TASK-7.

#### TASK-4 — `ProfanityCheckResult` record
- **Files:** `backend/src/main/java/com/interviewme/moderation/profanity/ProfanityCheckResult.java`
- **Complexity:** S
- **Dependencies:** None
- **Description:** `record ProfanityCheckResult(boolean clean, List<String> detectedTerms)` with static factories `clean()` and `dirty(List<String>)`.

#### TASK-5 — `ProfanityChecker` service
- **Files:** `backend/src/main/java/com/interviewme/moderation/profanity/ProfanityChecker.java`
- **Complexity:** M
- **Dependencies:** TASK-1, TASK-2, TASK-3, TASK-4, TASK-9 (entity + repo for whitelist)
- **Description:**
  - `@Service` with `@PostConstruct` loading both word lists into `Set<String>` (lowercase, trimmed).
  - Loads whitelist via `ProfanityWhitelistRepository.findAllTerms()` into another `Set<String>`.
  - `@Scheduled(fixedDelay = 5*60*1000)` `refreshWhitelist()` reloads the cache.
  - Public method: `synchronized void flushWhitelistCache()` for synchronous flush after admin POST/DELETE.
  - Public method: `ProfanityCheckResult check(String text)`:
    - If `text` null/blank → return `clean()`.
    - Lowercase + tokenize on `[^\p{L}\p{N}']+` (Unicode-safe).
    - For each token: literal HashSet lookup (exclude whitelist), then per-token Levenshtein-1 sliding scan against the word list.
    - Collect distinct detected terms (the matched dictionary word, NOT the user's token).
    - Return `dirty(list)` if any.
  - Capped at 500 LOC (will land at ~150).

#### TASK-6 — `AccessibilityValidator` service
- **Files:** `backend/src/main/java/com/interviewme/moderation/accessibility/AccessibilityValidator.java`
- **Complexity:** S
- **Dependencies:** None
- **Description:**
  - `@Service`. Stateless.
  - `boolean isValidHex(String s)` — regex `^#[0-9a-fA-F]{6}$`.
  - `double contrastRatio(String hexFg, String hexBg)` — sRGB → relative luminance per WCAG 2.1, returns `(L_lighter + 0.05) / (L_darker + 0.05)`.
  - `boolean meetsContrastAA(String hex, String backgroundHex)` — wrapper returning `contrastRatio >= 4.5`. Null hex → returns true (no color = no requirement).
  - `boolean meetsContrastAAAgainstWhite(String hex)` — convenience.

#### TASK-7 [parallel] — `ProfanityCheckerTest`
- **Files:** `backend/src/test/java/com/interviewme/moderation/profanity/ProfanityCheckerTest.java`
- **Complexity:** M
- **Dependencies:** TASK-5
- **Description:** JUnit 5 tests covering all cases listed in plan.md "Unit tests" section: literal, word-boundary (Scunthorpe, Assistant), Levenshtein-1 hits (sh1t, f@ck), Levenshtein-2 misses (shoot), whitelist override, PT-BR (merda), Unicode (Müller), empty/null, case-insensitive, punctuation-stripped. Use a stub `ProfanityWhitelistRepository` returning a controlled set.

#### TASK-8 [parallel] — `AccessibilityValidatorTest`
- **Files:** `backend/src/test/java/com/interviewme/moderation/accessibility/AccessibilityValidatorTest.java`
- **Complexity:** S
- **Dependencies:** TASK-6
- **Description:** Tests: black/white = 21:1, white/white = 1:1, Material Blue passes, Yellow fails, null returns true, isValidHex shape rejects.

---

### Phase 1 — Backend foundation (DB + entities + admin endpoint)

#### TASK-9 — Create Liquibase migration
- **Files:**
  - `sboot/src/main/resources/db/changelog/yyyyMMddHHmmss-add-tenant-branding-columns.xml` (NEW; replace `yyyyMMddHHmmss` with `date +"%Y%m%d%H%M%S"` at impl time)
  - `sboot/src/main/resources/db/changelog/db.changelog-master.yaml` (register)
- **Complexity:** S
- **Dependencies:** None
- **Description:** Single changeset adding 4 columns to `company`, 1 column to `profile`, creating `profanity_whitelist` table + index. Include `<rollback>` for all changes. Exact XML in plan.md "Liquibase Migration" section.

#### TASK-10 — `ProfanityWhitelist` entity + repository
- **Files:**
  - `backend/src/main/java/com/interviewme/moderation/profanity/model/ProfanityWhitelist.java`
  - `backend/src/main/java/com/interviewme/moderation/profanity/repository/ProfanityWhitelistRepository.java`
- **Complexity:** S
- **Dependencies:** TASK-9
- **Description:** JPA entity with fields per spec.md. Repo extends `JpaRepository`. Custom method: `@Query("select term from ProfanityWhitelist") Set<String> findAllTerms();`.

#### TASK-11 — Extend `Company` entity
- **Files:** `backend/src/main/java/com/interviewme/model/Company.java`
- **Complexity:** S
- **Dependencies:** TASK-9
- **Description:** Add 4 fields: `brandColor`, `heroImageUrl`, `tagline`, `agentName` with appropriate `@Column` annotations and lengths matching the migration.

#### TASK-12 — Extend `Profile` entity
- **Files:** `backend/src/main/java/com/interviewme/model/Profile.java`
- **Complexity:** S
- **Dependencies:** TASK-9
- **Description:** Add `agentName` field with `@Column(name = "agent_name", length = 30)`.

#### TASK-13 — `ProfanityDetectedException` + `InvalidContrastException`
- **Files:**
  - `backend/src/main/java/com/interviewme/moderation/profanity/ProfanityDetectedException.java`
  - `backend/src/main/java/com/interviewme/moderation/accessibility/InvalidContrastException.java`
- **Complexity:** S
- **Dependencies:** None
- **Description:** `ProfanityDetectedException` carries `field` (e.g. "agentName") + `detectedTerms`. `InvalidContrastException` carries `actualRatio` + `minimumRatio`. Both extend `RuntimeException` (`@ResponseStatus(BAD_REQUEST)` not used — `GlobalExceptionHandler` handles them explicitly so we can attach the structured fields).

#### TASK-14 — Extend `GlobalExceptionHandler`
- **Files:** `backend/src/main/java/com/interviewme/exceptions/GlobalExceptionHandler.java`
- **Complexity:** S
- **Dependencies:** TASK-13
- **Description:** Add `@ExceptionHandler(ProfanityDetectedException.class)` returning ProblemDetails 400 with `type, title, status, detail, field, detectedTerms`. Add `@ExceptionHandler(InvalidContrastException.class)` returning 400 with `actualRatio, minimumRatio`. Match spec AC-2 + AC-3 envelope shape.

#### TASK-15 — `ProfanityWhitelistController` (admin)
- **Files:** `backend/src/main/java/com/interviewme/controller/admin/ProfanityWhitelistController.java`
- **Complexity:** M
- **Dependencies:** TASK-5, TASK-10
- **Description:**
  - `@RequestMapping("/api/admin/profanity/whitelist")`, `@PreAuthorize("hasRole('ROLE_ADMIN')")`.
  - `GET /` paginated list.
  - `POST /` accepts `{term, reason}` (reason optional). Lowercases + trims term, persists, calls `profanityChecker.flushWhitelistCache()`. Logs at INFO with actor user_id + term + reason. Returns 201 with the entity.
  - `DELETE /{id}` → removes, flushes cache, logs. Returns 204.
  - Use `@Transactional` on the service path NOT the controller (per AGENTS.md). May need an internal `ProfanityWhitelistService` if service logic grows; otherwise a tiny `@Service` wrapper.

---

### Phase 2 — Backend integration (extend existing endpoints + DTOs)

#### TASK-16 [parallel] — Extend Company DTOs
- **Files:**
  - `backend/src/main/java/com/interviewme/dto/company/CompanyProfileDto.java`
  - `backend/src/main/java/com/interviewme/dto/company/CompanyUpdateRequest.java`
  - `backend/src/main/java/com/interviewme/dto/publiccompany/PublicCompanyResponse.java`
- **Complexity:** S
- **Dependencies:** TASK-11
- **Description:** Add 4 fields (`brandColor`, `heroImageUrl`, `tagline`, `agentName`) as nullable strings on all three DTOs. `CompanyUpdateRequest` should use Bean Validation: `@Pattern(regexp = "^#[0-9a-fA-F]{6}$") brandColor`, `@Size(max=80) tagline`, `@Size(max=30) agentName`, `@Pattern(regexp="^https://.+\\.(jpg|jpeg|png|webp)(\\?.*)?$", flags=CASE_INSENSITIVE) heroImageUrl`. Bean Validation runs BEFORE the service-level profanity/contrast checks.

#### TASK-17 [parallel] — Extend Profile DTOs
- **Files:**
  - `backend/src/main/java/com/interviewme/dto/profile/ProfileUpdateRequest.java`
  - `backend/src/main/java/com/interviewme/dto/profile/ProfileResponse.java`
  - `backend/src/main/java/com/interviewme/dto/publicprofile/PublicProfileResponse.java`
- **Complexity:** S
- **Dependencies:** TASK-12
- **Description:** Add nullable `agentName` (`@Size(max=30)`) on all three.

#### TASK-18 — Extend `CompanyService.updateProfile`
- **Files:** `backend/src/main/java/com/interviewme/service/CompanyService.java` (or `CompanyProfileService` if separated)
- **Complexity:** M
- **Dependencies:** TASK-5, TASK-6, TASK-13, TASK-16
- **Description:**
  - Inject `ProfanityChecker` and `AccessibilityValidator`.
  - Before persisting:
    1. If `req.brandColor != null`: `accessibilityValidator.isValidHex(...)` → 400; `meetsContrastAAAgainstWhite(...)` → throw `InvalidContrastException(actual, 4.5)`.
    2. If `req.tagline != null && !blank`: `profanityChecker.check(req.tagline)` → throw `ProfanityDetectedException("tagline", terms)`.
    3. If `req.agentName != null && !blank`: validate charset (regex `^[\p{L}\s'\-]+$` AND not digits/symbols-only AND not pure whitespace), then `profanityChecker.check(...)`.
    4. If `req.name != null` (also exists today as the company name) — re-check via `profanityChecker` (legacy data is grandfathered, but new updates ARE validated per spec Non-goals).
  - Tenant gate already enforced upstream (existing pattern); add explicit `company.tenantId == authenticatedUser.tenantId` check if not already present.
  - Log at INFO `{event: "branding_updated", tenant_id, user_id, fields: [<list-of-changed-fields>]}`. Do NOT log the actual values.

#### TASK-19 — Extend `ProfileService.update`
- **Files:** `backend/src/main/java/com/interviewme/service/ProfileService.java`
- **Complexity:** S
- **Dependencies:** TASK-5, TASK-13, TASK-17
- **Description:** If `req.agentName` provided, charset-validate + `profanityChecker.check(...)`. If Q2 lean is confirmed (validate `headline`), apply same check to `headline` updates.

#### TASK-20 — Extend `PublicCompanyService.getBySlug` mapping
- **Files:** `backend/src/main/java/com/interviewme/service/PublicCompanyService.java`
- **Complexity:** S
- **Dependencies:** TASK-16
- **Description:** Map the 4 new `Company` fields into `PublicCompanyResponse`. Verify the same DTO is also returned by the Wave-21 `/api/public/v1/companies/{slug}` path; if a separate response shape exists there, mirror the change.

#### TASK-21 — Update Sigma seed runner
- **Files:** `sboot/src/main/java/com/interviewme/seed/SigmaSoftwareSeedRunner.java`
- **Complexity:** S
- **Dependencies:** TASK-11
- **Description:** Null-safe writes for the new fields (`if (company.getBrandColor() == null) company.setBrandColor("#FF5722");` etc.) so doc edits in seed code propagate to fresh DBs but manual customizations on PROD survive restarts. Pre-fill: `brandColor = "#FF5722"` (Sigma orange-ish), `agentName = "Sigma Concierge"`, `tagline = "Software engineering, delivered."` Pick a reasonable default `heroImageUrl` or leave null.

---

### Phase 3 — Frontend (parallel-safe with Phase 4 tests)

#### TASK-22 [parallel] — Frontend types + API clients
- **Files:**
  - `frontend/src/types/company.ts`
  - `frontend/src/types/profile.ts`
  - `frontend/src/types/publicCompany.ts`
  - `frontend/src/api/companyApi.ts`
  - `frontend/src/api/profileApi.ts`
- **Complexity:** S
- **Dependencies:** TASK-16, TASK-17 (backend DTO shape)
- **Description:** Add the new fields to TypeScript types matching the backend Java records. No new API methods — existing `updateProfile` / `getProfile` carry the new fields through.

#### TASK-23 — `wcagContrast` utility
- **Files:** `frontend/src/utils/wcagContrast.ts`
- **Complexity:** S
- **Dependencies:** None
- **Description:** Mirror of `AccessibilityValidator` in TS: `hexToRgb`, `relativeLuminance`, `contrastRatio`, `meetsAA`. Used for live red/green indicator on the brand-color picker.

#### TASK-24 — Frontend profanity mirror
- **Files:**
  - `frontend/src/utils/profanityChecker.ts`
  - `frontend/src/utils/profanity-words.json` (bundled at build time from backend `en.txt` + `pt-BR.txt`; build-script copies + JSONifies — or hand-mirror at first, automate later)
- **Complexity:** M
- **Dependencies:** TASK-1, TASK-2
- **Description:** Lazy-loaded module (`async () => import('./profanity-words.json')`) returning `{check(text): {clean, detectedTerms}}`. Same Levenshtein-1 logic as backend. Used for inline UX feedback. NOT a security gate — backend remains authoritative.

#### TASK-25 — Extend `CompanyProfilePage` with branding section
- **Files:** `frontend/src/pages/CompanyProfilePage.tsx`
- **Complexity:** M
- **Dependencies:** TASK-22, TASK-23, TASK-24
- **Description:**
  - Add a new "Branding" `<Paper>` section after the existing form `<Grid>`.
  - **Brand color row**: `<input type="color" />` + `TextField` (manual hex entry) wired together. Live `wcagContrast.meetsAA` check; show red `Alert` if fails. Save button disabled while invalid.
  - **Tagline row**: `TextField` `inputProps={{ maxLength: 80 }}`, helperText showing char count. Live `profanityChecker.check` on blur shows yellow `Alert`.
  - **Hero banner row**: `TextField`, helperText about HTTPS + extensions. Below it, an `<img>` preview hidden on `onError`.
  - **Agent name row**: `TextField` `inputProps={{ maxLength: 30 }}`, helperText about where it appears. Live profanity check.
  - Wire all 4 into the existing `formData` state + `handleSubmit` (mutation already calls `companyApi.updateProfile` which now carries the fields).
  - On 400 from backend: parse ProblemDetails, render error appropriate (profanity → "We can't accept that — pick a different name"; contrast → "Color too light, try a darker shade"; invalid hex / URL → field-level helperText).
  - Add `data-testid` attributes per spec "Test IDs" list.

#### TASK-26 — Extend `SettingsPage` with agent-name section
- **Files:** `frontend/src/pages/SettingsPage.tsx`
- **Complexity:** S
- **Dependencies:** TASK-22, TASK-24
- **Description:** Add a small `<Paper>` section in the Public/Profile tab: "AI Assistant Name" `TextField` `maxLength=30`, helperText "What visitors see on /p/{your-slug} when chatting." Live profanity check. Persists via existing `profileApi.update`.

#### TASK-27 — Extend `PublicCompanyPage` with branding render
- **Files:** `frontend/src/pages/PublicCompanyPage.tsx`
- **Complexity:** M
- **Dependencies:** TASK-22
- **Description:**
  - If `company.heroImageUrl`: hero `<Paper>` gets `sx.backgroundImage = url(...)` with a dark overlay scrim for legibility.
  - If `company.brandColor`: hero `<Paper>` gets `sx.borderTop = "4px solid <color>"` and the `<Avatar>` gets `bgcolor: brandColor`.
  - If `company.tagline`: render as `<Typography variant="subtitle1" color="text.secondary">` directly under the company name.
  - Add fallback: `onError` on the background image switches to a CSS gradient.
  - Add `data-testid="public-company-hero-banner"`, `data-testid="public-company-tagline"`.

#### TASK-28 — Extend `PublicJobPage` with branding props
- **Files:** `frontend/src/pages/PublicJobPage.tsx`
- **Complexity:** S
- **Dependencies:** TASK-22, TASK-29
- **Description:**
  - Pass the `company.brandColor` + `company.agentName` (already in JobPostingDto via Wave 4 cross-link, may need additional hop) down to `<JobFitChatWidget agentName={...} brandColor={...} />`.
  - Apply CTA hover background uses `brandColor` if present (CSS-in-JS via `sx`).

#### TASK-29 — Extend `JobFitChatWidget` with agent name + brand color
- **Files:** `frontend/src/components/public-job/JobFitChatWidget.tsx`
- **Complexity:** S
- **Dependencies:** None (pure props addition)
- **Description:**
  - Add optional props `agentName?: string`, `brandColor?: string`.
  - Header `<Stack>` `bgcolor` uses `brandColor || 'primary.main'`.
  - Title rendering: `agentName ? t('chat.titleWithAgent', { agentName }) : t('chat.title', { jobTitle })`.
  - Loading state: `agentName ? t('chat.thinkingNamed', { agentName }) : t('chat.thinking')`.
  - Backwards compatible — both new props are optional.

#### TASK-30 — Extend candidate `ChatWidget` with agent name
- **Files:** `frontend/src/components/chat/ChatWidget.tsx`
- **Complexity:** S
- **Dependencies:** None
- **Description:** Same shape as TASK-29 but on `/p/:slug`. Default fallback chain: `agentName` → `${firstName}'s AI` → `"AI Assistant"`. Receive `agentName` and `firstName` as props from the `PublicProfilePage` host.

#### TASK-31 [parallel] — i18n keys (en + pt-BR lockstep)
- **Files:**
  - `frontend/src/locales/en/company-profile.json`
  - `frontend/src/locales/pt-BR/company-profile.json`
  - `frontend/src/locales/en/settings.json`
  - `frontend/src/locales/pt-BR/settings.json`
  - `frontend/src/locales/en/public-company.json`
  - `frontend/src/locales/pt-BR/public-company.json`
  - `frontend/src/locales/en/public-job.json`
  - `frontend/src/locales/pt-BR/public-job.json`
- **Complexity:** S
- **Dependencies:** TASK-25 through TASK-30 (so we know exact keys consumed)
- **Description:** Add all branding-related keys per spec "i18n new keys" list. Both languages MUST land in the same commit (lockstep rule).

---

### Phase 4 — Tests (parallel-safe with Phase 3)

#### TASK-32 [parallel] — Integration test: company branding update
- **Files:** `backend/src/test/java/com/interviewme/integration/CompanyBrandingUpdateIntegrationTest.java`
- **Complexity:** M
- **Dependencies:** TASK-18, TASK-14
- **Description:** `@SpringBootTest` covering all branding-write paths. Exact cases listed in plan.md "Integration tests".

#### TASK-33 [parallel] — Integration test: profile agent name
- **Files:** `backend/src/test/java/com/interviewme/integration/ProfileAgentNameIntegrationTest.java`
- **Complexity:** S
- **Dependencies:** TASK-19, TASK-14
- **Description:** Cases: happy path, profanity reject, cross-user 403.

#### TASK-34 [parallel] — Integration test: admin whitelist
- **Files:** `backend/src/test/java/com/interviewme/integration/ProfanityWhitelistAdminIntegrationTest.java`
- **Complexity:** S
- **Dependencies:** TASK-15
- **Description:** ROLE_ADMIN POSTs allowlist entry → COMPANY_ADMIN save with the previously-flagged term succeeds. Non-admin POST → 403.

#### TASK-35 — E2E test: tenant branding flow
- **Files:** `e2e/src/tests/branding/tenant-branding.spec.ts`
- **Complexity:** M
- **Dependencies:** TASK-25, TASK-26, TASK-27, TASK-28, TASK-29, TASK-30, TASK-31
- **Description:** Playwright spec covering AC-1, AC-2, AC-3, AC-6, AC-11, AC-12. Uses Sigma admin fixture + a fresh USER fixture (created in `beforeAll`). Run against DEV: `TEST_ENV=dev npx playwright test branding/tenant-branding.spec.ts`.

---

### Phase 5 — Deploy (sequential after Phase 4)

#### TASK-36 — Bump version
- **Files:**
  - `gradle.properties` → `appVersion=1.45.0` (or whatever the next minor slot is at deploy time — see implementer note below)
  - `frontend/package.json` → `"version": "1.45.0"`
- **Complexity:** S
- **Dependencies:** All previous
- **Description:** PROD is currently v1.42.0 (Wave 24 BYOK). If Wave 25 (PKCE+MCP) ships as v1.43.0 first AND Wave 26 (Google OAuth) ships as v1.44.0 first, this becomes v1.45.0. If this lands earlier in the queue, take the next available slot. Implementer picks at deploy time.

#### TASK-37 — Build Docker image
- **Files:** N/A (uses `bash buildImage.sh`)
- **Complexity:** S
- **Dependencies:** TASK-36
- **Description:** `cd interview-me-prj && bash buildImage.sh`. Confirm image tagged with the new version.

#### TASK-38 — Deploy to DEV
- **Files:** N/A
- **Complexity:** S
- **Dependencies:** TASK-37
- **Description:** `cd interview-me-prj/others/docker && docker compose up -d`. Verify `/actuator/health` green. Run smoke E2E: `cd e2e && TEST_ENV=dev npm run test:smoke`. Run new branding spec: `npx playwright test branding/tenant-branding.spec.ts`.

#### TASK-39 — Smoke verification on DEV
- **Files:** N/A
- **Complexity:** S
- **Dependencies:** TASK-38
- **Description:** Manually verify on `https://dev-apps.fhgomes.com/interviewme-app/`:
  - Login as Sigma admin, navigate `/company/profile`, set brand color `#FF5722`, agent name "Sigma Concierge", tagline.
  - Navigate `/companies/sigma-software-group` → assert visible color, tagline, agent name in chat widget.
  - Navigate `/jobs/senior-fullstack-typescript-sigma` → assert chat widget header reads "Talk to Sigma Concierge".
  - Try to save agent name "FuckYou" → see friendly rejection.
  - Try yellow color `#FFFF00` → see contrast rejection.

#### TASK-40 — Commit + push
- **Files:** All changed
- **Complexity:** S
- **Dependencies:** TASK-39
- **Description:** Commit message: `feat: tenant branding + custom AI agent name (Wave 27)`. Multi-line body covering: branding fields added to Company, agentName on Profile, ProfanityChecker + AccessibilityValidator services, admin whitelist endpoint, frontend branding section + chat widget i18n. Push to origin main.

#### TASK-41 — Deploy to PROD (REQUIRES USER APPROVAL)
- **Files:** N/A
- **Complexity:** S
- **Dependencies:** TASK-40 + Fernando's explicit approval
- **Description:** **DO NOT proceed without explicit "yes go to prod" from Fernando.** When approved: `cd interview-me-prj && IM_APP_VERSION=1.45.0 docker compose up -d`. Verify `/actuator/health` on PROD. Spot-check Sigma's `/companies/sigma-software-group` to confirm seed-set defaults render.

#### TASK-42 — Update project-overview.md
- **Files:** `.specify/memory/project-overview.md`
- **Complexity:** S
- **Dependencies:** TASK-41
- **Description:** Bump document version to `2.4.0`. Update "Current Version" line. Move Wave 27 from in-flight (this spec) to "Shipped" section. Document the 4 branding fields, agent-name surfaces, profanity gate, admin whitelist.

---

## Dependency Graph

```
Phase 0 (TASK-1, TASK-2 [parallel])
        ↓
TASK-3, TASK-4 [parallel]
        ↓
TASK-9 (migration) → TASK-10 (whitelist entity/repo)
                                 ↓
                           TASK-5 (ProfanityChecker)
                                 ↓
TASK-6 (Validator) ─────────────┤
                                 ↓
                        TASK-7, TASK-8 [parallel unit tests]
                                 ↓
TASK-11, TASK-12 (entities) [parallel after TASK-9]
                                 ↓
TASK-13 (exceptions) → TASK-14 (handler)
                                 ↓
TASK-15 (admin controller)
                                 ↓
Phase 2: TASK-16, TASK-17 [parallel] → TASK-18, TASK-19 [parallel] → TASK-20, TASK-21 [parallel]
                                 ↓
Phase 3: TASK-22 → TASK-23, TASK-24 [parallel] → TASK-25, TASK-26, TASK-27, TASK-28, TASK-29, TASK-30 [all parallel] → TASK-31 (i18n)
                                 ↓ (parallel with Phase 4)
Phase 4: TASK-32, TASK-33, TASK-34 [parallel] → TASK-35 (E2E, after Phase 3 done)
                                 ↓
Phase 5: TASK-36 → TASK-37 → TASK-38 → TASK-39 → TASK-40 → TASK-41 (USER APPROVAL) → TASK-42
```

## Estimated wall-clock

- Phase 0: ~4-5h (word list curation is the slowest)
- Phase 1: ~4h
- Phase 2: ~3h
- Phase 3: ~6h (frontend + i18n is the bulk)
- Phase 4: ~3h
- Phase 5: ~2h (assuming smoke clean first try)

**Total:** ~22-23h, achievable in 2-3 days of focused work by one implementer; ~1.5 days with parallel agents on Phases 0+1 and Phases 3+4.
