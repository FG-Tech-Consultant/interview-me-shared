# Feature Specification: Tenant Branding & Custom AI Agent Name

**Feature ID:** 019
**Status:** Proposed (5 open Qs pending Fernando — leans provided)
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 0.1.0
**Target wave:** Wave 27 (v1.45.0 minor — slot depends on landing order vs. Waves 25 & 26)
**Related:**
- Wave 24 BYOK (PROD v1.42.0) — same envelope-style "extend Settings tab" UX precedent
- Wave 21 Public API (`GET /api/public/v1/companies/{slug}`) — returns the new branding fields too
- Spec 015 (`015-public-apis-oauth2`) — ProblemDetails error contract reused

---

## Design Notes

This spec was scoped with explicit design + buzz thinking before the requirements were locked. What follows is the brainstorm output — the reasoning behind each include / exclude.

### What we're really shipping

Two complementary features, gated by ONE moderation primitive:

1. **Tenant branding** on the public surfaces a candidate hits FIRST (`/companies/:slug`, `/jobs/:slug`). Goal: cohesion + "this is a real company, not a stock template" perceived-quality jump.
2. **Custom AI agent name** for BOTH company tenants (rename the recruiter chat agent) AND individual professionals (rename the AI assistant on `/p/:slug`). Goal: "feels tailored, not stock," reinforces the brand from #1 for companies, gives individuals the same mini-personalization win.
3. **Profanity filter** as the uniform gate on all public-facing name-like fields. Both companies AND individuals run through the same `ProfanityChecker` — same UX, same word lists, same admin override mechanism. Reputation risk is symmetric: a developer naming their bot "DickBot" is as bad for the platform as a company named "FuckYou Inc".

### Branding scope — what's in, what's out, why

**INCLUDED (4 items):**

- **Brand color (hex, single primary)** — used as accent on the company hero card, JobFitChatWidget header bar, and the Apply CTA hover state on `/jobs/:slug`. WCAG AA contrast against white text MUST be enforced (≥4.5:1) — frontend pre-validates, backend authoritatively re-validates. Reject low-contrast colors. Single color is the right grain — full theming (multiple colors, dark mode override) is brittle.
- **Hero banner image URL (1200×300-ish)** — optional background image of the `/companies/:slug` hero. URL-stored, not proxied (no CDN cost). Biggest single perceived-quality jump per dollar of effort. Failed loads gracefully fall back to a default gradient (no broken image).
- **Tagline (≤80 chars, plain text)** — 1-line under the company name on hero. Already have `description` (long Markdown); tagline is the single-breath positioning line. Cosmetic but signals identity ("Sigma — payments without the friction"). Filtered by ProfanityChecker.
- **Agent name (≤30 chars)** — the centerpiece of the second feature. Gates: ProfanityChecker, Unicode-letters + apostrophe + hyphen + spaces only, NO emojis in v1, NOT digits-only / symbols-only.

**EXCLUDED (deliberately):**

- **File upload for logo** — `Company.logoUrl` already exists and works (Sigma uses Clearbit). URL is enough for v1. File upload is a well-understood follow-up (S3, validation, image optimization) — defer to a dedicated wave if pain emerges. Listed in the Wave 11+ marketplace polish backlog already.
- **Multi-color theming / dark-mode override** — every theme variable adds a chance for accessibility failures. Single primary color is the 80/20.
- **Custom fonts** — accessibility nightmare (WOFF2 hosting, fallback chains, language-script support for pt-BR/EN). Hard no.
- **Background patterns / animations** — anti-quality. Bans them explicitly so we don't get asked again.
- **Per-job custom CTA copy** ("Apply to Sigma" vs generic "Apply") — useful but a per-job override is more useful than a per-company default. Defer to a focused job-form polish wave.
- **Custom domain** (`sigma.fhgomes.com`) — DNS infra work, different problem. Defer.
- **Custom email templates** (recruiter outreach reply) — cross-cutting; touches every email path. Defer.
- **Branding on `/p/:slug`** — individual professional pages. The dev-side personalization in v1 is **agent name only**. Devs don't have logos / brand colors to begin with; cluttering their public profile with a brand-color picker is feature creep.

### Agent name scope — defaults, surfaces, char rules

**Surfaces where the name appears:**
- Chat widget header ("Talk to **Sigma Concierge**")
- Empty-state quick-prompt block ("**Sigma Concierge** can help with...")
- Loading state ("**Sigma Concierge** is thinking...")
- The candidate-side `ChatWidget` on `/p/:slug` mirrors all three surfaces using `Profile.agentName`
- NOT in email subject lines (out of scope; cross-cutting)
- NOT in the chat message bubbles themselves (the assistant role icon is enough — embedding the name in every bubble is noise)

