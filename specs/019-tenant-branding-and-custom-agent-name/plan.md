# Implementation Plan: Tenant Branding & Custom AI Agent Name

**Feature ID:** 019
**Created:** 2026-05-06
**Spec:** `specs/019-tenant-branding-and-custom-agent-name/spec.md`
**Target wave:** Wave 27 (v1.45.0)

---

## Approach

Extend `Company` (4 fields) + `Profile` (1 field) for branding, add a new `profanity_whitelist` table for admin overrides, ship two stateless validation services (`ProfanityChecker` + `AccessibilityValidator`), and surface everything through existing controllers (`CompanyController.updateProfile`, `ProfileController.update`, `PublicCompanyController.getBySlug`) plus one new admin controller. Frontend extends `CompanyProfilePage`, `SettingsPage`, the two public pages, and the two chat widgets — no new top-level routes.

The two validation services are deliberately small + side-effect-free. They take strings, return verdicts, never touch the DB except `ProfanityChecker` reading the whitelist on `@Scheduled` cache refresh. This matches the constitutional "max 500 LOC per service" principle and keeps both easy to unit-test in isolation.

## Modules Touched

### Backend
- `backend/src/main/java/com/interviewme/moderation/profanity/` — NEW package
  - `ProfanityChecker.java`
  - `Levenshtein.java`
  - `ProfanityCheckResult.java` (record)
  - `ProfanityDetectedException.java`
  - `model/ProfanityWhitelist.java`
  - `repository/ProfanityWhitelistRepository.java`
- `backend/src/main/java/com/interviewme/moderation/accessibility/AccessibilityValidator.java` — NEW
- `backend/src/main/java/com/interviewme/moderation/accessibility/InvalidContrastException.java` — NEW
- `backend/src/main/resources/moderation/profanity/en.txt` — NEW resource
- `backend/src/main/resources/moderation/profanity/pt-BR.txt` — NEW resource
- `backend/src/main/java/com/interviewme/controller/admin/ProfanityWhitelistController.java` — NEW
- `backend/src/main/java/com/interviewme/model/Company.java` — EXTEND (4 fields)
- `backend/src/main/java/com/interviewme/model/Profile.java` — EXTEND (1 field)
- `backend/src/main/java/com/interviewme/service/CompanyService.java` — EXTEND `updateProfile`
- `backend/src/main/java/com/interviewme/service/ProfileService.java` — EXTEND `update`
- `backend/src/main/java/com/interviewme/service/PublicCompanyService.java` — EXTEND DTO mapping
- `backend/src/main/java/com/interviewme/dto/company/CompanyProfileDto.java` — EXTEND
- `backend/src/main/java/com/interviewme/dto/company/CompanyUpdateRequest.java` — EXTEND
- `backend/src/main/java/com/interviewme/dto/profile/ProfileUpdateRequest.java` — EXTEND
- `backend/src/main/java/com/interviewme/dto/profile/ProfileResponse.java` — EXTEND
- `backend/src/main/java/com/interviewme/dto/publiccompany/PublicCompanyResponse.java` — EXTEND (4 fields)
- `backend/src/main/java/com/interviewme/dto/publicprofile/PublicProfileResponse.java` — EXTEND (1 field)
- `backend/src/main/java/com/interviewme/exceptions/GlobalExceptionHandler.java` — EXTEND (2 new handlers)
- `sboot/src/main/resources/db/changelog/yyyyMMddHHmmss-add-tenant-branding-columns.xml` — NEW migration
- `sboot/src/main/resources/db/changelog/db.changelog-master.yaml` — registration
- `sboot/src/main/java/com/interviewme/seed/SigmaSoftwareSeedRunner.java` — EXTEND null-safe writes

