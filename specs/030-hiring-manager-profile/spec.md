# Spec 030 — Hiring Manager Profile (C5)

**Wave target:** 33 (post-Wave 32 internal salary benchmark)
**Status:** Draft
**Created:** 2026-05-06
**Owner:** im-spec-writer + im-pm + im-architect (combined)
**Source:** `2026-05-06-positioning-icp-narrative.md` §4.4 #6 — *"Hiring manager profile + opt-in direct messages"* — and §3.7 — *"Direct Connection — Bypass do Recruiter"*. The strategy doc explicitly calls this out as the **anti-Gupy #5 (corporate-cold)** countermeasure: humanize hiring, give candidates signal about *who* they would work with, and lay the rail for the future D6 direct-connection feature.

**Depends on:**
- **Wave 4** (`specs/004-experience-stories` lineage → `Company` entity) — REQUIRED. The HM profile attaches to a `Company` and inherits its tenant. `/companies/:slug` already exists (Wave 4); the HM page is a sibling public surface under the same tenant.
- **Wave 22+** (`specs/022-job-url-hierarchy-and-location`) — REQUIRED. `JobPosting.companyId` is the join we extend with `hiring_manager_id`.
- **Wave 19** (`specs/019-tenant-branding-and-custom-agent-name`) — SOFT. The HM page renders inside `BrandedThemeProvider` so `brandColor` flows through.
- **Wave 21** (`specs/015-public-apis-oauth2`) — SOFT. The public route is permitAll on the legacy public chain (no auth); future Wave will optionally surface HM via Public API.

**Cross-spec dependencies created (forward-looking):**
- **Spec 028 (Async Interview Prep)** — interview-prep page links to the HM profile so candidates know who they will meet.
- **Future Spec 033 / D6 (Direct Messages / Direct Connection)** — `accepts_direct_messages` opt-in flag introduced here is the gate the future feature reads.

---

## 0. Design Notes (brainstorm)

### Why this exists — the strategic frame

The strategy doc (`2026-05-06-positioning-icp-narrative.md`) makes the case bluntly in **§4.1 #5**: Gupy and equivalents present a "tom corporativo-frio. UI cinza-azul-RH. Layout de formulário burocrático." The candidate experiences hiring as a faceless funnel. They never know *who* they will work with until offer-stage — by which point a meaningful chunk has already self-selected out.

Interview Me's anti-Gupy positioning hinges on warmth and honesty. Wave 0–11 already gave the **company** a face (`/companies/:slug` — logo, tagline, countries, structured About). Wave 27–30 added the brand-color personality. **What's missing is the human face.** A candidate browsing `/jobs/:companySlug/:jobSlug` today learns *what* the company does and *what* the role is — but not *who* will manage them.

This spec ships the missing piece: a public, SEO-indexable, opt-in profile per hiring manager, cross-linked from every JobPosting they own. Two distinct candidate signals get unlocked:

1. **"I want to work *with this person*."** A senior backend dev reading a HM's bio that mentions "shipped first BR Pix integration at Itaú, then led platform team at Nubank" makes a different mental model of fit than reading a generic recruiter footer. Conversion lift is the proximal KPI; trust + reduced ghosting are the distal ones.
2. **"This is who I would talk to."** Lays the rail for Wave 33 / D6 (Direct Connection). The candidate clicks "Chat with hiring manager" on a vaga where the HM has opted in (`accepts_direct_messages=true`); their pre-qualified InMail-equivalent goes straight to the HM with fit score + 1 STAR story attached. Wave 030 ships the **opt-in flag** + UI stub; Wave 033 ships the messaging plumbing.

### Why a separate entity (not extending `User`)

Three reasons HM is its own entity rather than a flag on `User`:

1. **Public page lives outside auth.** A HM's public profile is consumed by candidates who are not logged in. Mixing public-facing presentation fields (bio, photo URL, public links) onto the `users` table — which already has password hashes, Google subject IDs, role enum, and tenant filtering — bloats the auth boundary.
2. **HM may not be a platform user yet.** A Company admin may want to publish a HM profile for someone who hasn't logged in to Interview Me. Phase 1 supports admin-managed HMs (the admin curates name/bio/photo on behalf of the HM). Phase 2 adds claim flow (HM signs up with matching email → `user_id` populated, HM edits own profile). Decoupling from `User` enables this graceful evolution.
3. **One person, multiple companies.** A founder-engineer might be a HM at two companies (their own + an advisory role). The `HiringManager` entity scopes by tenant + company; if needed in v2, a single human can be reified across two HM rows.

### Why `slug` is per-tenant, not global

Public route is `/m/{tenant-slug}/{hm-slug}`. The `tenant-slug` segment carries the multi-tenant boundary visibly in the URL. Two tenants can each have an HM named "Alice Lima" with slug `alice-lima` without collision. Uniqueness constraint is `UNIQUE(tenant_id, slug)`. Mirrors how `/p/:slug` (candidate public profile) works today: slug is unique per tenant, not globally.

### Why `accepts_direct_messages` defaults FALSE (privacy by default)

Privacy must be opt-in, not opt-out. A HM profile ships into PROD via admin-curated path (Wave 030 Phase 1 has no claim flow yet); the admin should NOT be able to inadvertently expose the HM's inbox. The default is `accepts_direct_messages=false`; the admin form requires the HM's name on the curated profile to ship a deliberate "this person consented to direct messages" toggle.

When `accepts_direct_messages=true`:
- Public HM page renders a "Chat with hiring manager" button → opens a stub flow that today says *"Direct messages coming soon — your message will reach {HM name} when this feature ships in Wave 33."* (prepares the rail without leaking PII).
- Future Wave 033 wires this button to the actual messaging plumbing.

