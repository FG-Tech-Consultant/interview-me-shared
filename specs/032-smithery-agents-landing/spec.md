# Feature Specification: Smithery Publication + `/agents` Landing Page (A2)

**Feature ID:** 032-smithery-agents-landing
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Overview

### Problem Statement

Wave 21 (`v1.40.0`) shipped the OAuth2 + Public API + MCP scaffold, and spec **031 — MCP Catalog v0.1** packages 10 first-class MCP tools as `@interview-me/mcp`. The runtime layer is in place — but **discovery is missing**. ICP-C (the "Agent Builder / Agency-with-AI" wedge — agencies building IA workflows, recruiting AI vendors, dev-tools companies with hiring side-features, RH consultancies with IA) cannot find Interview Me by searching where they actually look:

1. **Smithery** (the de facto MCP registry — agent builders search there for "talent", "ATS", "candidates" the way they search npm for libraries)
2. **A dedicated `/agents` page** on the marketing site that speaks their language — code-first, copy-paste quickstart, OAuth2 + tool spec links, design partner CTA — instead of forcing them through `/login` or the candidate/company landing dual

Today, a CTO at a Series-A AI recruiting startup who hears "Interview Me has an MCP server" lands on `apps.fhgomes.com/interviewme-app/` and sees the Profissional/Empresa split. Nothing about agents. Nothing about MCP. They bounce.

The strategy doc (`2026-05-06-positioning-icp-narrative.md` §5.4) explicitly names Smithery + a launch surface as the distribution channel for ICP-C. ICP-C is the **prova de janela** wedge — the bet that the MCP/agent protocols window is open *now*, 12–18 months ahead of LinkedIn/Greenhouse reacting. If MCP discovery fails, the wedge fails — even if the runtime is correct.

### Feature Summary

Ship two coordinated devrel surfaces — (1) a public marketing/devrel page at `/agents` (subpath `/interviewme-app/agents`) targeted at ICP-C with hero, why-us, copy-paste quickstart, MCP tool catalog, use cases, and a design-partner CTA; (2) a Smithery publication pipeline that registers the `@interview-me/mcp` package on Smithery via a manifest YAML, ships an agent-installer-friendly README, configures npm publishing so `npm install @interview-me/mcp` works, and automates GitHub release tagging. SEO meta + Open Graph tags ensure shareable links render correctly on LinkedIn, X, and HN. Both pages are bilingual (en + pt-BR). **No backend changes** — depends entirely on Wave 21 Public API + spec 031 MCP catalog.

### Target Users

**Primary: ICP-C — "Agent Builder / Agency-with-AI"**
- **Profile:** Agency recrutamento construindo workflow IA, OR vendor recruiting AI early, OR dev tools company with hiring side-feature, OR consultoria que ajuda RH com IA
- **Behavior:** Already experimenting with MCP, CrewAI, OpenAI Agents, Anthropic agents; needs talent data without scraping LinkedIn
- **Discovery channels:** MCP discord/repos, Twitter/X "AI hiring" early adopters, YC W25/S25 batch, Anthropic/OpenAI partner programs, Smithery forums
- **Volume:** ~50 candidatos identificáveis hoje (global, US-heavy)

**Secondary: Senior devs / DevRel curious about MCP**
- Land on `/agents` from HN/Twitter launch post, copy-paste the quickstart into Claude Code, kick the tires.

**Tertiary: Investors / fundraising audience**
- Use the page as a "look, this is real" artifact when discussing the agent-native talent thesis.

---

## Constitution Compliance

**Applicable Principles:**

- **Principle 1: Simplicity First** — Reuses existing public-page patterns (`LandingPage.tsx`, `AboutPage.tsx`). One new route, one new page component, no new backend services. Smithery manifest is a single YAML file.
- **Principle 2: Containerization** — N/A. The Smithery publication runs in CI/CD; the `/agents` page is bundled into the existing frontend Docker image. No container changes.
- **Principle 3: Modern Java Standards** — N/A. Frontend + tooling only.
- **Principle 4: Data Sovereignty / Multi-Tenant Isolation** — N/A. `/agents` is fully public, anonymous, and stateless. No tenant context.
- **Principle 5: AI Integration / LLM Management** — N/A on the page itself. The page *documents* the existing LLM-backed Public API; it does not invoke LLMs.
- **Principle 6: Observability and Debugging** — Page MUST emit pageview + CTA-click events compatible with the existing GA4/Meta Pixel hook (when wired up — see backlog). Stable `data-testid` on every section, CTA, and code block per Wave 0–10 convention.
- **Principle 7: Security and Credential Management** — Quickstart code samples MUST NOT contain real OAuth2 client_id / client_secret. Must use `<YOUR_CLIENT_ID>` / `<YOUR_CLIENT_SECRET>` placeholders. Smithery README MUST direct users to `/api-clients` to provision their own credentials.
- **Principle 8: Multi-Tenant Architecture** — N/A. Public page, no tenant binding.
- **Principle 9: Freemium Model and Coin-Based Monetization** — Page MUST clearly mark which tools are free (e.g., `search_candidates` masked) vs. coin-debited (`get_candidate` PII reveal via `CONTACT_REVEAL` wallet spend). Pricing page link in footer.
- **Principle 10: Full-Stack Modularity** — `Agents.tsx` page component MUST stay under 300 lines (Constitution principle 10 frontend rule). Section sub-components extracted into `frontend/src/components/agents/` (`AgentsHero`, `AgentsWhyUs`, `AgentsQuickstart`, `AgentsToolsList`, `AgentsUseCases`, `AgentsCTA`, `AgentsFooter`). Each ≤150 lines.
- **Principle 11: Database Schema Evolution** — N/A. No schema changes.
- **Principle 12: Async Job Processing** — N/A.
- **Principle 13: LinkedIn Compliance** — N/A.
- **Principle 14: Event-Driven Architecture** — N/A.