### Frontend
- `frontend/src/pages/CompanyProfilePage.tsx` — EXTEND with branding section
- `frontend/src/pages/SettingsPage.tsx` — EXTEND with agent-name section
- `frontend/src/pages/PublicCompanyPage.tsx` — EXTEND hero rendering
- `frontend/src/pages/PublicJobPage.tsx` — EXTEND CTA + chat widget props
- `frontend/src/components/public-job/JobFitChatWidget.tsx` — EXTEND header + loading
- `frontend/src/components/chat/ChatWidget.tsx` — EXTEND header
- `frontend/src/api/companyApi.ts` — EXTEND types
- `frontend/src/api/profileApi.ts` — EXTEND types
- `frontend/src/types/company.ts` — EXTEND
- `frontend/src/types/profile.ts` — EXTEND
- `frontend/src/types/publicCompany.ts` — EXTEND
- `frontend/src/utils/wcagContrast.ts` — NEW
- `frontend/src/utils/profanityChecker.ts` — NEW (frontend mirror)
- `frontend/src/utils/profanity-words.json` — NEW (bundled lists, lazy-loaded)
- `frontend/src/locales/en/company-profile.json` — EXTEND keys
- `frontend/src/locales/pt-BR/company-profile.json` — EXTEND keys
- `frontend/src/locales/en/settings.json` — EXTEND
- `frontend/src/locales/pt-BR/settings.json` — EXTEND
- `frontend/src/locales/en/public-company.json` — EXTEND
- `frontend/src/locales/pt-BR/public-company.json` — EXTEND
- `frontend/src/locales/en/public-job.json` — EXTEND keys (`chat.titleWithAgent`, `chat.thinkingNamed`)
- `frontend/src/locales/pt-BR/public-job.json` — EXTEND

### Tests
- `backend/src/test/java/com/interviewme/moderation/profanity/ProfanityCheckerTest.java` — NEW
- `backend/src/test/java/com/interviewme/moderation/accessibility/AccessibilityValidatorTest.java` — NEW
- `backend/src/test/java/com/interviewme/integration/CompanyBrandingUpdateIntegrationTest.java` — NEW
- `backend/src/test/java/com/interviewme/integration/ProfileAgentNameIntegrationTest.java` — NEW
- `e2e/src/tests/branding/tenant-branding.spec.ts` — NEW

## API Contracts

### Extended: `PUT /api/v1/company/profile` (existing)

Request body adds 4 optional fields:
```json
{
  "name": "Sigma Software Group",
  "brandColor": "#FF5722",
  "heroImageUrl": "https://cdn.sigma.com/banner.jpg",
  "tagline": "Payments without friction",
  "agentName": "Sigma Concierge",
  "...": "existing fields preserved"
}
```

Response: same shape as today + the 4 fields echoed back.

Errors:
- `400` profanity: ProblemDetails `{type: ".../problems/profanity-detected", field: "agentName", detectedTerms: ["fuck"]}`
- `400` contrast: ProblemDetails `{type: ".../problems/insufficient-contrast", actualRatio: 1.07, minimumRatio: 4.5}`
- `400` invalid hex shape: `{type: ".../problems/invalid-color-format", detail: "Brand color must be #RRGGBB"}`
- `400` invalid hero URL: `{type: ".../problems/invalid-image-url", detail: "Must be HTTPS and end in .jpg/.jpeg/.png/.webp"}`
- `403` cross-tenant write attempt
- `400` agent name too long / wrong charset

### Extended: `PUT /api/v1/profile/me` (existing)

Request body adds optional `agentName` (single field).
Errors: same `400 profanity-detected` shape.

### Extended: `GET /api/public/companies/{slug}` (existing) and `GET /api/public/v1/companies/{slug}` (Wave 21)

Response gains 4 fields (`brandColor`, `heroImageUrl`, `tagline`, `agentName`). All optional, null when not set. Backward-compatible — existing clients that don't know the new fields just ignore them.

### NEW: `POST /api/admin/profanity/whitelist`

`@PreAuthorize("hasRole('ROLE_ADMIN')")`.

Request:
```json
{ "term": "scunthorpe", "reason": "English town, false-positive on Levenshtein" }
```

Response 201:
```json
{ "id": 7, "term": "scunthorpe", "addedByUserId": 1, "addedAt": "2026-05-06T...", "reason": "..." }
```

Side effect: in-memory `ProfanityChecker` whitelist cache flushed on the same request (no eventual-consistency window).

### NEW: `GET /api/admin/profanity/whitelist`

Paginated list. Same auth.

### NEW: `DELETE /api/admin/profanity/whitelist/{id}`

204 on success. Cache flushed. Audit-logged.

## Liquibase Migration

Single changeset `yyyyMMddHHmmss-add-tenant-branding-columns.xml` (use `date +"%Y%m%d%H%M%S"` at implementation time):