When `accepts_direct_messages=false` (default):
- No button rendered. HM page is informational-only.

### Why Markdown for `bio` (sanitized)

Bios are short prose with light formatting (links to talks, GitHub, blog, paragraphs). Markdown is the friction-minimum format the audience already knows. Render via the existing markdown pipeline used by `JobPosting.description` and `Company.description` (Wave 5 introduced `parseSections()` for company; Wave 030 uses the same sanitized renderer). Sanitization is **mandatory** — HM bio is rendered on a public page, so XSS via `<script>` or `<iframe>` injection is the obvious risk. Use the same sanitizer as the existing markdown surfaces (currently `DOMPurify` on the frontend with allow-list of MUI-friendly tags).

Server-side validation rejects bio inputs > 5000 chars (loose upper bound on a "short bio") and rejects raw HTML tags before storage as well — defense in depth.

### Why `tech_stack` as a tag list (not a free-text field)

Tags are a known-good UX in this codebase (skills, JobPosting required_skills jsonb). They render as MUI Chip components consistently across the app. They enable future "find a HM by tech focus" search. Free-text would lose this affordance.

`tech_stack` is stored as `jsonb List<String>`, mirroring `JobPosting.requiredSkills`. The same skill-autocomplete component can be reused.

### Why public links are jsonb, not separate columns

Four canonical link types are popular (LinkedIn, GitHub, Twitter, Mastodon) but the set will grow (Bluesky, personal blog, talk videos). A jsonb `links` column with a soft schema (`{linkedin: "...", github: "...", twitter: "...", mastodon: "...", website: "..."}`) is more future-proof than five rigid columns. The frontend renders a known set of icons + a generic "website" fallback. Validation on storage: each link must be a valid URL with `https://` scheme (no `javascript:` URLs).

### Why `/m/{tenant-slug}/{hm-slug}` (not `/hm/...` or `/people/...`)

Three considered routes:
- `/hm/:slug` — short, but ambiguous (HM = hiring manager? home? hospital?).
- `/people/:slug` — clear, but suggests a generic people directory we don't have.
- `/m/:tenant-slug/:hm-slug` — short ("m" = manager), tenant-explicit, mirrors existing `/p/:slug` (profile) and `/companies/:slug` (company) shape.

Going with `/m/{tenant-slug}/{hm-slug}`. The tenant-slug-first segment is consistent with `/companies/:slug` (which already implicitly carries tenant identity via the unique slug) but here we make it explicit because a HM-slug alone is too generic.

The `m` prefix is short on purpose: this URL gets shared in InMail / DMs / job ads, and a 30-character base + name fits in any platform's character limit.

### Why SEO meta tags matter for this surface

The strategy doc identifies HM-page traffic as a **discovery channel** distinct from `/jobs/:slug`. A candidate Googling *"Fernando Gomes Sigma Software hiring manager"* should land on the HM page — not the job page, not the company page. This requires:
- `<title>` = `"{HM name} — Hiring Manager at {Company name} | Interview Me"`
- `<meta name="description">` = first 160 chars of the bio (plain text, not markdown).
- `og:title`, `og:description`, `og:image` (HM photo URL or company logo fallback) — render proper LinkedIn/Twitter cards when shared.
- `og:type=profile` (per Open Graph spec for people pages).
- Indexable: NO `noindex` meta tag. The `robots.txt` already allows `/m/*`.

### Privacy by default — explicit list of what is NOT exposed

The HM profile is curator-controlled. The admin types in what they want public. The system never auto-derives PII from the HM's `User` (if linked) onto the public page. Specifically:
- Email → never on the public page (even if `user_id` is set).
- Phone → never.
- Internal notes / candidate-side preferences → never.
- The `accepts_direct_messages` flag is metadata that surfaces only as a button presence/absence; the flag itself is not displayed.

This is consistent with the candidate-side `/p/:slug` privacy model: only fields explicitly marked public are rendered.

### Cross-spec coupling — how 028 and 033 read this

**Spec 028 (Async Interview Prep):** when the candidate opens the prep page for a job, one section is *"Who you'll meet"*. That section renders an avatar + name + role + (optionally) a "Read more" link to `/m/{tenant-slug}/{hm-slug}`. Wave 028 reads `JobPosting.hiring_manager_id` (introduced here) and renders the link if set. If unset (legacy jobs), the section is hidden.

**Future Spec 033 (Direct Messages / D6):** the messaging plumbing reads `HiringManager.accepts_direct_messages` to decide whether to allow a candidate-initiated thread. Spec 030 ships the flag and the UI stub button; Spec 033 ships the actual thread plumbing + notification + email.

### Buzz angle — why this matters strategically