**Internationalization (i18n) — Planned amendment compliance:**
- New i18n namespace `agents.json` in `frontend/src/locales/{en,pt-BR}/`.
- All copy in translation files (no hardcoded strings).
- Code blocks (cURL, `claude mcp add ...`) are NOT translated — they are technical artifacts.

**Sub-spec dependency:** This spec depends on **031 — MCP Catalog v0.1** (the 10-tool MCP server published as `@interview-me/mcp`). Without 031, there is no package to publish to Smithery and no tools to list on `/agents`. Order: implement 031 first, then 032.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: DevRel reads `/agents` and adds MCP to Claude Code

**Actor:** Senior dev / devrel persona who saw a tweet "Interview Me just shipped an MCP server"
**Goal:** Verify the claim is real, install it in Claude Code, run a sample query in <5 minutes
**Preconditions:** None — fully anonymous flow

**Steps:**
1. User clicks `https://apps.fhgomes.com/interviewme-app/agents` from social media
2. Page renders hero: "The first agent-native talent layer. OAuth2 + Public API + MCP server."
3. User scrolls to **Quickstart** section
4. Page shows a fenced code block:
   ```
   claude mcp add interview-me npx @interview-me/mcp
   ```
   plus a cURL sample for `GET /api/public/v1/jobs`
5. User clicks the **"Copy"** button on the `claude mcp add` block
6. Pastes into terminal — package installs from npm, `mcp` server boots, env-token bootstrap prompts for credentials
7. User clicks the **"Get OAuth2 credentials"** link inline in the quickstart, which deep-links to `/api-clients` (existing Wave 21 admin page)
8. User registers for an account (or uses Google sign-in from Wave 18), provisions an `api-client`, copies `client_id` + `client_secret` (one-time reveal), pastes back into the MCP env config
9. Claude Code reconnects, lists 10 MCP tools, user runs `search_candidates role:"senior payments engineer" location:"EU"`
10. Result: masked candidate list returned. Conversion: user is now a logged-in design-partner candidate with an active OAuth2 client.

**Success Criteria:**
- Time-to-first-query (TTFQ) ≤ 5 minutes for a user familiar with Claude Code
- Quickstart code block has a copy-to-clipboard button with `data-testid="agents-quickstart-copy-mcp"`
- Page bundle size delta ≤ 25 KB gzipped (no heavy code-syntax-highlight library on this page — use simple `<pre><code>` with a CSS theme)
- Page Lighthouse Performance score ≥ 90 on mobile

#### Scenario 2: Agency CTO clicks "Become a design partner" → fills form

**Actor:** CTO at a Series-A recruiting AI agency, identified as ICP-C
**Goal:** Express interest in the design partner program without committing to anything yet
**Preconditions:** None

**Steps:**
1. User reads `/agents` end-to-end, gets to the **Get access** section
2. Sees two CTAs side by side:
   - **Primary:** "Apply for the Design Partner Program" (button)
   - **Secondary:** "Sign up & start building" (link → `/register?intent=agent`)
3. User clicks the primary "Apply for the Design Partner Program" button
4. Either:
   - **Variant A (mailto):** opens mailto link `mailto:tech.fernando.gomes@gmail.com?subject=Design Partner Program — Interview Me MCP&body=Tell us about your use case ...`
   - **Variant B (Tally form):** opens an embedded Tally form (`https://tally.so/r/<formId>`) with fields: Name, Company, Role, Use case (textarea), Volume estimate, Anthropic/OpenAI partner status (yes/no), Best contact channel
5. User submits the form (Variant B) or sends the email (Variant A)
6. Page shows a "Thanks — we'll respond within 2 business days" confirmation toast/redirect

**Decision (Variant A vs B):**
- **MVP ships with Variant A (mailto)** — zero infra, zero forms-vendor dependency
- **Tally form (Variant B) is a fast follow** — switch in i18n string only, no code change, when there's volume

**Success Criteria:**
- The CTA is present and clickable
- mailto link opens the user's mail client with pre-populated subject + body
- `data-testid="agents-cta-design-partner"` for analytics + E2E
- Confirmation feedback after click (toast OR new mail-client window — whichever the OS provides)

#### Scenario 3: CI/CD publishes new MCP version to Smithery on release tag

**Actor:** Maintainer (Fernando), automated GitHub Actions workflow
**Goal:** Tag a release in the `mcp/` workspace and have the version automatically published to npm + announced to Smithery
**Preconditions:**
- `mcp/` workspace is a folder in the monorepo (per `docs/MONOREPO_MIGRATION_PLAN.md`)
- Spec 031 has shipped — `@interview-me/mcp` package exists with the 10 tools
- Smithery account exists (one-time bootstrap done outside this spec)
- npm token + Smithery API token (if any) configured as GitHub Actions secrets

**Steps:**
1. Maintainer bumps `mcp/package.json` version (e.g., `0.1.0 → 0.1.1`) and `mcp/smithery.yaml` version
2. Maintainer creates an annotated git tag: `git tag mcp-v0.1.1 && git push --tags`
3. GitHub Actions workflow `.github/workflows/mcp-release.yml` triggers on tag push matching `mcp-v*`
4. Workflow steps:
   - Checks out repo
   - Validates `mcp/smithery.yaml` against the Smithery JSON Schema (fetched from `https://smithery.ai/schemas/smithery.schema.json` or vendored)
   - Runs `npm ci && npm test` inside `mcp/`
   - Runs `npm publish --access public` (publishes `@interview-me/mcp@0.1.1` to npm)
   - Smithery picks up the new npm version automatically via its npm-watcher (Smithery polls npm — manifest-driven flow); fallback: workflow does a `curl -X POST https://smithery.ai/api/...` call if Smithery exposes a refresh hook
   - Creates a GitHub Release with auto-generated changelog (commits between tags)
   - Posts a Slack/Discord webhook notification (optional, behind a secret check)
5. Smithery refreshes its registry; users see the new version on `https://smithery.ai/server/@interview-me/mcp` within ~5 minutes
6. Existing users who installed via `npx @interview-me/mcp` get the new version on next invocation (npx auto-fetches latest)