```xml
<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog
    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
    http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-4.20.xsd">

    <changeSet id="20260506-tenant-branding-1" author="claude">
        <addColumn tableName="company">
            <column name="brand_color" type="VARCHAR(7)"/>
            <column name="hero_image_url" type="VARCHAR(500)"/>
            <column name="tagline" type="VARCHAR(80)"/>
            <column name="agent_name" type="VARCHAR(30)"/>
        </addColumn>
        <addColumn tableName="profile">
            <column name="agent_name" type="VARCHAR(30)"/>
        </addColumn>
        <createTable tableName="profanity_whitelist">
            <column name="id" type="BIGSERIAL">
                <constraints primaryKey="true" nullable="false"/>
            </column>
            <column name="term" type="VARCHAR(64)">
                <constraints nullable="false" unique="true"/>
            </column>
            <column name="added_by_user_id" type="BIGINT">
                <constraints nullable="false" foreignKeyName="fk_profanity_whitelist_user"
                             referencedTableName="users" referencedColumnNames="id"/>
            </column>
            <column name="added_at" type="TIMESTAMPTZ" defaultValueComputed="now()">
                <constraints nullable="false"/>
            </column>
            <column name="reason" type="VARCHAR(256)"/>
        </createTable>
        <createIndex tableName="profanity_whitelist" indexName="idx_profanity_whitelist_term">
            <column name="term"/>
        </createIndex>

        <rollback>
            <dropIndex tableName="profanity_whitelist" indexName="idx_profanity_whitelist_term"/>
            <dropTable tableName="profanity_whitelist"/>
            <dropColumn tableName="profile" columnName="agent_name"/>
            <dropColumn tableName="company">
                <column name="brand_color"/>
                <column name="hero_image_url"/>
                <column name="tagline"/>
                <column name="agent_name"/>
            </dropColumn>
        </rollback>
    </changeSet>
</databaseChangeLog>
```

Register in `db.changelog-master.yaml`:
```yaml
- include:
    file: db/changelog/yyyyMMddHHmmss-add-tenant-branding-columns.xml
```

## Performance & Security

### Profanity check perf
- Word lists loaded once at startup into `Set<String>` (HashSet). ~350 entries total. Memory footprint negligible (<5KB).
- Whitelist refreshed via `@Scheduled(fixedDelay = 5min)` plus a synchronous flush on POST/DELETE so the next request sees it.
- Per-call cost: tokenize input (split on whitespace + punctuation) → for each token, O(1) HashSet lookup + O(N×M) sliding Levenshtein-1 against word list (capped early via length-difference shortcut). N = list size (~350), M = token length. For typical input strings (≤30 chars, ≤6 tokens), end-to-end <2ms.
- Frontend mirror: word lists bundled as JSON, ~5KB gzipped. Lazy-loaded on first form interaction (NOT in initial page bundle). Same Levenshtein logic in TS.

### WCAG contrast perf
- Pure math: parse hex → 3 sRGB channels → relative luminance → contrast ratio. <0.1ms. No allocation.

### Security
- **Hero image URL** — NOT proxied / fetched server-side (no SSRF surface). Validated by REGEX shape only (`^https://.+\.(jpg|jpeg|png|webp)(\?.*)?$`, case-insensitive). Bandwidth and content concerns are the company's call. Frontend renders via `<img src>`; CSP rules already restrict `img-src`.
- **SVG explicitly excluded** from allowed extensions — SVG can carry inline JavaScript (XSS). Locked.
- **Brand color** — strict `^#[0-9a-fA-F]{6}$` shape. Rejects `#RGB`, `rgba()`, named colors, anything else. Eliminates injection of CSS-injection vectors.
- **Profanity word lists** — resource files; not secrets; OK to be in the JAR. Frontend mirror is intentionally identical (same lists). The "obscurity" loss is minimal — `bad-words` source is public anyway.
- **`profanity_whitelist` table** — admin-only writes, audit-logged. Reads cached in-memory (no public exposure). Can be inspected only via the admin UI.
- **Multi-tenant gate** on `PUT /api/v1/company/profile` — existing `@PreAuthorize("hasRole('COMPANY_ADMIN')")` + service-layer `company.tenantId == authenticatedUser.tenantId` check (locked pattern from `LeadsService.updateStatus`).

## Test Strategy

### Unit tests (backend)

