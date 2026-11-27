# Interview Me — Roadmap

Authoritative list of pending work, organized by **status × priority**. Updated alongside `.specify/memory/project-overview.md` (shipped history) and `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` (10-phase OAuth2/MCP follow-up).

**Last updated:** 2026-05-06 PM (final-pass)
**PROD:** v1.57.0 (was v1.46.2 at session start)

---

## Currently in PROD (recap)

Waves 0–36 shipped. See `.specify/memory/project-overview.md` §11 "Current Status" for the full ship log with versions, commits, and design decisions per wave.

Highlights of the last 24h push (v1.40.0 → **v1.57.0**):

- **Wave 21** OAuth2 + Public API + MCP scaffold (v1.40.0)
- **Wave 22** DB-persisted JWK + AES-GCM envelope + quarterly rotation (v1.41.0)
- **Wave 24** BYOK LLM (4 providers, AES-GCM at rest) (v1.42.0)
- **Wave 25** Authorization Code + PKCE + consent UI + MCP server v0.1 (v1.43.1)
- **Wave 26** Sign in with Google (OAuth2 RP) (v1.44.0)
- **Wave 27** Tenant branding + custom agent name + profanity filter (v1.45.0)
- **Wave 29** Tech debt cleanup (25 → 0 failing tests; slug per-company unique) (v1.45.0)
- **Wave 30** URL hierarchy + slug editing + GeoNames seed (33k cities) (v1.46.0)
- **Wave 30.1** auto-slug + LocationAttribution + Custom Branding rename + notistack infra (v1.46.1)
- **Wave 30.2** Branding preview standalone tab with 3 mocks (v1.46.2)
- **Wave 30.3** Brand color deep-render (BrandedThemeProvider) — body tint, section borderLeft (v1.47.0, commit `8cfe06e`)
- **Wave 30.4** Customize Branding dialog — full-screen 90vw×90vh dialog with form left + 3 preview tabs right + JobFitCTA brand-aware (v1.48.1)
- **Wave 31** Job creation wizard frontend — `/admin/jobs/wizard` (v1.49.0)
- **Wave 28 Phase 1** OAuth2 audit log + 90d retention + `GET /audit` endpoint with `audit:read` scope (v1.50.0)
- **Wave 35 backend** Tenant-editable AI prompts — resolver + table + 6 default prompts (v1.50.0)
- **Wave 36** LinkedIn post draft generator — dialog from job list, 2 coins/draft, refund-on-failure (v1.51.0)
- **Wave 32 Phase 2** Reverse Fit transparency — public TransparencyPanel + live admin meter + minTransparency filter + cross-field validation (v1.50.0)
- **Wave 33 / Spec 030 Phase 2-3** Hiring Manager Profile — admin pages + public profile + JobPosting linkage + 6 e2e (v1.52.0)
- **Wave 35 admin UI** `/admin/ai-prompts` — sidebar of 6 slots + override editor (max 4096) + Save/Reset/Revert (v1.53.0/v1.53.1) — **shipped feature-flagged off**; re-enable when premium tier ships (`VITE_FEATURE_AI_PROMPTS_OVERRIDE=true` + `INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED=true`)
- **Security hotfix v1.53.2** (commit `4b4de31`) — `RequireAdmin` role-gate on `/admin/*` SPA routes + Turnstile WIP leaked → disabled by default
- **PM-feedback batch 1 v1.54.0** (commit `bc61cf4`) — UX defaults + relabel + skills taxonomy + share-default:
  - PM #1: LinkedIn + Export language defaults to tenant locale
  - PM #2: candidate signup label "Your full name"
  - PM #3: curated-skills-taxonomy Autocomplete + "Only my skills" filter
  - PM #4: leave-contact share default flipped TRUE