Three narrative wins:
1. **Anti-Gupy humanization** (strategy §4.1 #5). The face on the page is the strongest possible signal that this hiring process is human-led, not robot-screened.
2. **Direct connection rail** (strategy §3.7). Wave 030 lays the groundwork — `accepts_direct_messages` flag + UI stub — that Wave 033 lights up.
3. **Conversion uplift on the apply funnel.** Hypothesis: showing a hiring manager's face + bio + tech focus on the job page increases apply-click-through-rate by 5-10% on roles where the HM is configured. Wave 030 tracks the baseline; Wave 030.1 measures the lift.

### Refresh cadence — admin-driven, not scheduled

There is no scheduled job or external sync. The HM profile is admin-edited via a form in the company dashboard. Updates are immediate (next page load). Future v2 (claim flow) lets the HM edit their own profile via a `/settings/hiring-manager-profile` page when their `User` is linked.

---

## 1. Overview

### Problem Statement

The Wave 0–10 marketplace surfaces gave candidates a clear picture of *what* a company does (`/companies/:slug`) and *what* a job is (`/jobs/:companySlug/:jobSlug`) — but not *who* will manage them. Candidates browsing roles experience the hiring process as faceless: a candidate sees Sigma's logo, Sigma's tagline, the role description, the apply CTA — and clicks Apply (or doesn't) without ever knowing the human they'd report to. This is the **#5 anti-Gupy gap** identified in the strategy doc: the hiring process feels corporate-cold because there is no human face.

Two downstream consequences:
1. **Apply conversion is suppressed** because candidates can't visualize the working relationship before committing time.
2. **Direct connection (Wave 033 / D6) has no entry point.** The strategy section §3.7 envisions candidates with high fit score sending qualified messages straight to the hiring manager, bypassing recruiters. That feature requires a HM identity to address — which today does not exist.

### Feature Summary

Ship a public, SEO-indexable, admin-curated **HiringManager** profile per company, cross-linked from each JobPosting. Each profile carries name, photo, slug, short markdown bio, current role, years in company, tech-stack focus tags, public links (LinkedIn / GitHub / Twitter / Mastodon / website), and an opt-in `accepts_direct_messages` flag (default FALSE) that prepares the future direct-connection feature. The profile page is hosted at `/m/{tenant-slug}/{hm-slug}` (no auth). Every JobPosting can optionally link to one HiringManager, surfacing them with a "Hiring manager: {avatar + name}" line on the public job page. Cross-spec hooks: spec 028 (interview prep) reads the HM relationship; future spec 033 (direct messages) reads the opt-in flag.

### Target Users

- **COMPANY_ADMIN (primary curator):** creates and maintains HM profiles for hiring managers in their company.
- **Hiring Manager (subject):** their face, bio, links, tech focus appear publicly. v1 cannot edit (admin-managed); v2 (claim flow, future wave) lets them self-edit.
- **Candidate (consumer):** sees the HM card on the job page, optionally clicks through to the full HM profile. If `accepts_direct_messages=true`, sees a stub "Chat with hiring manager" CTA that lights up in Wave 033.
- **Search engines:** index `/m/{tenant-slug}/{hm-slug}` for queries like "{HM name} {company name} hiring manager", driving discovery traffic to Interview Me.

---

## 2. Constitution Compliance

**Applicable Principles:**

- **Principle 1 (Simplicity First).** New entity + new public route + admin form. No new microservice. Reuses existing markdown sanitizer, slug-uniqueness pattern, tenant filter, and BrandedThemeProvider. PASSED.
- **Principle 4 (Multi-Tenant Isolation).** `HiringManager` carries `tenant_id` with index. JPA filter `tenantFilter` applied. Slug uniqueness is per-tenant: `UNIQUE(tenant_id, slug)`. Public route `/m/{tenant-slug}/{hm-slug}` resolves tenant from `tenant_slug` segment, then queries the HM by `(tenant_id, hm_slug)` — never cross-tenant. PASSED.
- **Principle 5 (AI Integration).** N/A. No LLM use in this spec.
- **Principle 7 (Security, Privacy).**
  - Markdown bio sanitized server-side (reject raw HTML tags / `<script>` / `javascript:` URLs at validation boundary) AND client-side (DOMPurify allow-list at render time). Defense in depth.
  - `accepts_direct_messages` defaults FALSE. Privacy by default.
  - Public route is permitAll BUT only renders fields the admin curated (no auto-leak from linked `User`).
  - Photo URLs validated as `https://` only (no `javascript:`, no `data:` payloads, no `http://`).
  - Public link URLs validated as `https://`-scheme.
  PASSED.
- **Principle 8 (Multi-Tenant Architecture).** All queries tenant-filtered except the public route, which derives tenant from URL segment. Cross-tenant leak is structurally impossible: `HiringManager.tenantId` must match the tenant resolved from `tenant_slug`. PASSED.
- **Principle 11 (Schema Evolution).** One Liquibase migration creating `hiring_manager` table + extending `job_posting` with `hiring_manager_id` FK. Timestamp-named, with `<rollback>`. PASSED.
- **Principle 14 (Event-Driven).** Out of scope for v1. Future Wave 033 will publish a `DirectMessageRequestedEvent` when the candidate clicks the stub button (today the button shows a coming-soon toast).

**i18n cross-cutting amendment.** All UI strings (labels, tooltips, validation messages, SEO meta description format) added in `frontend/src/locales/{en,pt-BR}/hiringManager.json`. Bio content itself is NOT translated (user-generated content per i18n amendment). PASSED.

**Subpath rule.** All frontend internal URLs use `${import.meta.env.BASE_URL}m/{tenant-slug}/{hm-slug}` and similar. PASSED.

**Transaction boundary rule.** Read endpoints `@Transactional(readOnly = true)`; write endpoints `@Transactional`. PASSED.

---

## 3. User Scenarios

### Scenario 1: COMPANY_ADMIN creates a hiring manager profile

**Actor:** COMPANY_ADMIN (Sigma's recruiter account, `demo@sigma.software`).
**Goal:** Publish a HM profile for engineering manager Maria Santos and link the existing "Senior Backend TypeScript" job to her.
**Preconditions:** Sigma tenant has at least one Company; the COMPANY_ADMIN is logged in.

**Steps:**
1. Admin navigates to **Company dashboard → Hiring Managers** (new sidebar item under Company section).
2. Clicks **"Add hiring manager"** primary CTA.
3. Form opens: name, slug (auto-generated from name, editable), photo URL (https only), short bio (markdown editor with preview), current role, years in company, tech-stack tags (autocomplete from existing skills catalog), public links (LinkedIn, GitHub, Twitter, Mastodon, website), and `accepts_direct_messages` toggle (default OFF, with helper text *"Lets candidates with high fit score send you direct messages — feature ships in Wave 33"*).
4. Admin fills name `Maria Santos`, slug `maria-santos`, photo URL, 200-word bio in markdown, role `Engineering Manager — Platform`, years `4`, tech tags `[TypeScript, Node.js, AWS, Distributed Systems]`, LinkedIn URL, GitHub URL, leaves `accepts_direct_messages=OFF`.
5. Clicks **Save**. Toast: *"Hiring manager Maria Santos created."*
6. Navigates back to job posting list, opens **Senior Backend TypeScript** job, sees a new field **Hiring manager** (autocomplete dropdown listing all HMs in the tenant). Selects Maria Santos. Saves.
7. Visits `/jobs/sigma-software-group/senior-fullstack-typescript-sigma` in incognito (logged-out). Sees the new "Hiring manager: {Maria's avatar + name}" line in the job hero.
8. Clicks Maria's name. Lands at `/m/sigma-software-group/maria-santos` — the public HM profile.

**Success Criteria:**
- Form validation rejects malformed photo URLs (non-https), bio over 5000 chars, slug duplicates within tenant, raw HTML in bio.
- Slug is unique per tenant (a tenant cannot have two HMs at slug `maria-santos`); cross-tenant collision is allowed (different tenants can each have a `maria-santos`).
- The job posting save persists `hiring_manager_id`. Public job page renders the HM line within 2 seconds.
- HM public page returns 200 with proper SEO meta tags rendered server-side (or via React Helmet — see plan).
- `accepts_direct_messages=false` ⇒ no "Chat with hiring manager" button on the public HM page.

---

### Scenario 2: Candidate browses HM page from job

**Actor:** Anonymous candidate (logged-out).
**Goal:** Understand who they would report to before applying.
**Preconditions:** A published JobPosting with a linked HiringManager exists.

**Steps:**
1. Candidate Googles *"Sigma Software senior backend"* and lands on `/jobs/sigma-software-group/senior-fullstack-typescript-sigma`.
2. Reads role description, scrolls. Sees a card in the right column or above the apply CTA: **"Hiring manager"** with Maria Santos's avatar, name, role title, and a *"Read more →"* link.
3. Clicks the link. Lands at `/m/sigma-software-group/maria-santos`. The page renders:
   - Hero: photo, name, current role, years in company, tech-stack tag chips.
   - Bio (sanitized markdown rendered).
   - Public links rendered as icon row (LinkedIn, GitHub, Twitter, Mastodon, website).
   - Open jobs section: "Currently hiring for" — list of all active JobPostings where `hiring_manager_id = this.id`, each card cross-linking back to `/jobs/:companySlug/:jobSlug`.
   - **No** Chat-with-hiring-manager button (because `accepts_direct_messages=false` for v1 default).
4. Candidate reads bio, decides "this person seems thoughtful — applying."
5. Clicks one of the open-jobs cards back to the job page → clicks Apply.

**Success Criteria:**
- HM page loads in under 1.5s server-side / 2.5s client-side first paint.
- Open jobs list query is database-indexed (`hiring_manager_id` indexed) and shows only ACTIVE non-deleted jobs.
- BrandedThemeProvider applies the company's `brand_color` to the page chrome (Wave 30.3 integration), so the HM page feels like the company's brand.
- Returning to the job page from the HM page preserves browser history (proper Link components).
- The HM page is fully indexable: `<title>` = `"Maria Santos — Hiring Manager at Sigma Software Group | Interview Me"`, OG image = HM photo URL, `og:type=profile`.

---

### Scenario 3: Candidate clicks "Chat with hiring manager" — opt-in flow stub

**Actor:** Anonymous candidate, viewing a HM profile where `accepts_direct_messages=true`.
**Goal:** Initiate direct contact with the hiring manager (Wave 033 future feature).
**Preconditions:** The HM has been edited by the admin to set `accepts_direct_messages=true`.

**Steps:**
1. Candidate views `/m/{tenant-slug}/{hm-slug}` for a HM with `accepts_direct_messages=true`.
2. Sees a primary CTA button **"Chat with {HM name}"** rendered above the bio.
3. Clicks the button.
4. Modal opens (or toast, see plan): *"Direct messages are launching soon. We'll notify {HM name} when they're available — Wave 33."* OR a *"Get notified when this launches"* email-capture form (out of scope for v1; UI stub may be a simple toast for v1).
5. v1 stub behavior: no message persisted, no notification fired. The button click is tracked via existing analytics (`data-testid="hm-direct-message-cta"`) for KPI baseline.
6. Modal closes; candidate stays on the HM page.

**Success Criteria:**
- Button rendered if and only if `accepts_direct_messages=true` (verified by E2E + unit test).
- Clicking does NOT create a database row, send an email, or expose any PII.
- The `data-testid` attribute is present for analytics (baseline measurement of intent before Wave 033 ships actual plumbing).
- i18n: button text + modal/toast copy localized in en + pt-BR.

---

### Edge Cases

- **HM has no photo URL.** Render a default avatar (initials in a colored circle, MUI `Avatar` fallback).
- **HM has no bio.** Render the hero + tech tags + public links + open jobs sections; the bio section is hidden (no empty placeholder).
- **HM has no public links.** The links row is hidden.
- **HM has no open jobs.** "Currently hiring for" section shows a friendly empty state: *"No open positions managed by {HM name} right now."*
- **JobPosting links to a deleted/soft-deleted HM.** The job page hides the HM card gracefully. Repository query for HM-by-id includes `deleted_at IS NULL`.
- **HM is deleted while linked from a job.** Soft-delete the HM (`deleted_at` column) and null-out `hiring_manager_id` on linked jobs via service-layer cleanup (or via database `ON DELETE SET NULL` if hard delete is ever introduced — v1 is soft delete only).
- **Slug collision within tenant.** Form validation rejects with "This slug is already in use" before save.
- **Raw HTML or `<script>` in bio.** Server validation rejects with a clear error before storage.
- **Public link URL with `javascript:` or `data:` scheme.** Server validation rejects.
- **HM page accessed for non-existent tenant or slug.** 404 with a helpful message ("This hiring manager profile doesn't exist or has been removed").
- **Tenant slug in URL doesn't match HM's tenant.** 404 (we don't redirect — tenant-spoofing attempts get a hard 404).

---

## 4. Functional Requirements

### Core Capabilities

**FR-1: HiringManager entity creation.**
- **Description:** A COMPANY_ADMIN can create a new HiringManager record scoped to their tenant.
- **Acceptance Criteria:**
  - POST `/api/v1/hiring-managers` with valid payload returns 201 Created + the new entity ID.
  - Payload validation: `name` (required, 1-150 chars), `slug` (required, 1-100 chars, regex `^[a-z0-9-]+$`), `photo_url` (optional, https only, max 500 chars), `bio_md` (optional, max 5000 chars, no raw HTML tags), `role` (optional, max 150 chars), `years_in_company` (optional, integer 0-60), `tech_stack` (optional, array of strings each max 32 chars, max 20 entries), `links` (optional, jsonb with allowed keys: `linkedin`, `github`, `twitter`, `mastodon`, `website`, each value an https URL ≤ 500 chars), `accepts_direct_messages` (optional, default false).
  - Slug uniqueness enforced per tenant: `UNIQUE(tenant_id, slug) WHERE deleted_at IS NULL` (partial unique index).

**FR-2: HiringManager update.**
- **Description:** A COMPANY_ADMIN can edit any HiringManager in their tenant.
- **Acceptance Criteria:**
  - PUT `/api/v1/hiring-managers/{id}` updates fields atomically.
  - 403 if the HM belongs to a different tenant (TenantContext mismatch).
  - 404 if the HM does not exist or is soft-deleted.
  - Slug change requires same uniqueness check as create.

**FR-3: HiringManager soft delete.**
- **Description:** A COMPANY_ADMIN can soft-delete a HiringManager.
- **Acceptance Criteria:**
  - DELETE `/api/v1/hiring-managers/{id}` sets `deleted_at = now()` and clears `JobPosting.hiring_manager_id` on all jobs in the same tenant pointing to this HM.
  - 403 / 404 as in FR-2.
  - The public route returns 404 for soft-deleted HMs.

**FR-4: HiringManager listing (admin).**
- **Description:** A COMPANY_ADMIN can list all non-deleted HMs in their tenant.
- **Acceptance Criteria:**
  - GET `/api/v1/hiring-managers` returns `[{id, name, slug, photo_url, role, years_in_company, accepts_direct_messages, created_at}]`. Pagination: 50 per page (parametric `?page=` if needed).
  - Sort: alphabetical by `name`.

**FR-5: Public HiringManager fetch.**
- **Description:** Anyone (no auth) can fetch a HM by tenant slug + HM slug.
- **Acceptance Criteria:**
  - GET `/api/public/hiring-managers/{tenant-slug}/{hm-slug}` returns full public profile: `{name, slug, photo_url, bio_md (sanitized), role, years_in_company, tech_stack, links, accepts_direct_messages, company: {slug, name, logo_url}, openJobs: [{slug, title, location, work_model}]}`.
  - 404 if not found, soft-deleted, or tenant-slug-to-tenant resolution fails.
  - Response NEVER includes `tenant_id`, `user_id` (if linked), `created_at` / `updated_at`, or any internal fields.
  - `openJobs` filtered by `status='ACTIVE' AND deleted_at IS NULL` and ordered by `created_at DESC`.

**FR-6: JobPosting linkage to HiringManager.**
- **Description:** A COMPANY_ADMIN can link/unlink a HM to a JobPosting.
- **Acceptance Criteria:**
  - PUT `/api/v1/jobs/{slug}` accepts a new optional field `hiring_manager_id` (nullable).
  - If provided, the HM must belong to the same tenant; otherwise 400.
  - The public job endpoint (`GET /api/public/jobs/:slug` and the controller behind `/jobs/:companySlug/:jobSlug`) returns a `hiringManager: {slug, name, photo_url, role}` object on the JobPostingDto when populated, null otherwise.

**FR-7: Public HM page rendering.**
- **Description:** The frontend route `/m/:tenantSlug/:hmSlug` renders the public HM page.
- **Acceptance Criteria:**
  - Calls `GET /api/public/hiring-managers/{tenantSlug}/{hmSlug}` server-side or via React Query.
  - Renders hero (photo, name, role, years, tech tags), bio (sanitized markdown), public links (icon row), open jobs (cards linking back to `/jobs/:companySlug/:jobSlug`).
  - SEO meta tags via React Helmet: `<title>`, `<meta name="description">`, `og:title`, `og:description`, `og:image`, `og:type="profile"`, `og:url`, `twitter:card="summary_large_image"`.
  - BrandedThemeProvider wraps the page using the company's `brand_color`.

**FR-8: Direct-messages opt-in stub.**
- **Description:** The HM page renders a "Chat with {HM name}" button when `accepts_direct_messages=true`.
- **Acceptance Criteria:**
  - Button hidden when flag is false (verified by unit + E2E test).
  - Click on the button opens a modal/toast with copy *"Direct messages launching in Wave 33 — your message will reach {HM name} when this feature ships."*
  - No DB write, no email, no notification.
  - Click event tagged with `data-testid="hm-direct-message-cta"` for analytics.

**FR-9: Job page integration.**
- **Description:** The public job page surfaces the linked HM.
- **Acceptance Criteria:**
  - When `JobPosting.hiring_manager_id` is set and the HM is non-deleted: the job page renders a "Hiring manager" card/section with the HM's avatar, name, and role, plus a "Read more →" link to `/m/{tenantSlug}/{hmSlug}`.
  - When `hiring_manager_id` is null or the HM is deleted: no HM section rendered (gracefully hidden).

**FR-10: Markdown sanitization.**
- **Description:** Bio markdown is sanitized at storage time AND render time.
- **Acceptance Criteria:**
  - Server-side: reject raw `<script>`, `<iframe>`, `<style>`, `<object>`, `<embed>` tags + any `on*=` attributes + `javascript:`/`data:` URLs in markdown links/images at validation boundary. Bios fail with 400 + a specific error code.
  - Client-side: DOMPurify with allow-list (headings, p, a, strong, em, ul, ol, li, code, pre, blockquote) before rendering.

### User Interface Requirements

**REQ-UI-1: Admin form for HM CRUD.**
- **Description:** New page/route in the company dashboard at `/company/hiring-managers` (admin-only).
- **Acceptance Criteria:**
  - List view: shows all HMs in tenant with photo, name, role, "Edit" + "Delete" actions, "Add hiring manager" CTA.
  - Form view (create/edit): all fields per FR-1 with validation hints; slug auto-generated from name with manual override; markdown preview for bio; tag autocomplete for tech_stack.

**REQ-UI-2: Job-posting form integration.**
- **Description:** The existing job-posting form gains an autocomplete "Hiring manager" field.
- **Acceptance Criteria:**
  - Autocomplete fetches `GET /api/v1/hiring-managers` and renders by name + photo.
  - Optional field; can be cleared.

**REQ-UI-3: Public HM page layout.**
- **Description:** Per Scenario 2.
- **Acceptance Criteria:**
  - Mobile-responsive (single-column on viewport < 600px).
  - Subpath-aware: all internal links use `${import.meta.env.BASE_URL}` prefix.
  - Brand color applied via BrandedThemeProvider.
  - Empty-state for sections without data per Edge Cases.

**REQ-UI-4: Job page HM card.**
- **Description:** Per FR-9.
- **Acceptance Criteria:**
  - Renders prominently in the job hero or right rail.
  - Avatar uses MUI Avatar with photo URL or initials fallback.

### Data Requirements

**REQ-DATA-1: HiringManager schema.** See §6 in the plan.
**REQ-DATA-2: JobPosting extension.** Add nullable `hiring_manager_id BIGINT` FK to `hiring_manager(id)` ON DELETE SET NULL.
**REQ-DATA-3: Indexes.** `idx_hiring_manager_tenant_slug` (partial unique on tenant_id, slug WHERE deleted_at IS NULL); `idx_hiring_manager_company` on company_id; `idx_job_posting_hm` on hiring_manager_id.

---

## 5. Success Criteria

The feature will be considered successful when:

1. **An admin can publish a HM profile and link a job to it in under 5 minutes from a fresh dashboard visit.**
   - Measurement: manual UAT with a Sigma seed — 5-minute timer, no documentation lookup.

2. **The public HM page renders correctly in incognito with proper SEO metadata.**
   - Measurement: Curl the page, inspect `<head>` for `og:title`, `og:description`, `og:image`, `og:type="profile"`. Validate with Twitter Card Validator + LinkedIn Post Inspector.

3. **The job page shows the HM card when populated and hides it when null.**
   - Measurement: E2E test asserts presence of `[data-testid="job-hiring-manager-card"]` with HM populated and absence with HM null.

4. **Privacy by default holds: a HM with no `accepts_direct_messages` flag set never renders the direct-message CTA.**
   - Measurement: unit test on the page component + E2E with `accepts_direct_messages=false` asserts `[data-testid="hm-direct-message-cta"]` is NOT in the DOM.

5. **Cross-tenant isolation holds: a HM in tenant A is never visible at `/m/{tenantBSlug}/{hmSlugFromA}`.**
   - Measurement: E2E test with two seeded tenants. A 404 is the expected response for cross-tenant slug resolution.

6. **Markdown sanitization rejects XSS attempts at both server and client.**
   - Measurement: integration test sends `<script>alert(1)</script>` in bio; server returns 400. A second test confirms that even if a malicious bio bypassed server validation (e.g., legacy data), the client renders the bio with the script stripped.

7. **30-day adoption KPI: ≥ 10 HM profiles created across PROD tenants within 30 days of release.**
   - Measurement: SELECT COUNT(*) FROM hiring_manager WHERE deleted_at IS NULL.

8. **30-day engagement KPI: at least one company configures `accepts_direct_messages=true` on a HM (signal that Wave 033 has demand).**
   - Measurement: SELECT COUNT(*) FROM hiring_manager WHERE accepts_direct_messages=true AND deleted_at IS NULL.

---

## 6. Key Entities (preview — full schema in plan.md)

### HiringManager

**Attributes:**
- `id` BIGSERIAL PK
- `tenant_id` BIGINT NOT NULL — multi-tenant filter
- `company_id` BIGINT NOT NULL — FK to `company(id)` ON DELETE CASCADE
- `user_id` BIGINT NULLABLE — FK to `users(id)` ON DELETE SET NULL (claim flow groundwork; v1 unused)
- `name` VARCHAR(150) NOT NULL
- `slug` VARCHAR(100) NOT NULL — unique per tenant (partial unique index on `WHERE deleted_at IS NULL`)
- `photo_url` VARCHAR(500) NULLABLE — https only
- `bio_md` TEXT NULLABLE — sanitized markdown, ≤ 5000 chars
- `role` VARCHAR(150) NULLABLE — current role title
- `years_in_company` SMALLINT NULLABLE — 0-60
- `tech_stack` JSONB NULLABLE — `List<String>` of skill tags
- `links` JSONB NULLABLE — `{linkedin?, github?, twitter?, mastodon?, website?}`
- `accepts_direct_messages` BOOLEAN NOT NULL DEFAULT false
- `created_at` TIMESTAMPTZ NOT NULL
- `updated_at` TIMESTAMPTZ NOT NULL
- `deleted_at` TIMESTAMPTZ NULLABLE — soft delete

**Relationships:**
- N:1 with `Company` via `company_id`.
- N:1 with `User` via `user_id` (nullable, future claim flow).
- 1:N with `JobPosting` via `JobPosting.hiring_manager_id` (jobs reference HM, not the other way around in DDL).

### JobPosting (extended)

**New attribute:**
- `hiring_manager_id` BIGINT NULLABLE — FK to `hiring_manager(id)` ON DELETE SET NULL

---

## 7. Dependencies

### Internal Dependencies

- **Company entity** (Wave 4) — required for `company_id` FK.
- **JobPosting entity** (Wave 22) — extended with `hiring_manager_id`.
- **BrandedThemeProvider** (Wave 30.3) — wraps the public HM page.
- **Existing markdown sanitizer** (Wave 5 introduced for company description) — reused for HM bio.
- **Skills autocomplete** (Wave 3 / userSkill) — reused for tech_stack tag input.
- **TenantContext + tenantFilter JPA** — reused for multi-tenant isolation.
- **Subpath-aware routing** (constitution requirement) — `${import.meta.env.BASE_URL}` prefix used everywhere.

### External Dependencies

- None. No third-party API calls; no scheduled jobs; no LLM use.
- DOMPurify (already a project dependency).

---

## 8. Assumptions

1. **Photo URLs are externally hosted.** The platform does NOT host HM photos. Admin pastes a URL (e.g., LinkedIn profile photo, company-hosted CDN). Future v2 may add upload, but v1 is URL-only — this matches Company.logo_url today.
2. **No claim flow in v1.** A linked `user_id` enables future claim flow but is not surfaced in v1 admin form. Stays nullable for forward compatibility.
3. **No analytics/tracking infrastructure for HM page views.** The existing GA4/Pixel snippet (when wired) will capture page views automatically. KPI tracking is via DB queries, not custom telemetry.
4. **The HM curator (admin) has the HM's consent.** Out-of-band; the platform doesn't enforce consent capture. Default `accepts_direct_messages=false` is the structural privacy guarantee.
5. **`tenant_slug` for the public route matches `Tenant.name` slugified, OR resolved via `Company.slug`.** Decision: use `Company.slug` (already exists, already public) as the `{tenant-slug}` segment. Multi-company per tenant is a v2 concern; today most tenants have 0 or 1 company. (See Open Question 1.)
6. **Wave 30.3 BrandedThemeProvider is shipped.** Spec 030 builds on top of it. If Wave 30.3 slips, the HM page falls back to MUI primary color (graceful degradation).

---

## 9. Out of Scope

The following are explicitly excluded from v1:

1. **Self-edit by HM (claim flow).** The HM cannot log in and edit their own profile. v2 future wave.
2. **Photo upload.** Admin pastes a URL; no file upload.
3. **Talk/post links section.** Strategy doc mentions "(future) recent talk/post links". Out of v1 — adds entity complexity (separate `hiring_manager_resources` table). v2 if signal warrants.
4. **Direct messages plumbing.** v1 is the opt-in flag + UI stub. Wave 033 ships the actual messaging Conversation model + notification + email.
5. **Email/phone/Slack on the public page.** Privacy default — those are NEVER on the public page in v1.
6. **HM directory / search.** Browsing all HMs across the platform is not a v1 surface. v2 if warranted.
7. **HM analytics dashboard.** "How many candidates viewed my profile?" — out of scope. Future telemetry wave.
8. **Multiple HMs per job.** v1 = one HM per JobPosting. If two HMs share a role, the admin picks the primary.
9. **HM-side notifications** ("you've been linked to a new job"). Out of scope.
10. **Backfill of existing JobPostings.** Pre-Wave-33 jobs have `hiring_manager_id = NULL`. Admin populates as desired; no migration script auto-assigns.
11. **MCP / Public API surface.** The HM endpoint is intentionally on the legacy public chain (`/api/public/hiring-managers/...`), not the OAuth2 chain. Wave 030.1 (or later) may expose via OAuth2 if external consumers want it.

---

## 10. Security & Privacy Considerations

### Security Requirements

- **Markdown sanitization** at server (validation reject) AND client (DOMPurify) — see FR-10.
- **URL scheme allowlist:** `photo_url` and all `links.*` values must be `https://`. Server-side regex validation rejects `http`, `javascript:`, `data:`, `file:`, etc.
- **Slug regex:** `^[a-z0-9-]+$` — prevents URL injection / path traversal.
- **Authorization:** all admin endpoints require `COMPANY_ADMIN` role + same-tenant check. Public endpoint is permitAll but only returns curated fields.
- **CSRF:** the admin endpoints sit behind the existing JWT/HMAC chain — no additional CSRF token needed.
- **Rate limiting:** the public endpoint inherits Wave 28's rate-limit filter (no per-spec change).

### Privacy Requirements

- `accepts_direct_messages` defaults FALSE. Privacy by default.
- Public response NEVER includes `tenant_id`, `user_id`, `created_at`, `updated_at`, `deleted_at`, or any internal IDs.
- Linked `User` (if `user_id` is set) is NEVER auto-derived onto the public page. The admin types in name, photo, bio explicitly.
- LGPD: admin captures HM consent out-of-band before publishing. Platform's structural protection is the opt-in flag default.
- Soft delete (`deleted_at`) hides the HM from all surfaces; hard delete is a future operational task (data retention policy out of scope).

---

## 11. Performance Expectations

- **Public HM page (cold):** p95 < 500ms server-side render or p95 < 1500ms client-side first paint.
- **Public HM endpoint:** p95 < 200ms (single indexed query + jobs list).
- **Admin list endpoint:** p95 < 300ms for tenants with < 100 HMs.
- **Admin form save:** p95 < 500ms.

---

## 12. Error Handling

**ERROR-1: Slug collision within tenant.**
- **User Experience:** Form shows inline error *"This slug is already in use by another hiring manager. Try a different one."*
- **Recovery Path:** Admin edits the slug.

**ERROR-2: Bio contains raw HTML.**
- **User Experience:** Form shows inline error *"HTML tags are not allowed in the bio. Use Markdown formatting instead."*
- **Recovery Path:** Admin removes HTML.

**ERROR-3: Photo URL is not https.**
- **User Experience:** Inline error *"Photo URL must start with https://"*.
- **Recovery Path:** Admin pastes an https URL.

**ERROR-4: Public page accessed for non-existent slug.**
- **User Experience:** 404 page with copy *"This hiring manager profile doesn't exist or has been removed."* + link back to the company page.
- **Recovery Path:** N/A.

**ERROR-5: Cross-tenant slug attempt.**
- **User Experience:** Same 404 as ERROR-4 (no leak that the slug exists in another tenant).
- **Recovery Path:** N/A.

**ERROR-6: Direct-message stub click when flag is false.**
- **User Experience:** Button doesn't render. No error.
- **Recovery Path:** N/A.

---

## 13. Testing Scope

### Test Categories

**Functional Testing:**
- HM CRUD endpoints (admin auth, validation, tenant isolation, slug uniqueness).
- JobPosting linkage update (cross-tenant rejection, null clear).
- Public fetch endpoint (404 for soft-deleted, cross-tenant 404, no PII leak).
- Bio sanitization (server-side reject, client-side strip).

**User Acceptance Testing:**
- Scenario 1: admin creates HM → links to job → views in incognito.
- Scenario 2: candidate browses job → clicks HM → reads profile → clicks open job back to job page.
- Scenario 3: admin sets `accepts_direct_messages=true` → candidate sees CTA → clicks → sees stub modal.

**Edge Case Testing:**
- HM with no photo / no bio / no links / no open jobs.
- Soft-deleted HM (admin list excludes; public 404).
- JobPosting linked to soft-deleted HM (job page hides card).
- Slug regex enforcement.
- Markdown XSS payload rejection.
- Invalid URL scheme rejection.

**E2E Test (mandatory per spec brief):**
- Admin creates HM → links to job → public navigates job → clicks HM → sees profile page. Use Playwright POM under `e2e/src/pages/HiringManagerPage.ts`.

**Performance Testing:**
- Page load p95 measured under DEV traffic mirror.

**Security Testing:**
- Cross-tenant fetch attempt (expect 404).
- Bio with `<script>` (expect 400 server, stripped client-render).
- `javascript:` URL in links (expect 400).

---

## 14. Clarifications Needed

[NEEDS CLARIFICATION 1: `tenant-slug` URL segment — use `Company.slug` (today's de facto tenant identifier in marketplace surfaces) OR introduce a new `Tenant.slug`?] **Lean: use `Company.slug`** — pragmatic, mirrors `/companies/:slug`. Future multi-company-per-tenant is a v2 problem; current v1 has 1:1 tenant→company so this is unambiguous. Worst case: rename to `{company-slug}` in route param without changing storage.

[NEEDS CLARIFICATION 2: Photo upload UX — defer to v2, or include a minimal upload (e.g., S3 pre-signed URL flow) in v1?] **Lean: defer** — adds storage infra burden. URL paste matches today's Company.logo_url pattern.

[NEEDS CLARIFICATION 3: Direct-message stub modal vs toast — which UX?] **Lean: small modal** — affords future Wave 033 expansion (the modal can morph into a real compose form), whereas a toast doesn't. v1 modal copy is simple coming-soon text.

---

## 15. Notes

- **Strategy alignment.** This spec is the codification of strategy doc §4.4 #6 ("Hiring manager profile + opt-in direct messages") + §3.7 (Direct Connection rail). Confirms the **anti-Gupy #5** humanization claim with a shippable surface.
- **Cross-spec hooks documented.** Spec 028 reads `JobPosting.hiring_manager_id` to render the "Who you'll meet" section in interview prep. Spec 033 reads `HiringManager.accepts_direct_messages` to gate the messaging plumbing.
- **Wave 030 is intentionally tightly scoped.** The opt-in stub (Scenario 3) is deliberately minimal so v1 ships fast; the full direct-messaging experience comes in Wave 033 once we see opt-in adoption (KPI 8).

---

## 16. Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0   | 2026-05-06 | Initial specification (Wave 33 target) | im-spec-writer + im-pm + im-architect |