`ProfanityCheckerTest` — covers:
- Literal match: `"FuckYou"` → detected
- Whole-word boundary: `"Scunthorpe"` → clean (no substring match for "cunt")
- Multi-word: `"Sigma Concierge"` → clean
- Levenshtein-1 fuzzy: `"sh1t"` → detected (matches "shit"); `"f@ck"` → detected
- Levenshtein-2 NOT detected: `"shoot"` → clean (distance 2 from "shit")
- Whitelist override: pre-load whitelist with `"fuckable"` → save `"fuckable"` returns clean
- Multilingual: `"merda"` (PT-BR list) → detected even when called from English-locale context
- Unicode-safe: `"Müller"` → clean
- Empty / null input → clean
- All-uppercase: `"FUCK"` → detected (case-insensitive)
- Punctuation-stripped: `"fuck."` → detected; `"fuck!"` → detected

`AccessibilityValidatorTest` — covers:
- Pure black `#000000` against white → ratio 21:1, passes
- Pure white `#FFFFFF` against white → ratio 1:1, fails
- Material Blue `#1976D2` → ~4.6:1, passes
- Yellow `#FFFF00` → ~1.07:1, fails
- `meetsContrastAA(null, ...)` returns true (no color = no validation needed)
- `isValidHex` rejects `#RGB`, `rgba(...)`, `red`, `not-a-hex`, returns true for `#1976D2`

### Integration tests (backend, `@SpringBootTest`)

`CompanyBrandingUpdateIntegrationTest`:
- Login as Sigma admin → PUT branding fields → 200 → re-fetch → assert persisted
- PUT brandColor `#FFFF00` → 400 with `actualRatio` field
- PUT agentName `"FuckYou"` → 400 with `detectedTerms`
- PUT heroImageUrl `"http://insecure.com/x.jpg"` → 400
- PUT heroImageUrl `"https://cdn.x.com/x.svg"` → 400 (SVG excluded)
- Cross-tenant: tenant-A admin PUTs branding on tenant-B's company id → 403

`ProfileAgentNameIntegrationTest`:
- Login as USER → PUT agentName `"Bruno's Bot"` → 200
- PUT agentName `"DickBot"` → 400
- Cross-user: user-A token tries to update user-B's profile → 403 (existing gate, regression-tested)

### E2E tests (Playwright, `e2e/`)

`branding/tenant-branding.spec.ts` covers AC-1, AC-2, AC-3, AC-6, AC-8, AC-11, AC-12 end-to-end against DEV. Uses two test fixtures: Sigma admin + a fresh USER. ROLE_ADMIN test uses a seeded admin account if available; otherwise the AC-8 path is covered by an integration test instead of E2E.

## Rollout

1. Land on DEV via `cd interview-me-prj/others/docker && docker compose up -d`.
2. Sigma admin (test fixture) sets brand color `#FF5722`, agent name "Sigma Concierge", tagline. Verify `/companies/sigma-software-group` and `/jobs/senior-fullstack-typescript-sigma` render correctly.
3. Run `e2e/src/tests/branding/tenant-branding.spec.ts` — must pass.
4. Run `npm run test:smoke` against DEV — must pass.
5. Soft-launch on PROD: ship the version, leave `Company.brand_color`/`agent_name` etc. NULL by default. Existing pages render exactly as today (default fallbacks). Monitor for 7 days:
   - WCAG rejection rate
   - Profanity rejection rate
   - Hero banner load failure rate (client-side `<img onerror>` log)
   - Any 500 errors on the new endpoints
6. After 7 days clean, write a "tip" notification or in-app banner inviting COMPANY_ADMINs to "Customize your branding" — drives discovery.
7. If profanity false-positive rate > 5%, allowlist case-by-case via the admin path; if it stays high, tune the word list resource files (small change, no migration).
8. Wave 28 backlog: file upload for hero/logo, per-job CTA copy, optional headline back-validation.

## Decision points / open questions

The 5 open questions from `spec.md` need Fernando answers before implementation:

1. **Q1 (brand color on /p/:slug?)** — Lean: NO. Affects scope of `PublicProfileResponse` DTO.
2. **Q2 (validate Profile.headline too?)** — Lean: YES include in v1; one extra service call. Affects scope of `ProfileService.update` validation block.
3. **Q3 (per-job vs per-company agent name?)** — Lean: per-company only. Affects `Job` entity (no change needed) and chat widget data flow.
4. **Q4 (audit log term in plaintext?)** — Lean: YES. Affects audit log row shape.
5. **Q5 (UI shows detected_terms?)** — Lean: NO, generic message; terms in API response only for support/debug. Affects frontend rejection rendering.

Resolution of these does NOT change the file list or migration shape — only behavior nuances. Implementation can start with the leans and adjust if any answer flips.