- **PM-feedback batch 2 v1.56.0** (commit `93145d8`) — 10 merges:
  - PM #5 Gap A: CPF Profile read-only + tri-state validation badge + Google OAuth post-signup CPF capture gate (`c548da7`, `08e2bd4`, `3208c06`)
  - PM #6: Cloudflare Turnstile bot gate on `/api/auth/register` (disabled by default) (`d0e9072`)
  - PM #7 Layers 2+3: anti-bot chat — Bucket4j rate-limit + per-session token cap (`f0e54ce`, `35f2b87`)
  - PM Gap B: tenant-locale on AI text-gen flows (`1879fb6`, `4698980`)
  - Issue B: inline-create hiring manager from picker (`ae8ab46`, `5640cd4`)
  - Issue C: JobMock preview beef-up — mirrors PublicJobPage (`983c158`)
  - Issue D: WCAG contrast override checkbox on branding (`e93aa40`, `9123044`)
  - W35 premium feature flag — AI Prompts admin gated off by default (`d757007`, `ee0b2c5`)
  - Sidebar role-filter for admin items — UX leak fix (`b200221`, `aa9fb0c`)
  - Settings hides raw `tenant_id` from end-user account view (`4c53784`, `3a1af6a`)
- **Migration hotfix v1.56.1** (commit `cf409ac`) — `<preConditions onFail="MARK_RAN">` on locale migration after column-already-existed conflict from `20260228011640`. Surfaced in constitution v2.5.0 Principle 15.
- **W30.5 / W31.x bundle v1.57.0** (commit `b3c095a`):
  - Per-job engagement metrics — visits / interviews / applications (`6c94c2d`)
  - JobsList: drop Skills column + Status / WorkModel / Level quick-filter chips (`9d1d635`)
  - JobMock fidelity: 2nd description paragraph + Required-skills chips (`25e7393`)
  - **CPF cross-tenant tenantFilter bypass bug fix** — `findByCpfAcrossTenants` nativeQuery (`8d9fa59`). Surfaced in constitution v2.5.0 Principle 18.

---

## Legal & compliance track

Pending legal items (Fernando decisions, attorney pack, engineering backlog) are tracked in
**`specs/039-legal-consent-compliance/roadmap_terms.md`** — incl. MEI/entity decision, encarregado,
Marco Civil mapping, art. 33 mechanism, and the claude-proxy → API-key migration (low risk now).

## Next session — implementation queue

**Picks ordered by leverage. Each entry has spec/plan/tasks ready under `specs/` unless noted.**

### Spec 055 — Guard classifier in the Playground (Prompt Guard 2 + LAYA) — `specs/055-laya-guard-classifier/`

Status: spec/plan/tasks ready, **no code**. Recommendation and resume point are in the spec
("Recommendation" + "Where we are").
- **Phase 0 first, own PATCH:** test-mode fields (`debug`, `disabledGuardrails`,
  `experimentalGuardrail`, `ragStrategy`) honoured only with the profile owner's/admin JWT.
  Today any anonymous visitor can switch guardrails off (playbook §6).
- Then: CPU sidecar on DEV (Prompt Guard 2 for input, LAYA for output), observer-only verdicts in
  `ChatTraceConsole`, dataset + benchmark (holdout ~1 500 benign + ~865 attacks per language),
  LoRA fine-tune of LAYA off-host.

### Wave 31 — Job creation wizard (frontend) — `specs/023-job-wizard-and-salary/`

**Status:** backend in PROD (SalaryService + endpoint + 18 tests). **Frontend pending.**

5-step skippable wizard (Stepper + react-hook-form context):

1. Title + free-form context box (2000 char cap, prompt-injection markers)
2. Role family + seniority chips
3. Location (uses Wave 30 LocationAutocompleteInput) + work model
4. Salary range (auto-suggested via `POST /api/v1/jobs/suggest-salary`, editable, "Why this range?" accordion)
5. Review/edit AI-generated draft → Publish

Files: `src/frontend/src/pages/admin/JobCreateWizard.tsx` + 5 step components + `src/frontend/src/api/salaryApi.ts` + i18n. Wires into existing `JobPostingFormPage` entry as "Use Wizard" path; old form kept as "Advanced mode".