**Success Criteria:**
- Tag `mcp-v0.1.1` triggers the workflow with no manual intervention
- npm shows the new version published, public, with correct README
- Smithery listing reflects the new version within 1 hour
- GitHub Release page exists with changelog
- Workflow fails loudly (red CI) if `smithery.yaml` is invalid, npm test fails, or `npm publish` errors — no silent partial publishes

### Edge Cases

- **Search bot / no-JS user lands on `/agents`** — Server-rendered (SSR not in scope today, but document for future) or pre-rendered static fallback. Today's stack is Vite SPA — no SSR. Mitigation: SEO meta tags + OG image MUST be in the static `index.html` head OR injected via `react-helmet`-style during build (existing `PublicProfileSeo` pattern). Fast-follow: prerender `/agents` at build time (e.g., `vite-plugin-prerender`) so the HTML response contains the hero copy and OG tags even with JS disabled.
- **User in pt-BR locale** — Page MUST honor the `i18n` locale picker (existing `LanguageSelector` component). All visible copy translated; code blocks remain in English (technical artifacts).
- **Mobile viewport** — Quickstart code blocks may overflow horizontally. Must scroll, must NOT wrap mid-flag. Test on iPhone SE (375 px wide).
- **Smithery rejects the manifest** — CI workflow MUST validate against the schema before publishing to npm to avoid a "published to npm, broken on Smithery" half-state.
- **npm scope `@interview-me` already taken / not owned** — Bootstrap step (one-time, outside CI): claim the npm org `@interview-me`. If unavailable, fall back to `@fhgomes/interview-me-mcp`. Document the fallback in the spec; final scope decision happens during plan phase.
- **OAuth2 client provisioning is gated by signup** — Quickstart user hits a wall when they realize they need credentials. Mitigation: lead with the `claude mcp add` command (which works in stub/anonymous mode for read-only public endpoints like `GET /companies/{slug}`), THEN show the credential-protected tools second.
- **GitHub release tag pushed but workflow secrets missing** — Workflow MUST fail at the secrets-check step with a clear error, not silently skip publish.

---

## Functional Requirements

### Core Capabilities

**FR-1:** Public route `/agents` MUST be accessible at `https://apps.fhgomes.com/interviewme-app/agents` and `https://dev-apps.fhgomes.com/interviewme-app/agents` without authentication.
- **Description:** New React Router route mounted at `/agents` (resolved against the existing Vite `base: '/interviewme-app/'` + Router `basename`). No JWT, no OAuth2, no tenant context required.
- **Acceptance Criteria:**
  - Anonymous GET to the URL returns 200 with the rendered SPA shell
  - The route works on both PROD and DEV deployments
  - Subpath-aware: all internal links use `import.meta.env.BASE_URL` (per CLAUDE.md frontend rule)
  - The route is added to the App.tsx public-route block (above the protected route guard)

**FR-2:** Page MUST render a Hero section with the headline "The first agent-native talent layer. OAuth2 + Public API + MCP server." and a sub-headline describing the wedge.
- **Description:** Top-of-fold hero section establishing the positioning statement (per `positioning-icp-narrative.md` §7 ICP-C statement, lines 428–429). Includes primary CTA ("Add to Claude Code" — anchor link to `#quickstart`) and secondary CTA ("Apply for design partner program" — anchor to `#get-access`).
- **Acceptance Criteria:**
  - Headline text matches exactly (en) and is properly translated (pt-BR)
  - Sub-headline references the three pillars: agent-native, story-grounded, bilateral two-sided liquidity
  - Two CTAs visible without scrolling on a 1366×768 viewport
  - `data-testid="agents-hero"` on the section, `data-testid="agents-hero-cta-primary"` and `agents-hero-cta-secondary` on the CTAs

**FR-3:** Page MUST render a "Why Us" section with 3 boxes: (a) Agent-native by design, (b) Story-grounded data, (c) Bilateral two-sided liquidity.
- **Description:** Three equal-weight cards explaining the differentiation vs LinkedIn / Greenhouse / scrape-based competitors.
- **Acceptance Criteria:**
  - Each card has a heading, a one-paragraph description, and an icon
  - Card 1 ("Agent-native by design"): mentions OAuth2 + RFC 6749 snake_case + RFC 7807 errors + MCP server from day 1
  - Card 2 ("Story-grounded data"): mentions STAR-format stories + RAG retrieval + non-LLM-hallucinated facts
  - Card 3 ("Bilateral two-sided liquidity"): mentions both candidate-side (`/p/:slug` + chat) AND company-side (`/jobs/:companySlug/:jobSlug` + leads pipeline) so agents can act on both sides
  - `data-testid="agents-why-us"` on the section, `agents-why-card-{1,2,3}` on each card

**FR-4:** Page MUST render a Quickstart section with two code blocks: (a) `claude mcp add interview-me npx @interview-me/mcp`, (b) cURL example for `GET /api/public/v1/jobs`.
- **Description:** Copy-paste-ready installation steps. Code blocks have a "Copy" button. The cURL example uses `<YOUR_TOKEN>` placeholder and links to `/api-clients` for credential provisioning.
- **Acceptance Criteria:**
  - The MCP install command is exactly: `claude mcp add interview-me npx @interview-me/mcp`
  - The cURL example is exactly:
    ```
    curl -H "Authorization: Bearer <YOUR_TOKEN>" \
         https://apps.fhgomes.com/interviewme-app/api/public/v1/jobs
    ```
  - Each code block has a copy-to-clipboard button (`data-testid="agents-quickstart-copy-mcp"` and `agents-quickstart-copy-curl`)
  - Below the cURL block, an inline link reads "Need a token? Provision an OAuth2 client →" pointing to `/api-clients` (uses `import.meta.env.BASE_URL` prefix)
  - `data-testid="agents-quickstart"` on the section