**Defaults (when user hasn't set one):**
- Company tenant on `/companies/:slug` & `/jobs/:slug`: `"{CompanyName}"` (e.g. "Talk to Sigma" instead of "Talk to AI Assistant"). Already a sensible default.
- Individual on `/p/:slug`: `"{firstName}'s AI"` (derived from `Profile.fullName.split(' ')[0]`). Some chat widgets already do something close — verify and align.

**Character rules:**
- Length: 1–30 chars (UI display). 30 is generous; 20 is the visual sweet spot but let users go to 30.
- Allowed: Unicode letters (`\p{L}`), spaces, apostrophes (`'`), hyphens (`-`). Reject digits-only or symbols-only ("123", "!!!"). Reject pure whitespace.
- NO emojis in v1 — display layout risks (variable-width fonts, dropped glyphs, accessibility readers spelling out emoji names mid-sentence). Add post-launch if requested.
- Profanity-filtered (uniform gate, see below).

### Profanity filter — uniform gate, fuzzy match, override mechanism

**Surfaces gated:**
- `Company.name` (legacy data NOT retroactively blocked; only validated on UPDATE/INSERT going forward)
- `Company.tagline` (new field, always validated)
- `Company.agentName` (new field, always validated)
- `Profile.agentName` (new field, always validated)
- We **defer** retroactive validation of existing fields like `User.firstName`, `User.lastName`, `Profile.headline` — those existed pre-Wave 27 and back-validating risks locking out users mid-session. New updates to those fields will optionally route through the same checker as a follow-up after monitoring false-positive rate on the new fields for 30 days.

**What the filter does:**
- Two word lists in resources: `en.txt` (~200 words, curated subset of `bad-words/lib/lang.json` minus genuinely-ambiguous terms like "ass" — false positive on "passionate", "harassment"), `pt-BR.txt` (~150 words, community-curated). Both checked on every save (we don't sniff locale — public-facing name is ambiguous about author language).
- **Word-boundary match only** — "Scunthorpe" must NOT trigger on the "cunt" substring. Java regex `\b` + lowercased token compare against HashSet.
- **Levenshtein-1 fuzzy match** — catches simple substitutions ("f@ck", "sh1t", "fcuk"). Distance > 1 is too noisy (false positive rate explodes). Implemented via sliding-window check on each token.
- **Returns ProblemDetails 400** with `error="profanity_detected"`, `detected_terms: ["fuck", "you"]` so the UI can show the user what tripped the filter and they can retry. Don't auto-strip — that's lossy and rude.
- **Admin override (allowlist)**: `ROLE_ADMIN` can `POST /api/admin/profanity/whitelist {term}` to permanently allowlist a specific term that was incorrectly flagged. Stored in a new `profanity_whitelist` table. Audit-logged (who added, when, reason). Rare path — used for legitimate names like "Scunthorpe" if Levenshtein false-positives them, or surnames that collide with profanity in another language.

**What the filter does NOT do:**
- No private fields (notes, descriptions, story bodies). Only public-facing name-like fields.
- No exposing the full word list as an API endpoint (mild security-through-obscurity but at least don't actively help circumvention).
- No retroactive sweep + ban of legacy data (different problem; would need a moderation dashboard).
- No frontend-only enforcement — frontend mirrors for instant UX feedback (loaded lazily, same word lists shipped via a small public read-only endpoint), but backend authoritative validation is the gate.

### Buzz angle — why this lands

The first 5 seconds on `/jobs/:slug` are everything. Today: company name, generic gray hero, generic chat widget. Post-Wave-27: company logo + brand color + tagline + a chat widget that says "Talk to Sigma Concierge" not "Talk to AI Assistant." Three small consistency wins compound into "this looks like a serious company, not a side project on a generic platform." Same on `/p/:slug` — a dev's bot saying "Bruno's Bot" instead of "AI Assistant" is a mini-personalization win that signals tailored.

The platform-side payoff: **trust signals are reputation-protective**. The profanity filter isn't anti-fun — it's a moat. The day a recruiter screenshots "FuckYou Inc — careers page on apps.fhgomes.com" we lose more brand equity than every brand-color picker buys back.

---

## Overview

### Problem Statement

Today every company page on `/companies/:slug` and every job page on `/jobs/:slug` looks visually identical except for the company logo (URL-stored). There is no brand color, no tagline, no hero banner — every company gets the same gray-and-white MUI defaults. Candidates landing on `/jobs/:slug` from a Wave 1 Apply CTA see "AI Assistant" in the JobFitChatWidget header — a stock label that signals "this is a generic platform, not a tailored experience for this company." Same problem mirrored on `/p/:slug`: a developer's profile chat says "AI Assistant" instead of something the dev would have called it ("Bruno's Bot", "Ask Marina").

We need a lightweight branding layer that:
1. Lets companies customize visual identity (color + hero banner + tagline) on their public surfaces.
2. Lets BOTH companies AND individuals rename the AI agent that talks to candidates / visitors on their behalf.
3. Blocks offensive names at save time so the platform isn't a host for "FuckYou Inc" or "DickBot" — public-facing reputation risk is symmetric.

The current `Company` entity has `logoUrl, description, sector, country, countries[]` but nothing color-/banner-/tagline-/agent-name-shaped. The `Profile` entity has `fullName, headline, summary` but no `agentName`. The recruiter chat surfaces (`JobFitChatWidget.tsx`, `ChatWidget.tsx`) hardcode their header copy. There is no `ProfanityChecker` service. There is no admin-controlled allowlist for false positives.

### Feature Summary

Add 4 new fields to `Company` (`brand_color`, `hero_image_url`, `tagline`, `agent_name`) and 1 new field to `Profile` (`agent_name`). Wire them through:
- `PUT /api/v1/company/profile` (existing) — accepts the new fields, validates them, persists.
- `PUT /api/v1/profile/me` (existing path on profile patch) — accepts `agentName`, validates, persists.
- `GET /api/public/companies/{slug}` (existing) and `GET /api/public/v1/companies/{slug}` (Wave 21 OAuth2 surface) — return the new fields so public pages can render them.
- Frontend: `CompanyProfilePage.tsx` gets a brand-color picker (`<input type="color">` + hex display + WCAG check), tagline input, hero image URL input + preview, agent name input. The profile settings page gets an agent name input. Both run a frontend ProfanityChecker mirror for instant feedback before the backend authoritative call.
- `PublicCompanyPage.tsx` and `PublicJobPage.tsx` render `brandColor` on hero accent, JobFitChatWidget header bar, and Apply CTA hover; `heroImageUrl` as the hero background; `tagline` under the name; `agentName` in the chat widget headers and loading state. `ChatWidget.tsx` on `/p/:slug` reads `Profile.agentName` with `"{firstName}'s AI"` fallback.

Add a single `ProfanityChecker` service (Spring `@Service` in `backend/.../moderation/profanity/`) loading two word lists (`en.txt` + `pt-BR.txt`) at startup into `HashSet<String>`. Validation is whole-word + Levenshtein-1 fuzzy match + intersection with `profanity_whitelist` admin overrides. Same checker called from both Company and Profile save paths. Returns ProblemDetails 400 with `detected_terms` array on hit.

Add `AccessibilityValidator` service computing WCAG 2.1 AA contrast ratio (`brandColor` against pure white #FFFFFF — the chat widget header text is white). Reject ratio < 4.5:1 with a 400.

Add an admin endpoint `POST /api/admin/profanity/whitelist {term, reason}` writing to a new `profanity_whitelist` table — bypasses the filter for that exact term going forward. Audit-logged via the existing `LlmRequestAudit` pattern.

### Target Users

- **COMPANY_ADMIN users** customizing their company's visual identity + agent name (Sigma's admin sets `brandColor=#FF5722`, `agentName="Sigma Concierge"`).
- **Individual USER (professional)** customizing their AI assistant's name on `/p/:slug` (Bruno sets `agentName="Bruno's Bot"`).
- **Candidates** (recruiters reading `/companies/:slug`, applicants reading `/jobs/:slug`, visitors of `/p/:slug`) — they see the resulting tailored experience.
- **ROLE_ADMIN** (platform admin) — uses the profanity allowlist to override false positives and audits flagged saves.
- **API integrators (Wave 21 Public API)** — read the new fields via `GET /api/public/v1/companies/{slug}`.

### Non-goals (v1)

- **No file upload for logo / hero banner** — URL-stored only. File upload is a separate, well-understood follow-up.
- **No multi-color theming** (secondary, accent, background, text) — single `brand_color` only.
- **No dark-mode brand override** — companies get one color, the surface stays light-themed.
- **No custom fonts** — accessibility/legal/hosting complications.
- **No background patterns / animations** — explicit ban for visual quality consistency.
- **No per-job custom CTA copy** — defer.
- **No custom domain mapping** (`sigma.fhgomes.com`) — DNS infra work.
- **No custom email templates** — cross-cutting, separate feature.
- **No retroactive profanity sweep of legacy data** (existing `Company.name`, `User.firstName`, `Profile.headline`) — only NEW updates and inserts validated. Back-validation is a separate moderation feature.
- **No emoji support in agent name** — explicitly banned in v1 for display + accessibility reasons.
- **No localized profanity check** based on user locale claim — both `en.txt` and `pt-BR.txt` always run on every save (public names are ambiguous about author language).
- **No public list endpoint exposing the full word list** — frontend gets the lists via a private app-shipped JSON for instant feedback, NOT via a public API endpoint.
- **No agent-name override on email outbound paths** (recruiter contact email, application status email) — those keep their existing system-generated copy.

---

## Constitution Compliance

- **Principle 1 (Simplicity First):** Two new fields on `Company`, one on `Profile`, one new `profanity_whitelist` table, one new `ProfanityChecker` service, one new `AccessibilityValidator` service. No new module, no new container, no new auth surface, no new top-level page. Existing AI Settings UX precedent (Wave 24 BYOK) — extend the existing `CompanyProfilePage` and the existing user `SettingsPage` with new sections, not new pages.
- **Principle 4 (Multi-Tenant Isolation):** `profanity_whitelist` is platform-global (admin-managed, not tenant-owned — same as `LlmProviderConfig` defaults). Every other field lives on already-tenant-scoped entities (`Company.tenant_id`, `Profile.tenant_id`) and inherits the existing `tenantFilter`. Cross-tenant write protection on the company branding endpoint is enforced via existing `@PreAuthorize("hasRole('COMPANY_ADMIN')")` + service-layer `company.tenantId == authenticatedUser.tenantId` gate (same pattern as `LeadsService.updateStatus`).
- **Principle 5 (AI Integration / Cost Tracking):** Agent name has zero LLM cost impact (it's a string field, no extra prompts). Renders in chat widget UI only, not in the LLM system prompt. No cost tracking changes needed.
- **Principle 6 (Observability):** Profanity rejections logged at INFO level with redacted detail (`{event: "profanity_rejected", field: "agent_name", tenant_id: 17, detected_count: 2}` — terms NOT logged, to avoid amplifying offensive content in log files). Admin allowlist additions logged at INFO with `actor_user_id` + `term` (admin-action audit, term IS logged because it's a deliberate decision). WCAG rejection logged at DEBUG.
- **Principle 7 (Security, Privacy):** No new credential surface. Hero banner URLs are NOT proxied or fetched server-side (no SSRF risk — the URL is rendered client-side via `<img src>`). URL validation is shape-only (HTTPS scheme + image extension), not content-fetched. Profanity word lists ship as resource files, not env vars (not secrets).
- **Principle 8 (Multi-Tenant Architecture):** Company and Profile are already tenant-scoped — fields just ride that.
- **Principle 10 (Modularity):** New service `ProfanityChecker` (~120 LOC), new service `AccessibilityValidator` (~80 LOC), one new admin controller (~40 LOC), one new repository, one new migration. No service exceeds 500 LOC.
- **Principle 11 (Migrations):** New table + alterations ship as timestamp-named Liquibase changesets in `sboot/src/main/resources/db/changelog/` with `<rollback>` tags. One logical change per file.
- **AGENTS.md `@Transactional` boundary:** Save endpoints land on services, not controllers. Controllers stay transaction-free per the locked rule.
- **AGENTS.md soft-auth probe:** Public pages render the new fields server-side via existing PublicCompany endpoints — no new auth-aware client probe needed. The new admin-only profanity endpoint sits behind `ROLE_ADMIN` and is hit only from the admin UI (not from public pages).

---

## Personas Affected

- **Company Admin** — primary writer (sets brand color, hero, tagline, agent name).
- **Professional / Candidate (USER)** — primary writer (sets their own `agentName`); also primary READER of `/companies/:slug` and `/jobs/:slug` rendered with branding.
- **Recruiter** — reader of `/p/:slug` rendered with the candidate's chosen agent name.
- **Visitor / Anonymous candidate** — reader of all three public surfaces.
- **Platform Admin (ROLE_ADMIN)** — manages `profanity_whitelist` allowlist; reviews flagged saves via logs.
- **Wave 21 API integrators** — read the new branding fields via the public API.

---

## User Stories

Priority: 1, 2, 3, 5, 7 are MUST. 4, 6, 8, 9, 10 are MUST. 11, 12 are MUST (rendering correctness gates).

1. **As a COMPANY_ADMIN**, I want to save a brand color (hex) so that my hero card on `/companies/:slug`, my Apply CTA on `/jobs/:slug`, and the JobFitChatWidget header all use my color, making the platform feel like my brand instead of a generic template.
2. **As a COMPANY_ADMIN**, I want my chosen brand color to be rejected at save time if it would render unreadable text against white (WCAG AA contrast < 4.5:1), with a clear error explaining why, so I can pick a different shade.
3. **As a COMPANY_ADMIN**, I want to upload a hero banner image URL (HTTPS, ending in .jpg/.jpeg/.png/.webp) so my `/companies/:slug` hero shows my real brand artwork, and gracefully fall back to a default gradient if the image fails to load.
4. **As a COMPANY_ADMIN**, I want to set a 1-line tagline (≤80 chars) so my company has a positioning line under its name on `/companies/:slug`.
5. **As a COMPANY_ADMIN**, I want to name my AI agent (e.g. "Sigma Concierge") so candidates landing on `/jobs/:slug` and `/companies/:slug` see "Talk to Sigma Concierge" instead of generic "AI Assistant," reinforcing my brand the moment they engage.
6. **As an individual USER (professional)**, I want to name the AI assistant on my profile page (e.g. "Bruno's Bot") so visitors to `/p/bruno` get a personalized small detail that makes my page feel tailored.
7. **As a candidate visiting `/jobs/:slug`**, I want the visual experience (color, banner, agent name) to feel cohesive and intentionally branded so I trust the company is real and well-organized.
8. **As a platform owner**, I want every save of `Company.name`, `Company.tagline`, `Company.agentName`, and `Profile.agentName` to run through a profanity filter so the platform is never the host of "FuckYou Inc" or "DickBot" on a recruiter's screenshot.
9. **As a user (company or individual)**, when my chosen name fails the profanity filter, I want a clean error showing me which terms tripped (`detected_terms: ["fuck", "you"]`) so I can pick a different name without trial-and-error.
10. **As a user**, I want fuzzy matches like "f@ck" or "sh1t" to also be rejected (Levenshtein-1) so the filter isn't trivially circumventable.
11. **As a user with a name like "Scunthorpe"** (English town containing "cunt" as a substring), I want my name to NOT be rejected — the filter only matches whole words, never substrings.
12. **As a ROLE_ADMIN**, when a legitimate name is incorrectly flagged (e.g. a Levenshtein-1 false positive on a real surname), I want to add it to a permanent allowlist via `POST /api/admin/profanity/whitelist {term, reason}` so the user can save it on retry, with the action audit-logged.
13. **As an API integrator (Wave 21)**, I want `GET /api/public/v1/companies/{slug}` to return the new branding fields (`brandColor`, `heroImageUrl`, `tagline`, `agentName`) so I can render the company consistently in my own UI.
14. **As a candidate visiting `/p/:slug` where the owner hasn't set an `agentName`**, I want to see a sensible default ("{firstName}'s AI") instead of an empty header — the feature gracefully degrades.

---

## Surface Area

### Backend

**New service:** `backend/src/main/java/com/interviewme/moderation/profanity/`
- `ProfanityChecker.java` — `@Service`, loads `en.txt` + `pt-BR.txt` from classpath at startup into `Set<String>` per locale, plus reads `profanity_whitelist` table on startup + every 5 minutes (in-memory cached, simple `@Scheduled` refresh — no need for Redis at this scale). Method: `ProfanityCheckResult check(String text)` returning `{clean: bool, detectedTerms: List<String>}`. Whole-word match (Java `\b` regex) + per-token Levenshtein-1 sliding window. Excludes whitelisted terms.
- `ProfanityCheckResult.java` — record `(boolean clean, List<String> detectedTerms)`.
- `Levenshtein.java` — small util computing Damerau-Levenshtein distance, capped at 1 for performance.
- `resources/moderation/profanity/en.txt` — curated list (~200 words, source: `bad-words/lib/lang.json` minus genuinely-ambiguous terms).
- `resources/moderation/profanity/pt-BR.txt` — curated list (~150 words).

**New service:** `backend/src/main/java/com/interviewme/moderation/AccessibilityValidator.java`
- Method: `boolean meetsContrastAA(String hexColor, String hexBackground)` — computes sRGB → relative luminance → contrast ratio per WCAG 2.1, returns true if ≥4.5:1.
- Helper: `boolean isValidHex(String s)` — accepts `#RRGGBB` only (no `#RGB` shorthand, no `rgba()`, no named colors).

**New entity/repo:** `backend/src/main/java/com/interviewme/moderation/profanity/`
- `model/ProfanityWhitelist.java` — `(id, term, addedByUserId, addedAt, reason)`. Platform-global, no `tenant_id`.
- `repository/ProfanityWhitelistRepository.java` — `Set<String> findAllTerms()`, `save(...)`.

**New controller:** `backend/src/main/java/com/interviewme/controller/admin/ProfanityWhitelistController.java`
- `@PreAuthorize("hasRole('ROLE_ADMIN')")`, `@RequestMapping("/api/admin/profanity/whitelist")`
- `GET /` — paginated list of whitelist entries
- `POST /` — body `{term, reason}` — adds entry, refreshes in-memory cache, audit-logged
- `DELETE /{id}` — removes entry, refreshes cache, audit-logged

**Extended files:**
- `backend/src/main/java/com/interviewme/model/Company.java` — add 4 columns: `brand_color VARCHAR(7)`, `hero_image_url VARCHAR(500)`, `tagline VARCHAR(80)`, `agent_name VARCHAR(30)`. All nullable.
- `backend/src/main/java/com/interviewme/model/Profile.java` — add 1 column: `agent_name VARCHAR(30)` nullable.
- `backend/src/main/java/com/interviewme/service/CompanyService.java` (or `CompanyProfileService` if separated) — `updateProfile(...)` calls `ProfanityChecker.check(name)` + `check(tagline)` + `check(agentName)` and `AccessibilityValidator.meetsContrastAA(brandColor, "#FFFFFF")` + `AccessibilityValidator.isValidHex(brandColor)` BEFORE persisting. Throws `ProfanityDetectedException` (HTTP 400) or `InvalidContrastException` (HTTP 400) on fail.
- `backend/src/main/java/com/interviewme/service/ProfileService.java` — same checks for `agentName` only. (Headline back-validation deferred per Non-goals.)
- `backend/src/main/java/com/interviewme/dto/company/CompanyProfileDto.java` — add the 4 new fields (response).
- `backend/src/main/java/com/interviewme/dto/company/CompanyUpdateRequest.java` — add the 4 new fields (request body).
- `backend/src/main/java/com/interviewme/dto/profile/ProfileUpdateRequest.java` — add `agentName` field.
- `backend/src/main/java/com/interviewme/dto/profile/ProfileResponse.java` — add `agentName` field.
- `backend/src/main/java/com/interviewme/dto/publiccompany/PublicCompanyResponse.java` — add `brandColor, heroImageUrl, tagline, agentName` (4 fields).
- `backend/src/main/java/com/interviewme/dto/publicprofile/PublicProfileResponse.java` — add `agentName` field.
- `backend/src/main/java/com/interviewme/exceptions/GlobalExceptionHandler.java` — handle `ProfanityDetectedException` → ProblemDetails 400 with `error: "profanity_detected"`, `detected_terms: [...]`. Handle `InvalidContrastException` → ProblemDetails 400 with `error: "insufficient_contrast"`, `actual_ratio: 3.21`.

**Public API surface (Wave 21):**
- `GET /api/public/v1/companies/{slug}` — same DTO shape as `/api/public/companies/{slug}` so the new fields appear there too automatically.

### Frontend

**Extended files:**

`frontend/src/pages/CompanyProfilePage.tsx`:
- Add a "Branding" section below the existing logo/website/sector grid:
  - **Brand color** — `<input type="color" />` + visible `#RRGGBB` text input + WCAG contrast indicator (red badge if ratio < 4.5 against white). Save disabled while invalid.
  - **Tagline** — `TextField` with `maxLength=80`, helperText shows char count. Live profanity check (frontend mirror) shows inline warning before save.
  - **Hero banner URL** — `TextField` placeholder `"https://..."`, helperText "JPG, PNG, or WebP, ~1200×300, public HTTPS URL." Live `<img>` preview hidden on load failure.
  - **AI Agent Name** — `TextField` `maxLength=30`, helperText "What candidates see when chatting with your AI on /companies/:slug and /jobs/:slug." Live profanity check.
  - All four fields persist via the existing `PUT /api/v1/company/profile` (no new endpoint).

`frontend/src/pages/SettingsPage.tsx` (or wherever individual users edit their profile):
- Add an "AI Assistant Name" section in an existing tab (whichever tab feels most natural — likely the same "Public" / "Profile" tab where headline is edited).
- Single `TextField` `maxLength=30`, helperText "Visible to visitors of your /p/{slug} page."
- Live profanity check.
- Persists via existing `PUT /api/v1/profile/me` (extended with `agentName` field).

`frontend/src/pages/PublicCompanyPage.tsx`:
- Render `heroImageUrl` as the background of the hero `<Paper>` (CSS `background-image: url(...)`, fallback: existing gray gradient on load error).
- Render `brandColor` on the avatar accent ring + a 4px top border on the hero `<Paper>`.
- Render `tagline` as a `<Typography variant="subtitle1">` directly under the company name.

`frontend/src/pages/PublicJobPage.tsx`:
- Apply `brandColor` to the Apply CTA button hover state (CSS-in-JS `:hover { background-color: brandColor }`).
- Pass `agentName` and `brandColor` down to `JobFitChatWidget` as props.

`frontend/src/components/public-job/JobFitChatWidget.tsx`:
- Accept new optional props `agentName?: string`, `brandColor?: string`.
- Header `Stack` `bgcolor` uses `brandColor` if present (else `primary.main`).
- Header `Typography`: when `agentName` is set, render `t('chat.titleWithAgent', { agentName })` (`"Talk to {{agentName}}"`), else fall back to `t('chat.title', { jobTitle })`.
- Loading state: `t('chat.thinkingNamed', { agentName })` when set, else existing `t('chat.thinking')`.

`frontend/src/components/chat/ChatWidget.tsx` (candidate-side `/p/:slug`):
- Accept `agentName?: string` prop, derive default from `firstName`.
- Same render pattern as JobFitChatWidget.

`frontend/src/api/companyApi.ts` / `frontend/src/types/company.ts`:
- Add 4 new fields to types and the update request shape.

`frontend/src/api/profileApi.ts` / `frontend/src/types/profile.ts`:
- Add `agentName` to the update request and response types.

`frontend/src/utils/profanityChecker.ts` (NEW):
- Lazy-loaded mirror of the backend lists (~5KB gzipped). Same fuzzy match logic. Returns `{clean, detectedTerms}` for instant UX feedback. Backend remains authoritative — this is purely a UX accelerator.

`frontend/src/utils/wcagContrast.ts` (NEW):
- Computes WCAG ratio in browser. Used by the brand-color picker for live red/green indicator.

**i18n new keys** in `frontend/src/locales/{en,pt-BR}/{company-profile,settings,public-company,public-job}.json`:
- `branding.title`, `branding.brandColor.label`, `branding.brandColor.helper`, `branding.brandColor.contrastFail`
- `branding.tagline.label`, `branding.tagline.helper`, `branding.tagline.charCount`
- `branding.heroImage.label`, `branding.heroImage.helper`, `branding.heroImage.previewFailed`
- `branding.agentName.label`, `branding.agentName.helper`, `branding.agentName.placeholder`
- `branding.profanityRejected.title`, `branding.profanityRejected.detail`
- `chat.titleWithAgent` (`Talk to {{agentName}}`), `chat.thinkingNamed` (`{{agentName}} is thinking...`)

**Test IDs (locked `data-testid`):**
- `branding-color-input`, `branding-color-hex`, `branding-color-contrast-warning`
- `branding-tagline-input`, `branding-hero-image-input`, `branding-hero-image-preview`
- `branding-agent-name-input`, `branding-profanity-warning`
- `public-company-hero-banner`, `public-company-tagline`
- `job-fit-chat-widget-named-header` (already partially exists; replace generic header testid with this when agentName present)

### Database

**New table** `profanity_whitelist`:
```sql
CREATE TABLE profanity_whitelist (
    id BIGSERIAL PRIMARY KEY,
    term VARCHAR(64) NOT NULL UNIQUE,
    added_by_user_id BIGINT NOT NULL REFERENCES users(id),
    added_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    reason VARCHAR(256)
);
CREATE INDEX idx_profanity_whitelist_term ON profanity_whitelist(LOWER(term));
```

**Existing table additions:**

`company`:
```sql
ALTER TABLE company ADD COLUMN brand_color VARCHAR(7);          -- '#RRGGBB' format
ALTER TABLE company ADD COLUMN hero_image_url VARCHAR(500);
ALTER TABLE company ADD COLUMN tagline VARCHAR(80);
ALTER TABLE company ADD COLUMN agent_name VARCHAR(30);
```

`profile`:
```sql
ALTER TABLE profile ADD COLUMN agent_name VARCHAR(30);
```

Liquibase changesets:
- `yyyyMMddHHmmss-add-tenant-branding-columns.xml` — covers all 5 ALTER TABLE statements + the new table. Single logical change ("Wave 27 branding").
- `<rollback>` drops the columns + table.

### Configuration

No new env vars. Word lists ship as classpath resources.

### E2E Tests

New file: `e2e/src/tests/branding/tenant-branding.spec.ts`:
- Login as Sigma admin → navigate `/company/profile` → set brand color `#FF5722` + tagline "Payments without friction" + agent name "Sigma Concierge" → save → navigate `/companies/sigma-software-group` → assert hero accent has `#FF5722` color via DOM check + tagline visible + JobFitChatWidget header reads "Talk to Sigma Concierge".
- Login as Sigma admin → try to save agent name "FuckYou" → assert 400 response → assert UI shows ProblemDetails with `detected_terms: ["fuck", "you"]` rendered as friendly message.
- Login as Sigma admin → try to save brand color `#FFFF00` (yellow, low contrast against white) → assert 400 with `error: "insufficient_contrast"` UI message.
- Login as Sigma admin → try agent name "Scunthorpe" → assert 200 (whole-word match, not substring).
- Login as ROLE_ADMIN → POST `/api/admin/profanity/whitelist {term: "scunthorpe", reason: "English town"}` → 200 → next attempt to save agent name "scunthorpe" succeeds (already would have, but proves the override path).
- Login as USER → set `agentName="Bruno's Bot"` on settings page → navigate `/p/{slug}` → assert ChatWidget header reads "Talk to Bruno's Bot".
- Anonymous → navigate `/companies/sigma-software-group` (after Sigma admin set `agentName=null` to revert) → assert ChatWidget falls back to "Talk to Sigma Software Group".

---

## Acceptance Criteria

### AC-1 — Brand color save & render
- COMPANY_ADMIN PATCHes `PUT /api/v1/company/profile` with body `{brandColor: "#FF5722"}` → 200, response includes `brandColor`.
- Reload `/companies/sigma-software-group` → hero `<Paper>` has top border `4px solid #FF5722` (verifiable via DOM `getComputedStyle`).
- Same color applied to `JobFitChatWidget` header background on `/jobs/senior-fullstack-typescript-sigma`.
Maps to story 1.

### AC-2 — WCAG AA contrast enforcement
- COMPANY_ADMIN attempts `{brandColor: "#FFFF00"}` (yellow, ~1.07:1 contrast against white) → 400 with body:
```json
{
  "type": "https://apps.fhgomes.com/interviewme-app/problems/insufficient-contrast",
  "title": "Insufficient color contrast",
  "status": 400,
  "detail": "Brand color must meet WCAG AA contrast (≥ 4.5:1) against white text. Got 1.07:1.",
  "actualRatio": 1.07,
  "minimumRatio": 4.5
}
```
- COMPANY_ADMIN attempts `{brandColor: "#1976D2"}` (Material Blue, ~4.6:1) → 200.
- Frontend pre-validates and disables the Save button when ratio < 4.5 — but backend re-validates authoritatively.
Maps to story 2.

### AC-3 — Profanity rejection (literal match)
- Save `{agentName: "FuckYou"}` → 400:
```json
{
  "type": ".../problems/profanity-detected",
  "title": "Inappropriate content detected",
  "status": 400,
  "detail": "Your input contains words flagged as offensive. Please rephrase.",
  "field": "agentName",
  "detectedTerms": ["fuck", "you"]
}
```
- Save `{agentName: "Sigma Concierge"}` → 200.
Maps to story 8, 9.

### AC-4 — Profanity OK on benign Unicode
- Save `{agentName: "Olá Bot"}` (Portuguese hello, no matches) → 200.
- Save `{agentName: "Müller's Helper"}` (Unicode letters, apostrophe, hyphen-equivalent) → 200.
Maps to story 5, 6.

### AC-5 — Fuzzy match catches l33t-speak
- Save `{agentName: "Sh1tBot"}` → 400 with `detectedTerms` containing `"shit"` (Levenshtein-1 from "sh1t" → "shit").
- Save `{agentName: "F@ckHelper"}` → 400 with `detectedTerms` containing `"fuck"`.
Maps to story 10.

### AC-6 — Whole-word boundary (Scunthorpe protection)
- Save `{agentName: "Scunthorpe AI"}` → 200. The substring "cunt" inside "Scunthorpe" must NOT trigger because the matcher only checks whole tokens.
- Save `{agentName: "AssistantPro"}` → 200. The substring "ass" inside "Assistant" must NOT trigger.
- Save `{agentName: "Pure Cunt"}` → 400 with `detectedTerms: ["cunt"]` (whole word, hits).
Maps to story 11.

### AC-7 — Hero image URL validation
- Save `{heroImageUrl: "https://cdn.example.com/banner.jpg"}` → 200.
- Save `{heroImageUrl: "http://insecure.com/banner.jpg"}` → 400 (HTTPS required).
- Save `{heroImageUrl: "https://cdn.example.com/banner.svg"}` → 400 (SVG not in allowed extensions; security — SVG can carry script).
- Save `{heroImageUrl: ""}` or `null` → 200 (clears the field).
- Save `{heroImageUrl: "javascript:alert(1)"}` → 400 (URL scheme not HTTPS).
Maps to story 3.

### AC-8 — Admin profanity allowlist override
- ROLE_ADMIN POSTs `/api/admin/profanity/whitelist {term: "scunthorpe", reason: "English town"}` → 201.
- (Even though "scunthorpe" wouldn't have been blocked anyway by AC-6, this proves the path works for any flagged term.) Test with a term that WAS Levenshtein-1 false-positive: e.g. "fuckable" is on `en.txt`; admin allowlists it for some legitimate edge case. Subsequent COMPANY_ADMIN save with that exact word succeeds.
- The cache refresh latency is bounded: after adding to whitelist via API, the in-memory `Set<String>` of whitelisted terms is refreshed on the same request (synchronous flush) so the next save call sees the override immediately.
- Audit log row created in existing `LlmRequestAudit`-shaped audit table with `actor=admin user_id`, `action="profanity_whitelist_add"`, `term="scunthorpe"`, `reason="English town"`.
Maps to story 12.

### AC-9 — Public API surface returns new fields
- `GET /api/public/v1/companies/sigma-software-group` (Wave 21 OAuth2 path) returns:
```json
{
  "slug": "sigma-software-group",
  "name": "Sigma Software Group",
  "brandColor": "#FF5722",
  "heroImageUrl": "https://...",
  "tagline": "Payments without friction",
  "agentName": "Sigma Concierge",
  ...
}
```
- `GET /api/public/companies/sigma-software-group` (legacy first-party path) returns the same shape.
- Wave 21 OAuth2 audit log records the read with `client_id` + `tenant_id`.
Maps to story 13.

### AC-10 — Audit trail on branding changes
- Every successful save of `{brandColor, heroImageUrl, tagline, agentName}` is logged at INFO level: `{event: "branding_updated", tenant_id: 17, user_id: 8421, fields: ["brandColor", "agentName"]}`. The actual VALUES are not logged (privacy / log noise).
- Every profanity rejection logged at INFO: `{event: "profanity_rejected", field: "agent_name", tenant_id: 17, detected_count: 2}`. Terms NOT logged (avoid amplifying offensive content in log files).
- WCAG rejection at DEBUG: `{event: "contrast_rejected", actual_ratio: 1.07, color: "#FFFF00"}`.
Maps to constitution Principle 6.

### AC-11 — ChatWidget on /p/:slug renders agent name with fallback
- USER sets `Profile.agentName="Bruno's Bot"` → `/p/bruno` ChatWidget header shows "Talk to Bruno's Bot".
- USER clears `Profile.agentName` (sends null/empty) → `/p/bruno` ChatWidget header falls back to "Talk to Bruno's AI" (from `firstName`).
- USER's profile has no `firstName` derivable from `fullName` (edge case: single-word name) → falls back to "AI Assistant" (existing copy).
Maps to story 6, 14.

### AC-12 — JobFitChatWidget on /jobs/:slug renders agent name with fallback
- COMPANY_ADMIN sets `Company.agentName="Sigma Concierge"` → `/jobs/senior-fullstack-typescript-sigma` widget header reads "Talk to Sigma Concierge".
- COMPANY_ADMIN clears `Company.agentName` → falls back to "Talk to {CompanyName}" ("Talk to Sigma Software Group").
- Same fallback chain on `/companies/:slug` if a chat surface lives there.
Maps to story 5, 14.

### AC-13 — Multi-tenant gate on branding write
- COMPANY_ADMIN of tenant 17 attempts to PATCH branding on a company belonging to tenant 22 (forging the company id in the request) → 403, NOT 404. Same defense-in-depth pattern locked in `LeadsService.updateStatus`.
Maps to AGENTS.md multi-tenant rule.

### AC-14 — Frontend mirror profanity check
- Loading `/company/profile` lazy-loads the small profanity word lists JSON (~5KB).
- Typing "fuckyou" into the agent-name input shows an inline red helperText "This name contains words flagged as offensive" BEFORE the user clicks Save.
- Backend remains authoritative — the frontend cannot bypass the backend check by editing local JS state.
Maps to UX quality story 9.

---

## Data Model Detail

### `Company` (extended)

| Column | Type | Constraint | Notes |
|---|---|---|---|
| `brand_color` | `VARCHAR(7)` | nullable | Hex `#RRGGBB`. Validated AT INSERT/UPDATE for shape + WCAG AA against white. |
| `hero_image_url` | `VARCHAR(500)` | nullable | Public HTTPS URL ending in `.jpg`/`.jpeg`/`.png`/`.webp`. NOT proxied. |
| `tagline` | `VARCHAR(80)` | nullable | Plain text. Profanity-filtered on save. |
| `agent_name` | `VARCHAR(30)` | nullable | Unicode letters + space + apostrophe + hyphen. Profanity-filtered. |

### `Profile` (extended)

| Column | Type | Constraint | Notes |
|---|---|---|---|
| `agent_name` | `VARCHAR(30)` | nullable | Same rules as `Company.agent_name`. |

### `profanity_whitelist` (new, platform-global)

| Column | Type | Constraint |
|---|---|---|
| `id` | `BIGSERIAL` | PK |
| `term` | `VARCHAR(64)` | NOT NULL UNIQUE (case-insensitive index) |
| `added_by_user_id` | `BIGINT` | NOT NULL REFERENCES users(id) |
| `added_at` | `TIMESTAMPTZ` | NOT NULL DEFAULT now() |
| `reason` | `VARCHAR(256)` | nullable |

No `tenant_id` — platform-global override (admin-managed).

---

## Success Metrics

- **% of active companies that set ≥1 branding field at +30d post-launch.** Target: ≥40%. Lower means UX discovery is failing.
- **% of paid-tier individuals that set `agentName` at +30d.** Target: ≥20%.
- **Profanity false-positive rate** measured by `(allowlist_additions / profanity_rejections)` over the first 30 days. Target: <2%. Higher means our word lists are too aggressive.
- **Profanity true-positive rate** measured by spot-checking rejected attempts in the audit log (admin can review). Subjective but should be ≥80% — i.e. ≥80% of rejections are unambiguously offensive.
- **WCAG rejection rate** as `(contrast_rejections / brand_color_attempts)`. Higher than 30% means the picker UX isn't guiding users toward AA-compliant choices — UX work needed.
- **Hero banner load failure rate** measured client-side via the `<img onerror>` handler logging back. Target: <5%. Higher means too many companies are pasting bad URLs.

---

## Out of Scope

- File upload for logo and hero banner (URL-only).
- Multi-color theming (secondary, accent, etc.).
- Dark-mode brand override.
- Custom fonts.
- Background patterns or animations.
- Per-job custom CTA copy.
- Custom domain mapping.
- Custom email templates.
- Retroactive profanity sweep of legacy data (legacy `Company.name`, `User.firstName`, `Profile.headline`).
- Emoji support in agent name.
- Locale-aware profanity selection (both `en` and `pt-BR` always run on every save).
- Branding fields on `/p/:slug` for individuals (only `agentName` is in scope for the dev side).
- Public API endpoint exposing the full word lists (frontend mirror ships as bundled JSON, not a public route).
- Per-tenant whitelist (only platform-global allowlist).
- Rate limiting on `POST /api/admin/profanity/whitelist` (admin-only, low traffic).
- Image content moderation (we don't fetch the hero image to check for nudity / hate speech — only URL shape validation).

---

## Risks

### R-1 — WCAG rejection blocks a legitimate brand color
A company's actual brand uses a low-contrast color (e.g. pastel pink). They cannot save it. **Mitigation:** the rejection error suggests "darken your brand color for use as an accent on white." Document in the helperText. If genuine demand, follow-up could let users pick an accent color that doesn't need contrast (used only for thin borders, not text backgrounds) — but in v1 the simple "must meet AA against white" is the right gate because the chat widget header text IS white.

### R-2 — Profanity false positive locks a user out
A user with a legitimate name like "Cockerill" (English surname) trips Levenshtein-1 against "cock". They cannot save. **Mitigation:** AC-12 admin allowlist. UX-side, the rejection error includes `detected_terms` so the user can see what's tripping and either (a) rephrase or (b) email support to add their term to allowlist. We accept some false-positive friction in exchange for filter coverage.

### R-3 — Hero banner hotlinking abuse / dead link
Companies paste URLs from sites that block hotlinking → broken image → ugly hero. **Mitigation:** frontend `<img onError>` falls back to default gradient gracefully. Document in helperText "Use a CDN URL or your own asset host." We do NOT proxy the image — that would shift bandwidth cost to us and create SSRF surface.

### R-4 — Admin allowlist abuse
A rogue admin allowlists "fuck" → all platform inputs accept it. **Mitigation:** every add is audit-logged with `actor_user_id`, `term`, `reason`, `added_at`. Quarterly review of the whitelist by Fernando. The list is small (expected <20 entries lifetime). Could add a 2nd-admin-approval gate later — out of v1 scope.

### R-5 — Word list staleness
New slang appears, our list lags. **Mitigation:** word lists are resource files — easy to update via a small Liquibase changeset or a config refresh. Not a release-blocker; treat as continuous tuning.

### R-6 — Frontend mirror profanity check ships the word list to every client
The bundled JSON is technically downloadable by anyone via DevTools. Helps motivated bad actors learn what NOT to type. **Mitigation:** the lists aren't secret — they're well-known curated public-domain word lists (`bad-words` is npm-public). The "security through obscurity" win was always small. The UX win of instant feedback is worth more.

### R-7 — Concurrent allowlist update race
Two admins POST to allowlist within seconds. **Mitigation:** `term` is UNIQUE; second insert fails with conflict, returns 409. Cache refresh is idempotent.

### R-8 — Sigma seed regression
The boot-time `SigmaSoftwareSeedRunner` overwrites company description and logo on every boot. If the seed sets new branding fields, every PROD restart wipes any manual customization. **Mitigation:** seed runner uses null-safe writes for the new fields (`if (existing.brandColor == null) set(...)`) — same pattern already used for slug/CRUD-editable fields. Document in seed runner comment.

---

## Open Questions for Fernando (with leans)

1. **Q1 — Should the brand color also be applied to the candidate-side `/p/:slug` page somehow?**
   - **Lean:** No. Devs don't have brand colors. Keep `/p/:slug` MUI-default. The dev-side personalization is `agentName` only. Matches the design notes exclusion.
   - **Decision needed:** confirm or expand scope.

2. **Q2 — Should we also validate `Profile.headline` and `User.firstName/lastName` through the profanity filter on UPDATE going forward?**
   - **Lean:** Yes for `Profile.headline` (public-facing). No for `firstName/lastName` (legal names, false-positive risk too high — many surnames collide with profanity in some language). If we extend to headline, ship as a same-wave addition since it's one extra `service.update(...)` call site.
   - **Decision needed:** include headline in v1, or defer entire back-validation to a follow-up?

3. **Q3 — Should the JobFitChatWidget agent name come from `Job.agentName` (per-job) OR `Company.agentName` (per-company)?**
   - **Lean:** `Company.agentName` only in v1. Per-job override is feature creep — defer until a clear demand. One name per company is the simple model.
   - **Decision needed:** confirm.

4. **Q4 — Should `POST /api/admin/profanity/whitelist` audit-log the `term` (admin's deliberate action) or just the `term_hash` (defensive)?**
   - **Lean:** Log the actual `term`. It's an admin-deliberate action and the term needs to be reviewable by Fernando in the quarterly check. Hashing it would defeat the audit purpose.
   - **Decision needed:** confirm.

5. **Q5 — What's the exact UI text for the rejection error?**
   - **Lean:** Frontend renders ProblemDetails into a friendly toast/Alert: "We can't accept that name — it contains words flagged as offensive. Please pick a different name." (Same wording for both companies and individuals.) Don't show the actual `detected_terms` to the user (might surface offensive content in their UI). The list IS in the response body for debugging / support purposes; just don't render it in the UX.
   - **Decision needed:** confirm "don't render terms" stance.

---

## References

- `.specify/memory/constitution.md` — Principles 1, 4, 5, 6, 7, 8, 10, 11.
- `.specify/memory/project-overview.md` v2.3.0 — current marketplace surfaces (Wave 0–10), Wave 21 OAuth2 public API surface.
- `.specify/memory/tech-context.md` — frontend (React + MUI + i18n) and backend (Spring Boot + Liquibase) patterns.
- `AGENTS.md` (this repo) — multi-tenant defense in depth, `@Transactional` boundary, soft-auth probe (not relevant — feature is authenticated-only on writes).
- `specs/015-public-apis-oauth2/spec.md` — ProblemDetails error contract reused for profanity / contrast errors.
- `specs/016-byok-llm-provider/spec.md` — most recent same-shape spec; Settings-tab extension UX precedent.
- `backend/src/main/java/com/interviewme/model/Company.java` — entity to extend.
- `backend/src/main/java/com/interviewme/model/Profile.java` — entity to extend.
- `backend/src/main/java/com/interviewme/controller/CompanyController.java` — existing `PUT /api/v1/company/profile` to extend.
- `backend/src/main/java/com/interviewme/dto/publiccompany/PublicCompanyResponse.java` — DTO to extend.
- `backend/src/main/java/com/interviewme/controller/PublicCompanyController.java` — public read path.
- `frontend/src/pages/CompanyProfilePage.tsx` lines 105-235 — existing form to extend.
- `frontend/src/pages/PublicCompanyPage.tsx` lines 96-153 — existing hero `<Paper>` to brand.
- `frontend/src/pages/PublicJobPage.tsx` — Apply CTA + JobFitChatWidget host.
- `frontend/src/components/public-job/JobFitChatWidget.tsx` lines 130-145 — header to make brand-color + agent-name aware.
- `frontend/src/components/chat/ChatWidget.tsx` — candidate-side widget to make agent-name aware.
- WCAG 2.1 SC 1.4.3 (Contrast Minimum) — normative for the 4.5:1 ratio.
- `bad-words` npm package — source for English word list curation (https://github.com/web-mech/badwords).
- W3C contrast formula reference — relative luminance per sRGB primaries.
- RFC 7807 (Problem Details for HTTP APIs) — error envelope.

---

## Wave Plan

### Wave 27 (this spec — v1.45.0)

- DB migration `yyyyMMddHHmmss-add-tenant-branding-columns.xml`:
  - 4 new columns on `company`
  - 1 new column on `profile`
  - new `profanity_whitelist` table
- Backend `moderation.profanity` package: `ProfanityChecker`, `Levenshtein`, `ProfanityCheckResult`, word lists in resources.
- Backend `AccessibilityValidator`.
- Extend `CompanyService.updateProfile`, `ProfileService.updateProfile` with new validations.
- Extend `CompanyProfileDto`, `CompanyUpdateRequest`, `ProfileResponse`, `ProfileUpdateRequest`, `PublicCompanyResponse`, `PublicProfileResponse` with new fields.
- New admin controller `ProfanityWhitelistController` + repository + entity.
- `GlobalExceptionHandler` extensions for `ProfanityDetectedException` and `InvalidContrastException`.
- Frontend extensions to `CompanyProfilePage`, `SettingsPage`, `PublicCompanyPage`, `PublicJobPage`, `JobFitChatWidget`, `ChatWidget`.
- Frontend utility: `wcagContrast.ts`, `profanityChecker.ts` (mirror).
- i18n keys (en + pt-BR lockstep).
- Unit tests: `ProfanityCheckerTest` (literal + fuzzy + word-boundary + whitelist), `AccessibilityValidatorTest`.
- Integration test: `CompanyBrandingUpdateIntegrationTest`, `ProfileAgentNameIntegrationTest`, cross-tenant 403 test.
- E2E: `branding/tenant-branding.spec.ts` (Playwright).
- Sigma seed runner adjustment: null-safe writes for new fields.

### Wave 28 (deferred from this spec)

- File upload for logo + hero banner (S3 storage, image optimization).
- Per-job custom CTA copy.
- Retroactive profanity validation of `Profile.headline` (if Q2 leans toward "yes" but pushes to follow-up).
- Custom email templates (cross-cutting feature).
- Multi-color theming (secondary + accent) if real demand.
- Locale-aware profanity selection (only check `en.txt` for English locales, etc.) if false-positive rate from cross-language is high.

---

**Next handoff:** Fernando answers Q1-Q5, then `im-dev` (or implementer agent) consumes `plan.md` + `tasks.md` (sibling files in this dir). Implementation lands as v1.45.0 — the version slot depends on whether Wave 25 (PKCE+MCP) and Wave 26 (Google OAuth) ship before this one.