Target: **v1.47.0** (MINOR).

### Wave 30.4 — Customize Branding dialog (replaces 30.2 standalone-tab UX) — inline backlog in `.specify/memory/project-overview.md`

**Status:** Wave 30.2 shipped a standalone tab approach; user feedback wants a single dialog combining form + live preview tabs.

- Replace "Open preview in new tab" button with **"Customize Branding"** primary CTA
- Full-screen MUI Dialog (~90vw × 90vh): left = form, right = preview area with **3 tabs** (company / job / chat)
- Real-time updates via `react-hook-form watch` + memoized mocks
- Save persists via existing PUT `/api/v1/company/profile`
- Keep `CompanyBrandingPreviewPage.tsx` (Wave 30.2) as secondary "Open in new tab" link inside the dialog
- Extract 3 mocks to shared `src/frontend/src/components/company/preview/{CompanyMock,JobMock,ChatMock}.tsx`

Target: **v1.46.3** (PATCH — UX polish on top of Wave 30.2).

### Wave 30.3 — Brand color deep-render — inline backlog in `.specify/memory/project-overview.md`

**Status:** Wave 27/30 applied brandColor only to specific surfaces (chat header, page hero borderTop). Pages still feel "stock MUI" elsewhere.

- Tinted background wash on `/jobs/:companySlug/:jobSlug` and `/companies/:slug` page bodies
- Apply CTA button uses brandColor as background with WCAG-flipped text color
- Section headings (Description / Requirements / Benefits) get subtle brandColor accent
- New `BrandedThemeProvider` derives MUI theme from brandColor — single point of customization
- Graceful fallback to MUI primary when brandColor unset
- Reuses Wave 27 `wcagContrast.ts`

Target: **v1.46.4** (PATCH — UX polish; ships alongside or after Wave 30.4).

### Wave 33.1 — Toast page-by-page migration — `specs/025-toast-notifications/`

**Status:** notistack infra + useToast hook + CompanyProfilePage migrated (Wave 30.1). Spec 025 enumerated 25-30 surfaces remaining.

Migrate in priority order:

1. **High-frequency saves**: SettingsPage (BYOK + Linked Identities), JobPostingFormPage (publish + slug change)
2. **Auth feedback**: LoginPage, RegisterPage, CompanyRegisterPage
3. **CRUD pages**: ProfileForm, SkillsPage (if exists), ExportsPage
4. **Long tail**: AdminPage, LinkedIn pages, Visitor pages

Explicit non-migrations (stay as `<Alert>`): ApiClientsPage one-time secret reveal, banners, inline form validation, ErrorBoundary.

Target: **v1.47.x** PATCH (or rolled into a single "toast pass" minor).

### Wave 30.x — Comprehensive E2E suite — partial files in `e2e/src/tests/`

**Status:** im-qa agent was killed mid-flight; some files exist in `e2e/src/tests/` but coverage is incomplete.

Pick up the spec from `specs/022-job-url-hierarchy-and-location/tasks.md` Phase 5 + tenant-branding follow-ups:

- `tenant-branding-extras.spec.ts` — live preview, profanity reject, auto-slug, WCAG-fail color
- `job-url-hierarchy.spec.ts` — canonical URL render, slug edit + 30d alias, 301 redirect, slug freeze, cross-tenant 403
- `location-autocomplete.spec.ts` — São Paulo dropdown, no-results fallback, API outage graceful degradation
- `sitemap.spec.ts` — `/sitemap.xml` valid XML with canonical URLs
- `job-fit-chat-widget-branding.spec.ts` — agent name + brand color in chat header
- `orphan-job-companyid.spec.ts` — fresh job creation populates companyId

Add helpers: `setBranding`, `getCompanyProfile`, `getJobBySlug`, `parseSitemap`. Add POMs: `LocationAutocompletePage`, `BrandingPreviewPage`.

Target: ships alongside next minor (no version bump on its own).

### Wave 28 — Audit log + rate limiting — `specs/020-audit-rate-limit/`