**FR-5:** Page MUST render a Tools List section with 10 cards — one per MCP tool from spec 031.
- **Description:** Visual catalog of the tools shipped in `@interview-me/mcp`. Each card shows: tool name (`search_candidates`, etc.), one-sentence description, and a collapsible example invocation.
- **Acceptance Criteria:**
  - Exactly 10 tool cards rendered (synced with strategy doc §5.3 + spec 031):
    1. `search_candidates`
    2. `get_candidate`
    3. `interview_candidate`
    4. `get_job`
    5. `score_candidate_for_job`
    6. `list_open_jobs`
    7. `get_company`
    8. `get_application_pipeline`
    9. `submit_application`
    10. `get_skill_taxonomy`
  - Each card declares: name, description, example input snippet (JSON), expected output shape (one line)
  - Each card has a "free" badge OR a "coin-debited" badge (per Constitution Principle 9)
    - Free: `search_candidates` (masked), `get_job`, `list_open_jobs`, `get_company`, `get_skill_taxonomy`
    - Coin-debited: `get_candidate` (CONTACT_REVEAL), and any LLM-backed tool when usage >free tier (`interview_candidate`, `score_candidate_for_job`, `submit_application` with chat)
  - Tool data lives in a single i18n-friendly array (component receives the array as a prop / from i18n) — easy to add tool 11 later
  - `data-testid="agents-tools-list"` on the section, `agents-tool-card-{name}` on each card

**FR-6:** Page MUST render a Use Cases section with exactly 3 cards: (a) Build a recruiter agent, (b) Augment your ATS, (c) Automate sourcing.
- **Description:** Each card paints a 2–3 sentence picture of how a target persona uses the API + MCP. Includes a "see code example →" link pointing to the GitHub examples folder (`https://github.com/<org>/interview-me/tree/main/mcp/examples/<slug>`).
- **Acceptance Criteria:**
  - 3 cards, each with: title, persona, 2–3 sentence narrative, link to a GitHub example
  - Card 1 ("Build a recruiter agent") — persona: AI agency building a vertical agent for tech recruiting
  - Card 2 ("Augment your ATS") — persona: Greenhouse/Ashby user wanting to layer Interview Me's fit-score chat on top of their pipeline via webhook + Public API
  - Card 3 ("Automate sourcing") — persona: solo founder/scout running batch `search_candidates` + `score_candidate_for_job` on a list of open roles
  - `data-testid="agents-use-cases"` on the section, `agents-use-case-{1,2,3}` on each card

**FR-7:** Page MUST render a "Get Access" CTA section with two buttons: primary "Apply for design partner program" (mailto for MVP) and secondary "Sign up & start building" (link to `/register?intent=agent`).
- **Description:** Conversion section. The mailto pre-populates a contact email. The signup link takes the user into the existing registration flow.
- **Acceptance Criteria:**
  - Primary CTA `<a href="mailto:tech.fernando.gomes@gmail.com?subject=...&body=...">` with templated subject "Design Partner Program — Interview Me MCP" and body prompting use-case
  - Secondary CTA links to `${import.meta.env.BASE_URL}register?intent=agent`
  - `data-testid="agents-cta-design-partner"` on primary, `agents-cta-signup` on secondary
  - `?intent=agent` query param is consumed by `RegisterPage` to (optionally, later) route the user to a dedicated post-signup welcome step — out of scope for this spec; param just needs to be plumbed through without erroring