**Status:** **specced (3 files: spec/plan/tasks ready), 36 tasks, ~4 dev-days.**

Critical before MCP/SDK go wide externally — without rate-limit, any ATS integrating can DoS the platform.

- `oauth2_audit_log` table — async write per `/api/public/v1/**` request (tenant_id, client_id, user_id, method, path, status, latency, IP)
- Audit redaction: tokens/secrets/passwords replaced with `***REDACTED***` in query strings
- Bucket4j 8.x in-memory — free 60 RPM / paid 600 RPM; per token + per tenant + per IP
- 429 with `Retry-After` + `X-RateLimit-*` headers
- New scope `audit:read` (ROLE_ADMIN-grantable only)
- `GET /api/public/v1/audit?from=...&to=...&path=...` — caller's tenant only
- 90d retention with daily purge `@Scheduled` 04:00 UTC
- Per-tenant overrides via `api_rate_limit_config` admin table
- Documented Redis switchover trigger (2nd replica or sustained >50 RPS)

Target: **v1.46.0** in spec (will renumber to v1.48.x or higher when implemented).

### Wave 32 — Internal salary benchmark v2 — `specs/024-internal-salary-benchmark/`

**Status:** **specced (3 files: spec/plan/tasks ready), 36 tasks, ~14-16 dev-days.**

Replaces Wave 31's LLM-only salary suggestion (v1) with hybrid backed by:

1. Internal benchmark table populated from user-confirmed published salaries (anonymized: only `role_family, seniority, country_iso2, admin1_code, work_model, currency, min, max, company_size_band, posted_at` — no tenant/company/job/user identifiers)
2. Permissive public sources only: Stack Overflow Survey (CC BY-SA), BLS US (public domain), IBGE/CAGED Brasil (open data). **Levels.fyi/Glassdoor/LinkedIn explicitly OUT** (proprietary, ToS).
3. 5-step hybrid response: ≥30 internal → INTERNAL_BENCHMARK · 5–29 → BLENDED · <5 → external fallback · no match → LLM (Wave 31) · LLM fail → null

Privacy: `salary_publish=false` jobs DON'T contribute. `n≥30` guard prevents re-correlation. ADR-006 needed for the de-tenanting (Principle 4 multi-tenant exception).

Target: **v1.49.0+** — gated on Wave 31 frontend shipping first (need data feed).

---

### Wave 35 — Tenant-editable AI prompts (admin UI) — `specs/033-tenant-editable-ai-prompts/`

**Status:** specced (spec.md only; plan/tasks deferred until prioritized).

Today every AI flow ships a hardcoded system prompt baked into `JobPostingAiService.buildSystemPrompt()`, `JobFitChatService.buildJobFitSystemPrompt()`, etc. Tenants can't tweak voice / structure / language ratio without a release.

- New table `ai_prompt_override` (tenant_id, slot_id, prompt_text)
- Slots: `JOB_DESCRIPTION`, `SALARY_EXPLAINER`, `FIT_CHAT_PERSONA`, `AGENT_DISAMBIGUATION`, `LINKEDIN_POST_DRAFT`, `COLD_OUTREACH` (extensible)
- New service `AiPromptResolverService` (Caffeine 60s cache; resolve(tenantId, slot) → override or default)
- New `/admin/ai-prompts` route — list + edit + reset + test-pane (1 coin per dry-run)
- ~22h (10 backend + 9 frontend + 3 e2e)
- Deps: Wave 28 audit log (soft, for the audit-row of overrides)

Target: **v1.50.0** (MINOR — feature surface).

### Wave 36 — LinkedIn post draft generator — `specs/034-linkedin-post-draft-generator/`

**Status:** specced (incl. "harness prompt" — full system prompt drafted in spec).

Recruiter clicks one button on a job → dialog opens → enter contact email + auto-filled job URL → click Generate → 5s later a LinkedIn post draft sits in a textarea, ready to paste.

- Tone (Pro / Casual / Direct) × Length (80 / 150 / 250 words) × Language (EN / PT-BR / Bilingual)
- Uses `LINKEDIN_POST_DRAFT` slot from Wave 35 — fully customizable per-tenant
- Cost: 2 coins/generation, refund on LLM failure (Wave 21 pattern)
- ~14h (5 backend + 6 frontend + 3 e2e). Faster if 35 ships first.
- Deps: **HARD** — Wave 35 (prompt resolver). Soft — Wave 32 (LinkedIn post performance attribution).

Target: **v1.51.0** (after Wave 35).

### Wave 37 — Local job-share images (Satori + Resvg) — `specs/035-local-job-share-images/`

**Status:** discussion + recommendation (not yet a build spec — research-grade).

Recruiter wants a Canva-style branded share image per job, no LLM, no Canva. Recommendation: **Satori** (Vercel) → SVG → **Resvg** → PNG. Sub-second, deterministic, ~10MB footprint, brand-aware. Sidecar Node container under `mcp/` (or subprocess fallback).

- 3 layouts (default / minimal / data-rich) × 3 aspect ratios (LinkedIn-OG 1200×630 / IG-square 1080×1080 / IG-story 1080×1920)
- Free for the recruiter (no coin debit — distribution asset, not LLM)
- Replaces today's generic `og:image` meta tag with a per-job branded version (cached 24h or until `JobPosting.updatedAt`)
- ~18h (9 backend sidecar + 5 frontend + 4 e2e)
- Deps: pairs with Wave 36 (same dialog can ship text + image side-by-side)

Target: **v1.52.0** — gated on Wave 36 shipping first (shared dialog scaffold).

### Wave 38 — Cold-outreach message draft generator — `specs/036-cold-outreach-message-generator/`

**Status:** specced (incl. full default prompt).

Same pattern as Wave 36 but **1:1**: recruiter on a candidate detail page → click → dialog with channel toggle (LinkedIn DM / Email / WhatsApp) + tone + language + optional 200-char "hook" → personalized cold message in 5s. LGPD-gated to candidates with `searchable_by_recruiters=true`.

- Channel-specific length targets (DM 120 / Email 180+subject / WhatsApp 60)
- Forbidden-words filter ("rockstar", "ninja", "10x", configurable per-tenant via Wave 35 prompt customization)
- Cost: 2 coins/generation
- ~16h (6 backend + 7 frontend + 3 e2e)
- Deps: **HARD** — Wave 35 (prompt resolver). Soft — Wave 28 audit (logging outreach without storing draft body for PII).

Target: **v1.53.0** (after Wave 36 — copy-pastes the dialog scaffolding).

---

## Phase 3+ — Post-Wave-38 forward 90 days