**FR-8:** Page MUST render a footer with: Smithery badge, GitHub link, docs link, pricing link, language selector, app version.
- **Description:** Standard public-page footer aligned with the existing `LandingPage.tsx` pattern, plus three new agent-specific links.
- **Acceptance Criteria:**
  - Smithery badge image: `<img src="https://smithery.ai/badges/<slug>.svg" alt="Smithery server" />` linking to the Smithery listing
  - GitHub link to `https://github.com/<org>/interview-me` (or whatever the monorepo URL is post-migration)
  - Docs link to `${import.meta.env.BASE_URL}docs/api` (placeholder if springdoc isn't published yet — page can link to a `/api/swagger-ui` route or a future docs site)
  - Pricing link to `${import.meta.env.BASE_URL}pricing` (placeholder; OK if 404 today — flagged as known)
  - `LanguageSelector` reused from existing layout
  - `AppVersion` reused from existing layout
  - `data-testid="agents-footer"` on the footer

**FR-9:** Page MUST emit SEO meta tags + Open Graph + Twitter Card metadata for `/agents`.
- **Description:** When shared on LinkedIn / X / Slack / Discord, the link MUST render with a proper preview card.
- **Acceptance Criteria:**
  - `<title>Interview Me — Agent-Native Talent Layer | OAuth2 + MCP API</title>`
  - `<meta name="description" content="The first agent-native talent layer. OAuth2 + Public API + MCP server. 10 tools shipped to Smithery. Built for AI agents from day 1.">` (max 160 chars)
  - `<meta property="og:title" ...>`, `<meta property="og:description" ...>`, `<meta property="og:image" content="https://apps.fhgomes.com/interviewme-app/og/agents.png">` (1200×630 PNG)
  - `<meta property="og:url" content="https://apps.fhgomes.com/interviewme-app/agents">`
  - `<meta name="twitter:card" content="summary_large_image">` + twitter:title/description/image
  - Localized version: pt-BR variant of og:description
  - The OG image asset (`og/agents.png`) is shipped in `frontend/public/og/agents.png` and reachable as a static asset

**FR-10:** Page MUST be fully bilingual (en + pt-BR).
- **Description:** New `agents.json` namespace under `frontend/src/locales/{en,pt-BR}/`. Hero, why-us, quickstart prose (NOT code), tools-list copy, use-cases, CTAs, footer all translated.
- **Acceptance Criteria:**
  - `agents.json` exists in both locale dirs
  - Switching the language selector swaps all copy on `/agents`
  - Code blocks remain in English (no translation) — the `claude mcp add` command and cURL stay literal
  - `i18next-parser` (or equivalent extraction tool, if used) does not flag missing keys

**FR-11:** Page MUST render a Smithery badge above the footer linking to the published listing.
- **Description:** Static `<img>` tag pointing to Smithery's badge endpoint. When the listing is live, the badge shows install count / popularity.
- **Acceptance Criteria:**
  - Badge `<img>` src is the Smithery-hosted URL for `@interview-me/mcp`
  - Badge has `loading="lazy"` and `width`/`height` attrs to avoid CLS
  - Badge link target is `https://smithery.ai/server/@interview-me/mcp` (or whatever the actual slug ends up being)
  - If the listing doesn't exist yet (pre-publish), the badge area shows a fallback "Coming soon on Smithery" pill

**FR-12:** Smithery manifest YAML (`mcp/smithery.yaml`) MUST exist and conform to the Smithery v1 manifest schema.
- **Description:** The single source of truth Smithery reads to register the server. Fields: name, description, homepage, repository, license, runtime, tools list with descriptions, env-var declarations, version.
- **Acceptance Criteria:**
  - File `mcp/smithery.yaml` validates against the published Smithery JSON Schema (fetched in CI)
  - `name: @interview-me/mcp` (or fallback scope per edge case)
  - `description` ≤ 200 chars
  - `homepage`: `https://apps.fhgomes.com/interviewme-app/agents`
  - `tools` array enumerates all 10 tools (mirrors FR-5)
  - `env` declares: `INTERVIEW_ME_OAUTH_CLIENT_ID`, `INTERVIEW_ME_OAUTH_CLIENT_SECRET`, `INTERVIEW_ME_API_BASE_URL` (default `https://apps.fhgomes.com/interviewme-app/api/public/v1`)
  - `runtime: node ≥ 20`
  - `license: MIT` (or whatever the project license is — TBD with maintainer)

**FR-13:** `mcp/README.md` MUST exist and be agent-installer-friendly (this is what npm + Smithery surface as the README).
- **Description:** First-screen content optimized for the user who lands on `npmjs.com/package/@interview-me/mcp` or `smithery.ai/server/@interview-me/mcp`. Lead with the install command, then auth setup, then tool catalog with examples.
- **Acceptance Criteria:**
  - File `mcp/README.md` exists
  - First H1 is the package name + tagline
  - First H2 is "Install" with `claude mcp add interview-me npx @interview-me/mcp` in a fenced code block
  - Section "Authentication" walks through provisioning an OAuth2 client at `/api-clients`
  - Section "Tools" enumerates all 10 tools with name + description + an example invocation block
  - Section "Examples" links to `examples/` folder in the repo with concrete agent-loop snippets (CrewAI, OpenAI Agents SDK, Anthropic SDK)
  - Section "Support" links to `/agents` page + GitHub Issues + email
  - README renders correctly on both npmjs.com and smithery.ai (validated by previewing in a markdown linter)

**FR-14:** `mcp/package.json` MUST be configured for public npm publishing.
- **Description:** Sets up `"publishConfig.access": "public"`, `"files"` array (only ship dist + README + LICENSE), `"bin"` for the npx invocation, repository/bugs/homepage URLs.
- **Acceptance Criteria:**
  - `"name": "@interview-me/mcp"` (or fallback)
  - `"version"` matches `smithery.yaml` version (kept in sync — release script updates both)
  - `"publishConfig": { "access": "public" }`
  - `"files": ["dist", "README.md", "LICENSE"]`
  - `"bin": { "interview-me-mcp": "./dist/index.js" }` so `npx @interview-me/mcp` works
  - `"repository"`, `"bugs"`, `"homepage"` fields populated
  - `"keywords"` array includes: `mcp`, `model-context-protocol`, `recruiting`, `talent`, `hiring`, `ats`, `oauth2`, `claude`, `anthropic`

**FR-15:** GitHub Actions workflow `.github/workflows/mcp-release.yml` MUST publish to npm + create GitHub Release on tag push matching `mcp-v*`.
- **Description:** Automation tying the release tag → npm publish → GitHub Release → optional Smithery refresh ping into a single CI run.
- **Acceptance Criteria:**
  - Workflow triggers on `push` event filtered to `tags: ['mcp-v*']`
  - Job runs on `ubuntu-latest`, Node 20
  - Steps: checkout → setup-node (with `registry-url: https://registry.npmjs.org`) → `npm ci` → validate `smithery.yaml` against schema → `npm test` → `npm publish --access public` → create GitHub Release with auto-changelog → optional Smithery webhook ping
  - Uses `secrets.NPM_TOKEN` for `NODE_AUTH_TOKEN`
  - Workflow fails (and does NOT publish) if any step before `npm publish` fails
  - Workflow file lives at the monorepo root (`.github/workflows/mcp-release.yml`)
  - README badge for build status (`![CI](https://github.com/<org>/<repo>/actions/workflows/mcp-release.yml/badge.svg)`) added to `mcp/README.md`

**FR-16:** Publication checklist MUST exist as a runbook documenting the one-time bootstrap + per-release steps.
- **Description:** A `mcp/PUBLISHING.md` or section in `mcp/README.md` that the maintainer follows the very first time and on every release.
- **Acceptance Criteria:**
  - Documents one-time bootstrap: claim `@interview-me` npm org, create Smithery account, register the server on Smithery, generate npm publish token, add `NPM_TOKEN` to GitHub Secrets
  - Documents release flow: bump version in `package.json` + `smithery.yaml`, commit, tag `mcp-v<version>`, push tag, watch CI
  - Documents rollback: how to deprecate a broken version on npm + remove from Smithery
  - Includes a "smoke test after publish" section: `npx @interview-me/mcp --help` should print the tool list

### User Interface Requirements

**REQ-UI-1:** `/agents` page MUST follow the existing public-page visual language.
- **Description:** Reuse MUI components (`Container`, `Paper`, `Grid`, `Typography`, `Button`, `Chip`) and the existing color palette. Stay consistent with `LandingPage.tsx`, `AboutPage.tsx`.
- **Acceptance Criteria:**
  - Light background (`#f5f5f5` or theme `background.default`)
  - Primary color for CTAs matches the rest of the site
  - Typography: `h2` for hero headline, `h4` for section headings, `body1` for paragraph copy
  - Sections separated by consistent vertical spacing (e.g., `py: { xs: 6, md: 10 }`)

**REQ-UI-2:** Page MUST be responsive across mobile (375 px), tablet (768 px), and desktop (1366 px+).
- **Description:** Hero stays readable on mobile; 3-card sections collapse to 1-column; quickstart code blocks scroll horizontally without breaking layout.
- **Acceptance Criteria:**
  - Tested via Playwright at `viewport: { width: 375, height: 667 }`, `768x1024`, `1366x768`, `1920x1080`
  - No horizontal page scrollbar at any breakpoint (code-block internal scroll OK)
  - Hero CTAs stack vertically on mobile, side-by-side on tablet+

**REQ-UI-3:** Page MUST have stable `data-testid` on every major surface for analytics + E2E.
- **Description:** Following the Wave 0–10 convention.
- **Acceptance Criteria:**
  - Section-level testids: `agents-hero`, `agents-why-us`, `agents-quickstart`, `agents-tools-list`, `agents-use-cases`, `agents-get-access`, `agents-footer`
  - Per-element testids on CTAs, cards, code blocks, copy buttons (enumerated in FR-2 → FR-8)

### Data Requirements

**REQ-DATA-1:** Tool catalog data (10 tools) MUST live in a single source-of-truth file consumed by both the page AND the Smithery manifest.
- **Description:** Avoid drift between the `/agents` page list and the `smithery.yaml` tool list. One source, two consumers.
- **Acceptance Criteria:**
  - JSON or YAML file at `mcp/tools.json` (or similar)
  - `frontend/src/components/agents/AgentsToolsList.tsx` imports and renders this file (build-time copy is acceptable)
  - `mcp/smithery.yaml` is generated from / cross-validated against this file (at minimum, a CI check warns if they diverge)
  - Schema: `[{ name, description, inputSchema, outputShape, billingTier: "free" | "coin-debited" }, ...]`

---

## Success Criteria

The feature will be considered successful when:

1. **`/agents` page is live on PROD** at `https://apps.fhgomes.com/interviewme-app/agents` and renders correctly in en + pt-BR.
   - Measurement: manual visit + Playwright E2E green on PROD env profile

2. **Smithery listing exists** at `https://smithery.ai/server/@interview-me/mcp` (or fallback scope) showing all 10 tools and the install command.
   - Measurement: visit URL, confirm presence of all 10 tools and the `npx` install line

3. **`@interview-me/mcp` is installable from npm** — `claude mcp add interview-me npx @interview-me/mcp` works on a clean machine.
   - Measurement: spin up a fresh Docker container, run the install, verify Claude Code lists the tools

4. **Quickstart copy-paste flow works in <5 minutes for a Claude-Code-savvy user.**
   - Measurement: 3 user tests (one ICP-A devrel, one ICP-C builder, one fresh — recorded TTFQ time)

5. **CI/CD release pipeline ships a new MCP version end-to-end on tag push.**
   - Measurement: tag `mcp-v0.1.0`, watch CI green, verify npm + GitHub Release + Smithery within 1 hour

6. **Page Lighthouse Performance ≥ 90 on mobile, Accessibility ≥ 95.**
   - Measurement: Lighthouse CI run on the PROD URL

7. **At least 1 ICP-C design-partner inquiry within 30 days of launch.**
   - Measurement: count mailto-driven inbound emails OR Tally form submissions tagged "agents page"

8. **Smithery install count ≥ 10 within 60 days** (early validation signal — does NOT need to be huge).
   - Measurement: Smithery's published install metric on the listing page

9. **GA4/Pixel event firing** (when the analytics wrapper is wired per backlog) — pageview on `/agents` and CTA-click events on `agents-cta-design-partner` and `agents-quickstart-copy-mcp`.
   - Measurement: GA4 DebugView shows events when triggered

---

## Key Entities

This feature does not introduce new persisted entities. It produces:

- A static page (`Agents.tsx`) and 7 sub-components — no DB writes
- A static Smithery manifest YAML — config-as-code, in git
- A static npm-publish-ready package — already covered by spec 031's existing `mcp/` workspace
- A GitHub Actions workflow file — config-as-code, in git
- An i18n namespace (`agents.json` × 2 locales) — flat translation files

---

## Dependencies

### Internal Dependencies

- **Spec 031 — MCP Catalog v0.1** (BLOCKING): The `@interview-me/mcp` package and its 10 tools must exist before they can be published. 032 cannot ship without 031.
- **Wave 21 (`v1.40.0`) — Public API + OAuth2** (SHIPPED): The `/api/public/v1/*` endpoints and `/api-clients` admin page are referenced from the quickstart. Already in PROD.
- **Wave 18 — Google Sign-In** (SHIPPED): The "Sign up & start building" CTA leverages existing register/login flow.
- **Spec 010 — Internationalization** (SHIPPED): The page reuses the i18n infrastructure and `LanguageSelector`.
- **`docs/MONOREPO_MIGRATION_PLAN.md`** (NOT YET EXECUTED): The Smithery publication assumes `mcp/` is a folder in the monorepo. If the migration hasn't happened, the workflow and paths need a one-line adjustment to point at the `interview-me-mcp-prj` sibling repo. Prefer to execute the monorepo migration before 032 lands.

### External Dependencies

- **Smithery** (`smithery.ai`): Third-party MCP registry. Manifest schema is the source of truth for the YAML format. If Smithery changes its schema, this spec needs an update.
- **npmjs.com**: Package registry. Requires an `@interview-me` org to be claimed (or fallback to `@fhgomes`).
- **GitHub Actions**: CI runner. Needs `NPM_TOKEN` secret configured at the repo or org level.
- **Anthropic Claude Code**: The primary install path validates via `claude mcp add`. If Claude Code's MCP install command syntax changes, the quickstart copy needs an update.
- **(Optional) Tally** (`tally.so`): Form vendor for Variant B of the design-partner CTA. Not blocking for MVP.

---

## Assumptions

1. **The `mcp/` directory exists as a monorepo workspace** (per `docs/MONOREPO_MIGRATION_PLAN.md`). If the migration hasn't happened by 032's start date, the maintainer either (a) executes the ~80min monorepo migration first or (b) reaches across to the sibling `interview-me-mcp-prj/` repo for the npm publish.

2. **Spec 031 has shipped or is shipping in parallel** — there is a concrete `@interview-me/mcp` package with 10 tools to publish. If 031 is delayed, 032 ships the page without the Smithery half (page can link to "coming soon").

3. **The `@interview-me` npm scope is available** OR the maintainer accepts the `@fhgomes/interview-me-mcp` fallback. Decision is made at the start of the plan phase, not during the spec.

4. **Smithery's v1 manifest schema is stable enough** that ours won't break in the next 90 days. Smithery is early-stage; if they break the schema, that's a separate maintenance task.

5. **The maintainer has admin access** to (a) GitHub Actions secrets on the monorepo, (b) the npm org once created, (c) Smithery account once created. These are bootstrap actions, NOT recurring.

6. **Page traffic is small enough** that we don't need a CDN or special caching beyond the existing nginx + Cloudflare setup. `/agents` is just another route on the SPA — no special handling.

7. **No AB testing on the page in MVP** — we ship one variant. AB testing of hero copy / CTA wording is a fast-follow once we have traffic.

8. **OG image (`og/agents.png`) is hand-designed** — either by the maintainer in Figma/Canva, OR by an AI image generator at 1200×630. This is a 1-hour design task, not a development task. Spec assumes the asset will exist before launch.

9. **Pricing page does NOT need to exist for 032 to ship** — the footer link can point to a placeholder. Pricing is a separate concern.

10. **No backend code changes** — confirmed by reading the page brief. The Public API + OAuth2 chain is already shipped (Wave 21 + 22).

---

## Out of Scope

The following are explicitly excluded from this feature:

1. **Server-side rendering (SSR) of `/agents`** — today's stack is Vite SPA. SEO meta tags work via static `index.html` + react-helmet-style injection. SSR is a separate, larger architectural change. Pre-rendering at build time (vite-plugin-prerender) is a fast-follow if SEO needs a boost.

2. **A full developer documentation site** — the docs link in the footer can point to `/api/swagger-ui` (springdoc OpenAPI UI) or a future `/docs` route. Building a Mintlify-style docs site is out of scope.

3. **Pricing page** — referenced from the footer but not built here. Separate spec.

4. **Tally form integration (Variant B of design-partner CTA)** — MVP ships with mailto. Tally is a hot-swap later, no code change required.

5. **GA4 / Meta Pixel implementation** — the page emits stable `data-testid` so when the analytics wrapper lands (per the marketplace polish backlog), `/agents` is automatically instrumented. Wiring up the wrapper is a separate spec.

6. **Examples folder content** — the spec references `mcp/examples/{recruiter-agent,ats-augmentation,sourcing-automation}` but populating those with working code is part of spec 031 or a follow-up. 032 only needs the *links* to be valid (404 OK for MVP).

7. **Fundraising deck / Investor narrative one-pager** — the strategy doc has the "Why this / Why now / Why you / Why win" content; turning it into a public-facing investor page is out of scope.

8. **Backend changes** — no new endpoints, no DB schema changes, no service-layer changes. Anything backend-related is a sign that scope crept.

9. **`/agents` analytics dashboard for the maintainer** — no admin view of pageviews / CTA clicks beyond GA4. Admin dashboard is a fast-follow.

10. **Smithery's "verified" / "official" badge** — that's a Smithery process step we apply for after the listing is live and stable. Not blocking for 032.

11. **Multiple languages beyond en + pt-BR** — Spanish, French, Japanese — all out of scope. Current i18n stack supports adding more locales without re-architecture, but it's not on this spec.

12. **MCP user-delegated PKCE flow integration** — the page links to `/api-clients` which uses `client_credentials`. The user-delegated PKCE flow lands in Phase 4 (per `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md`); the page should mention it as "coming soon" but not require it.

---

## Security & Privacy Considerations

### Security Requirements

- **No real credentials in code samples** — `<YOUR_TOKEN>` / `<YOUR_CLIENT_ID>` placeholders only. Reviewer checks every code block.
- **OAuth2 client provisioning happens on `/api-clients`** — protected by login. The `/agents` page itself is fully anonymous and only *links* to the credential-management surface.
- **CORS not affected** — `/agents` is same-origin (Spring Boot serves the SPA from the same domain as `/api/*`). No new CORS rules.
- **Rate limiting on the page itself is NOT a concern** — it's a static page served from the SPA bundle. Rate limiting on the Public API endpoints it documents is already covered by Wave 23+ Phase 6 (out of scope here).
- **Smithery listing does NOT contain credentials** — the manifest declares `env` var *names*, not values. Users provide their own at install time.
- **GitHub Actions secret hygiene** — `NPM_TOKEN` is scoped to `@interview-me` org only, with publish-only permission, rotatable.

### Privacy Requirements

- **No tracking cookies on `/agents`** without consent — page is pure static. GA4 wrapper (when added per backlog) MUST honor the existing consent flow used elsewhere on the site.
- **No PII collected** — the design-partner CTA goes to the user's mail client (mailto). They voluntarily send an email; no form on our infra captures data without explicit submit.
- **Smithery may share install counts** — that's per-package metadata, not per-user PII. Acceptable.

---

## Performance Expectations

- **First Contentful Paint (FCP):** ≤ 1.5s on 3G (Lighthouse mobile)
- **Largest Contentful Paint (LCP):** ≤ 2.5s on 3G
- **Total Blocking Time (TBT):** ≤ 200ms
- **Cumulative Layout Shift (CLS):** ≤ 0.1 (lazy-loaded badge MUST have width/height)
- **Page bundle delta:** ≤ 25 KB gzipped (no new heavy deps; reuse existing MUI + i18next)
- **Time to first MCP query (TTFQ):** ≤ 5 minutes for a Claude-Code-savvy user
- **Smithery refresh after npm publish:** ≤ 1 hour

---

## Error Handling

### Error Scenarios

**ERROR-1:** User on `/agents` clicks "Provision an OAuth2 client" but is not logged in.
- **User Experience:** Redirected to `/login?redirect=/api-clients` per existing route-protection pattern.
- **Recovery Path:** Sign in → land on `/api-clients` → continue the quickstart.

**ERROR-2:** User clicks the Smithery badge but the listing isn't live yet.
- **User Experience:** Either (a) the badge `<img>` 404s gracefully (we use a fallback "Coming soon" pill), OR (b) the link target 404s on Smithery's side.
- **Recovery Path:** The fallback "Coming soon" pill is shown until the listing is verified live; switch to the live badge in a follow-up commit.

**ERROR-3:** CI workflow fails after `npm publish` succeeds (e.g., GitHub Release step errors).
- **User Experience:** npm has the new version but no GitHub Release page exists.
- **Recovery Path:** Maintainer manually creates the Release from the existing tag. Workflow is idempotent — re-running it skips already-published versions (or fails fast if `npm publish` sees a version conflict; that's the desired behavior).

**ERROR-4:** Smithery rejects the manifest after npm publish.
- **User Experience:** npm install works, but the Smithery listing doesn't reflect the new tools.
- **Recovery Path:** Schema validation step in CI runs BEFORE `npm publish` (FR-15) — if the manifest is invalid, npm publish never runs. So this scenario is preventable, not recoverable.

**ERROR-5:** A code-block "Copy" button fails (e.g., browser blocks `navigator.clipboard.writeText`).
- **User Experience:** Toast: "Couldn't copy — please select and Ctrl+C manually."
- **Recovery Path:** The text is still selectable; user copies manually. No data loss.

---

## Testing Scope

### Test Categories

**Functional Testing:**
- E2E test (Playwright): navigate to `/agents`, assert all 7 sections render with correct testids, assert quickstart code-block contains the exact `claude mcp add` string, assert all 10 tool cards render, assert the design-partner CTA has a mailto href.
- E2E test (Playwright): switch language to pt-BR via `LanguageSelector`, assert hero copy switches to Portuguese.
- E2E test (Playwright): on mobile viewport (375 px), assert no horizontal page scroll.
- Unit test (Vitest): `AgentsToolsList` component renders 10 cards from a mock tools array.
- Schema validation test (CI): `mcp/smithery.yaml` validates against the Smithery JSON Schema.
- Smoke test post-publish: `npx @interview-me/mcp --help` exits 0 and prints tool list (this is a manual checklist item from FR-16, not a CI test).

**User Acceptance Testing:**
- ICP-C builder visits `/agents` cold, follows the quickstart, runs first MCP query within 5 minutes.
- ICP-C builder fills design-partner CTA (mailto) and the maintainer receives the email.
- pt-BR speaker reads the page top-to-bottom and reports any awkward translations.

**Edge Case Testing:**
- Page renders correctly with JS disabled (SEO meta tags + minimal text in static HTML — does NOT need full functionality, but the OG card must work for social shares).
- Quickstart cURL example pasted as-is into a terminal returns 401 (because `<YOUR_TOKEN>` is the literal placeholder); user is expected to substitute. Document this in the README.

---

## Clarifications Needed

[NEEDS CLARIFICATION: Is the `@interview-me` npm org claimable, or do we ship under `@fhgomes`? Decision happens at plan kickoff.]

[NEEDS CLARIFICATION: Does Smithery currently expose a webhook / API to refresh a listing on demand, or do we rely on their npm-watcher polling? If the latter, the optional Smithery-refresh step in CI is a no-op — confirm via `smithery.ai/docs`.]

[NEEDS CLARIFICATION: Is the OG image (`og/agents.png`) being hand-designed, or do we generate it programmatically with a Vercel-OG-style endpoint? MVP assumes hand-designed; programmatic OG is a fast-follow.]

---

## Notes

**Why this matters for fundraising / strategy:**

Per `2026-05-06-positioning-icp-narrative.md`, ICP-C is the **prova de janela** wedge — Interview Me's bet that the MCP/agent-protocols window is open *now*, 12–18 months ahead of LinkedIn/Greenhouse reacting. ICP-C doesn't pay the bills (ICP-B does), but ICP-C is the wedge that turns Interview Me from "career platform with a chat widget" into "the first agent-native talent layer" — which is a Series A narrative, not a SMB SaaS narrative.

The `/agents` page + Smithery listing are the **bare minimum** distribution surfaces for ICP-C. Without them, the wedge cannot be tested. With them, even 3 design-partner conversations in 90 days (per the strategy doc's Sinais 90d) is enough to validate the bet.

**Reuse over rebuild:**

This spec deliberately reuses (a) `LandingPage.tsx` visual language, (b) `LanguageSelector`, (c) `AppVersion`, (d) i18n infra, (e) `/api-clients` admin page, (f) the Wave 21 OAuth2 + Public API stack. The only net-new artifacts are: 1 page component, 7 sub-components, 1 i18n namespace × 2 locales, 1 Smithery manifest YAML, 1 README, 1 GitHub Actions workflow, 1 OG image. Nothing in the backend changes.

**Smithery as a moat (or not):**

Being early on Smithery is a soft moat. If Interview Me lands on the Smithery homepage's featured row in the first 90 days, that's a 6-month head start on every recruiting MCP that follows. If we miss that window, the page is still useful (direct devrel surface) — but the compounding effect is smaller.

---

## Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0   | 2026-05-06 | Initial specification — A2 wedge enablement (Smithery + `/agents` landing) | Fernando Gomes |