From `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` (codex's 10-phase plan):

- **Phase 3** — Full Spring Authorization Server migration (replace custom token endpoint; ADR-005 documented mechanical migration path — schemas already aligned with `JdbcOAuth2AuthorizationService`)
- **Phase 7** — OpenAPI 3.1 polish via springdoc (grouping public vs first-party, examples, RFC 7807 docs, pagination standardization)
- **Phase 8** — SDK generation: TypeScript first (`@fhgomes/interview-me-sdk`), then Python, then Java. CI verifies generated clients compile against PROD spec.
- **Phase 9** — MCP v0.1 publish to npm + Smithery. Currently scaffold-with-PKCE only at `mcp/` — needs inspector test passing under 60s + Claude Desktop stdio verification + announcement.
- **Phase 10** — Broader E2E coverage as each capability lands.

---

## Smaller polish backlog (no spec, surgical fixes)

These can fold into ongoing waves opportunistically:

- GA4 / Meta Pixel snippet (every Wave 0–10 surface has stable `data-testid` — just needs the wrapper)
- Two-way messaging for `RECRUITER_CONTACT` (replaces mailto: bridge with in-platform Conversation)
- Bulk lead actions (multi-select shortlist / reject)
- Logo file upload (today only URL is editable)
- Company `countries` form polish on `/company/profile` with country picker (partial — Autocomplete added, not yet wired to country flag emoji / ISO code)
- Drop unused `frontend/src/components/public-job/JobFitChat.tsx` (superseded by `JobFitChatWidget`)
- Tenant isolation seed fixtures so 7 currently-skipped E2E tests in `oauth/public-api-tenant-isolation.api.spec.ts` go green
- `/credits` or `/licenses` page with GeoNames CC BY 4.0 attribution (footer mount removed in Wave 30.2 per user request — license still needs a permanent home)
- **Branding customization — dual-color + live mock preview** (idea: 2026-05-07): allow companies to configure both a `primary` and a `secondary` brand color (or accept a single `primary` and let the customizer dialog show how the page renders WITH brand vs. WITHOUT brand side-by-side). Today branding is single-color and the customizer mock only renders the "with brand" state — admins can't preview the default Interview Me look (green-success palette) anymore once they set a brandColor. Touches: `CustomBrandingDialog`, `BrandedThemeProvider`, mock preview components.
- **Codex rows: real usage from `usage.codex_usage`** (found 2026-11-09 by the ai-ledger session, ai-ledger spec 007): codex-proxy ignores the request `model` (runs its systemd drop-in model, `gpt-6.1-sol/medium` since 10-21) and used to return usage 0, so every Codex row in `llm_usage_event` has input = chars/4, output = 0 and the label `gpt-5.5`. The proxy now returns `usage.codex_usage {model, input_tokens, cached_input_tokens, cache_write_input_tokens, output_tokens, reasoning_output_tokens}` (standard `prompt_tokens`/`completion_tokens` stay 0 on purpose). Next touch of `OpenAiCompatibleLlmClient`: read `codex_usage`, record its `model` instead of the label, send `cacheRead = cached_input_tokens`, and skip the `OpenAiUsage.isImplausible` guard for those numbers (a real RAGAS call measured 16,146 input vs 800 estimated, so the >10x rule would discard the real value). Needs the cache-split column from `docs/ai/port-ledger.md` first, or the cost comes out ~5x too high.
- **JobFitTestDialog — LinkedIn-URL fit path** (idea: 2026-05-07): add a 4th option in the anonymous-fit dialog where the visitor pastes a LinkedIn profile URL and we evaluate fit against the job using public LinkedIn data. Backend would need a LinkedIn ingestion adapter (public-profile scrape OR signed-out OAuth fetch) + a privacy gate. UX touch: `JobFitTestDialog` choose-anonymous view — slot a "Avaliar pelo meu LinkedIn" tile next to the existing 3 options.

---

## Strategic open questions for openclaw-consultant

The Obsidian vault doc at `/home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/architecture/2026-05-06-features-and-stack-roundup.md` §12 captures 7 strategic prompts. Highlights:

1. Should Phase 4 PKCE+MCP ship before or after Wave 31 wizard? (ICP-B vs ICP-C trade-off)
2. When does Wave 32 internal benchmark cross usefulness threshold? (cold-start strategy)
3. Pricing/coin model interplay with BYOK (BYOK users don't debit — unit economics implications)
4. MCP v0.1 distribution — Smithery vs npm public vs private to design partners?
5. SEO strategy with Wave 30 URL hierarchy (sitemap regen TTL, schema.org breadth)
6. Story Coach inclusion — extend BYOK to candidate-side coaching feature?
7. Webhook-ATS spec — when to add outbound webhooks for status change events?

---

## How to use this file

- **New session starting from workspace root:** Claude reads `CLAUDE.md` + this `ROADMAP.md` to get context
- **Picking work:** start with the highest-leverage spec under "Next session — implementation queue", verify the spec is still current, dispatch im-dev
- **Shipping:** version bump → build → DEV deploy → smoke → PROD deploy → commit → update `.specify/memory/project-overview.md` ship log
- **New idea?** Either (a) it folds into an existing wave — append a note in this file, or (b) it warrants a new spec — use Speckit to scaffold under `specs/{NNN+1}-{name}/`
