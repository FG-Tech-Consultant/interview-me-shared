# Implementation Plan: Smithery Publication + `/agents` Landing Page (A2)

**Feature ID:** 032-smithery-agents-landing
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Executive Summary

This plan delivers the A2 wedge — a public devrel surface (`/agents` page) plus a Smithery publication pipeline — with **zero backend changes**. The runtime layer is already shipped (Wave 21 Public API + spec 031 MCP catalog); 032 is pure distribution.

The work splits into three coherent tracks:

1. **Frontend track** — one new public route, one page component (`Agents.tsx`), seven sub-components (`AgentsHero`, `AgentsWhyUs`, `AgentsQuickstart`, `AgentsToolsList`, `AgentsUseCases`, `AgentsCTA`, `AgentsFooter`), one i18n namespace × 2 locales, SEO meta tags via `react-helmet-async` (or the existing `PublicProfileSeo` pattern), one OG image asset (1200×630). Reuses MUI, the existing color palette, `LanguageSelector`, `AppVersion`. Bundle delta target: ≤25 KB gzipped.

2. **Smithery / npm publication track** — Smithery manifest YAML (`mcp/smithery.yaml`) validated against the Smithery v1 schema, npm-publish-ready `mcp/package.json` config (`publishConfig.access: public`, `bin`, `files`, `keywords`), agent-installer-friendly `mcp/README.md`, publication runbook (`mcp/PUBLISHING.md`). One source of truth for the 10 tools (`mcp/tools.json`) consumed by both the page and the manifest.

3. **CI/CD automation track** — single GitHub Actions workflow (`.github/workflows/mcp-release.yml`) triggered on `mcp-v*` tag pushes; validates manifest schema, runs tests, publishes to npm, creates GitHub Release with auto-changelog, optionally pings Smithery's refresh API (if available).

**Key Deliverables:**
- Public route `/agents` rendering hero + why-us + quickstart + 10-tool catalog + use cases + design-partner CTA + footer, fully bilingual (en + pt-BR)
- `@interview-me/mcp` package installable via `claude mcp add interview-me npx @interview-me/mcp` and listed on Smithery
- Automated tag-driven release pipeline (npm + GitHub Release + Smithery refresh)
- Playwright E2E spec covering the `/agents` page top-to-bottom

**Timeline:** ~3 days (24 hours of focused work, distributed across frontend, manifest, CI, copy, and design)
**Complexity:** Medium (lots of moving parts but no architecturally hard problems — heavy lift is content/copy and the manifest schema)

---

## Constitution Check

### Applicable Principles Validation

**✅ Principle 1: Simplicity First**
- **Alignment:** New page reuses MUI components, existing color palette, existing i18n stack. No new state-management primitives, no new HTTP clients, no new build tooling.
- **Evidence:** `Agents.tsx` ≤ 300 lines (constitutional limit); each sub-component ≤ 150 lines; all data flows through existing `react-i18next` + React Router.
- **Gate:** PASSED

**✅ Principle 2: Containerization as First-Class Citizen**
- **Alignment:** `/agents` is bundled into the existing frontend build → already packaged in the Spring Boot fat JAR per the Vite + bootJar pipeline. No Dockerfile changes.
- **Evidence:** `bash buildImage.sh` produces the same Docker image with the new page included as static assets under `sboot/build/resources/main/static/`.
- **Gate:** PASSED

**Principle 3: Modern Java Standards**
- **Gate:** N/A — frontend + tooling only, no Java touched.

**Principle 4: Data Sovereignty / Multi-Tenant Isolation**
- **Gate:** N/A — `/agents` is fully public, anonymous, stateless. No tenant context, no DB writes.

**Principle 5: AI Integration / LLM Management**
- **Gate:** N/A — page documents the existing LLM-backed Public API; does not invoke LLMs itself.

**✅ Principle 6: Observability and Debugging**
- **Alignment:** Stable `data-testid` on every section, CTA, code block, copy button. Future GA4/Pixel wrapper hooks in without code changes.
- **Evidence:** Testid taxonomy listed in spec FR-2 → FR-8 + REQ-UI-3.
- **Gate:** PASSED

**✅ Principle 7: Security and Credential Management**
- **Alignment:** Code samples use `<YOUR_TOKEN>` / `<YOUR_CLIENT_ID>` placeholders. OAuth2 client provisioning happens on the protected `/api-clients` page (Wave 21). Smithery manifest declares env-var *names*, never values.
- **Evidence:** Reviewer pre-commit check on every PR touching `mcp/README.md` or `Agents.tsx` — no real secrets allowed.
- **Gate:** PASSED

**Principle 8: Multi-Tenant Architecture**
- **Gate:** N/A — page is public, anonymous, no tenant context.

**✅ Principle 9: Freemium Model and Coin-Based Monetization**
- **Alignment:** Each tool card on `/agents` (and each tool entry in `tools.json`) declares `billingTier: "free" | "coin-debited"`. Footer links to pricing.
- **Evidence:** `mcp/tools.json` schema enforces the field; component renders a colored Chip (green for free, amber for coin-debited).
- **Gate:** PASSED

**✅ Principle 10: Full-Stack Modularity and Separation of Concerns**
- **Alignment:** Page component ≤ 300 lines per the constitutional rule for React. 7 sub-components in `frontend/src/components/agents/`, each with a single responsibility.
- **Evidence:** Component decomposition: `AgentsHero` (≤80 lines), `AgentsWhyUs` (≤100 lines), `AgentsQuickstart` (≤120 lines, includes Copy button), `AgentsToolsList` (≤150 lines), `AgentsUseCases` (≤100 lines), `AgentsCTA` (≤80 lines), `AgentsFooter` (≤100 lines).
- **Gate:** PASSED

**Principle 11: Database Schema Evolution**
- **Gate:** N/A — no schema changes.

**Principle 12: Async Job Processing**
- **Gate:** N/A.

**Principle 13: LinkedIn Compliance**
- **Gate:** N/A.

**Principle 14: Event-Driven Architecture**
- **Gate:** N/A.

### Overall Constitution Compliance: ✅ PASSED

No principles violated. Three N/A. Six PASSED. The remaining principles map to backend / infrastructure concerns the page does not touch.

---

## Technical Architecture

### Component Diagram

```
┌─────────────────────────────────────────────────────────────────┐
│                  User's Browser (Anonymous)                      │
│                                                                  │
│  GET /interviewme-app/agents                                    │
└────────────────────────────┬─────────────────────────────────────┘
                             │
                             │ static SPA shell
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│             Spring Boot (Wave 21 — already shipped)              │
│  Serves /interviewme-app/* SPA bundle + /api/public/v1/*         │
└─────────────────────────────────────────────────────────────────┘
                             │
                             │ React Router resolves /agents
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│                       Agents.tsx (NEW)                           │
│  ┌───────────────────────────────────────────────────────────┐  │
│  │  <AgentsHero />        (FR-2)  data-testid=agents-hero    │  │
│  │  <AgentsWhyUs />       (FR-3)  3 differentiation cards    │  │
│  │  <AgentsQuickstart />  (FR-4)  2 code blocks + copy btn   │  │
│  │  <AgentsToolsList />   (FR-5)  10 cards from tools.json   │  │
│  │  <AgentsUseCases />    (FR-6)  3 persona-driven cards     │  │
│  │  <AgentsCTA />         (FR-7)  mailto + signup buttons    │  │
│  │  <AgentsFooter />      (FR-8)  smithery + github + i18n   │  │
│  └───────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────┘
                             │
                             │ reads
                             ▼
        ┌─────────────────────────────────┐
        │    mcp/tools.json (NEW, SoT)    │  also consumed by:
        │    10-tool catalog              │  → mcp/smithery.yaml
        │                                 │  → mcp/README.md
        └─────────────────────────────────┘  (CI cross-validates)


─────────── Smithery Publication Track (separate from runtime) ───────────

  git tag mcp-v0.1.0
        │
        ▼
  ┌────────────────────────────────────────────────────────┐
  │  .github/workflows/mcp-release.yml  (NEW)              │
  │  1. checkout                                           │
  │  2. validate mcp/smithery.yaml against schema          │
  │  3. npm ci + npm test  (in mcp/)                       │
  │  4. npm publish --access public                        │
  │  5. create GitHub Release w/ auto-changelog            │
  │  6. (optional) curl POST Smithery refresh endpoint     │
  └────────────────────────────────────────────────────────┘
        │
        ├─→ npmjs.com/@interview-me/mcp
        ├─→ github.com/<org>/repo/releases
        └─→ smithery.ai/server/@interview-me/mcp
```

### Request Flow: Anonymous user lands on `/agents` and runs first MCP query

```
1. User clicks https://apps.fhgomes.com/interviewme-app/agents from social media
2. Cloudflare → nginx (opc-nginx-gateway) → Spring Boot returns the SPA shell
3. React Router matches /agents → renders <Agents /> page
4. Agents.tsx mounts: react-helmet-async injects <title> + OG tags into <head>
5. Sub-components render in order; tool list reads from imported mcp/tools.json (built into the bundle)
6. User scrolls to <AgentsQuickstart />, clicks Copy on `claude mcp add interview-me npx @interview-me/mcp`
7. User pastes into terminal → npx fetches @interview-me/mcp from npm → MCP server boots
8. User clicks "Provision an OAuth2 client →" link → ProtectedRoute redirects to /login → user signs up → /api-clients
9. User creates an api-client, copies client_id + client_secret (one-time reveal), pastes into MCP env config
10. Claude Code reconnects → lists 10 tools → user runs `search_candidates(...)` → API call goes to /api/public/v1/...
```

---

## Technology Stack

### Core Framework

- **React 18.x** + **TypeScript** (existing)
- **MUI 5.x** (existing — `Container`, `Paper`, `Grid`, `Typography`, `Button`, `Chip`, `Box`)
- **react-router-dom 6.x** (existing — for the new `/agents` route)
- **react-i18next** (existing — for the new `agents.json` namespace)
- **Vite** (existing — `base: '/interviewme-app/'`)

### New Dependencies

**Frontend (`src/frontend/package.json`):**

```json
{
  "dependencies": {
    "react-helmet-async": "^2.0.5"  // ONLY if not already present;
                                     // otherwise reuse existing PublicProfileSeo pattern
  }
}
```

Audit step in tasks: check if `react-helmet-async` is already a dependency. If `PublicProfileSeo.tsx` uses a different mechanism (e.g., direct `document.head` manipulation in a `useEffect`), reuse that pattern instead of adding a new dep.

**MCP (`mcp/package.json`) — modifications, no new deps:**

Existing 031 deps stay. Add publish-time fields:
- `publishConfig.access: "public"`
- `files: ["dist", "README.md", "LICENSE"]`
- `bin: { "interview-me-mcp": "./dist/index.js" }`
- `keywords: ["mcp", "model-context-protocol", "recruiting", "talent", "hiring", "ats", "oauth2", "claude", "anthropic"]`
- `repository`, `bugs`, `homepage`

**CI (`.github/workflows/mcp-release.yml`):**

- `actions/checkout@v4`
- `actions/setup-node@v4`
- `softprops/action-gh-release@v2` (for the GitHub Release step with auto-changelog)
- No custom Docker images needed; runs on `ubuntu-latest`.

### Frontend Modules

**New Files:**

```
src/frontend/src/
├── pages/
│   └── Agents.tsx                            (NEW, ≤300 lines)
├── components/
│   └── agents/                               (NEW directory)
│       ├── AgentsHero.tsx                    (NEW, ≤80 lines)
│       ├── AgentsWhyUs.tsx                   (NEW, ≤100 lines)
│       ├── AgentsQuickstart.tsx              (NEW, ≤120 lines)
│       ├── AgentsToolsList.tsx               (NEW, ≤150 lines)
│       ├── AgentsUseCases.tsx                (NEW, ≤100 lines)
│       ├── AgentsCTA.tsx                     (NEW, ≤80 lines)
│       ├── AgentsFooter.tsx                  (NEW, ≤100 lines)
│       └── AgentsSeo.tsx                     (NEW, ≤60 lines — meta tags)
├── locales/
│   ├── en/
│   │   └── agents.json                       (NEW)
│   └── pt-BR/
│       └── agents.json                       (NEW)
└── data/
    └── mcp-tools.ts                          (NEW — re-exports mcp/tools.json
                                                or duplicated build-time copy)

src/frontend/public/
└── og/
    └── agents.png                            (NEW — 1200×630 image)
```

**Modified Files:**

```
src/frontend/src/
├── App.tsx                                   (add <Route path="/agents" />)
└── i18n.ts                                   (register 'agents' namespace)
```

### MCP Workspace Modules

**New Files:**

```
mcp/
├── smithery.yaml                             (NEW — Smithery v1 manifest)
├── tools.json                                (NEW — single source of truth for 10 tools)
├── README.md                                 (NEW — agent-installer-friendly)
├── PUBLISHING.md                             (NEW — runbook)
└── examples/                                 (NEW — placeholder; populated in 031 or follow-up)
    ├── recruiter-agent/
    ├── ats-augmentation/
    └── sourcing-automation/
```

**Modified Files:**

```
mcp/
└── package.json                              (add publishConfig, files, bin, keywords)
```

### CI/CD Modules

**New File:**

```
.github/workflows/
└── mcp-release.yml                           (NEW)
```

### External Services/Tools

- **Smithery** (`smithery.ai`) — third-party registry; one-time bootstrap (claim org, register server)
- **npmjs.com** — package registry; one-time bootstrap (claim `@interview-me` org or fall back to `@fhgomes`)
- **GitHub Actions** — CI runner; secrets: `NPM_TOKEN`
- **(Optional) Tally** (`tally.so`) — form for design-partner CTA Variant B; not blocking

---

## Service Decomposition

### Frontend Components (TypeScript)

**`Agents.tsx`** (page-level orchestrator)
- Responsibility: Route handler for `/agents`; composes the 7 sub-sections.
- Line count estimate: ≤ 200 lines (mostly imports + section composition).
- Dependencies: `useTranslation('agents')`, `<AgentsSeo />`, `<AgentsHero />`, `<AgentsWhyUs />`, …
- Public surface: default export.

**`AgentsHero.tsx`**
- Responsibility: Headline + sub-headline + 2 CTAs.
- Line count: ≤ 80.
- Dependencies: `useTranslation`, MUI `Container`/`Typography`/`Button`.

**`AgentsWhyUs.tsx`**
- Responsibility: 3 cards (agent-native, story-grounded, bilateral).
- Line count: ≤ 100.
- Dependencies: `useTranslation`, MUI `Grid`/`Paper`. Icons from `@mui/icons-material` (already installed).

**`AgentsQuickstart.tsx`**
- Responsibility: 2 code blocks (`claude mcp add ...`, cURL) with Copy buttons.
- Line count: ≤ 120.
- Dependencies: `useTranslation`, MUI; clipboard via `navigator.clipboard.writeText`.
- Notes: NO syntax-highlighting library — keep bundle small. Uses `<pre><code>` with a CSS theme.

**`AgentsToolsList.tsx`**
- Responsibility: Renders 10 tool cards from `data/mcp-tools.ts`.
- Line count: ≤ 150.
- Dependencies: `useTranslation`, MUI `Grid`/`Paper`/`Chip`. Tool data imported as a typed array.

**`AgentsUseCases.tsx`**
- Responsibility: 3 persona-driven cards with links to GitHub examples.
- Line count: ≤ 100.
- Dependencies: `useTranslation`, MUI.

**`AgentsCTA.tsx`**
- Responsibility: "Get Access" section with mailto + signup CTAs.
- Line count: ≤ 80.
- Dependencies: `useTranslation`, MUI `Button`. Mailto template assembled from i18n strings.

**`AgentsFooter.tsx`**
- Responsibility: Smithery badge, GitHub/docs/pricing links, language selector, app version.
- Line count: ≤ 100.
- Dependencies: `useTranslation`, `LanguageSelector` (existing), `AppVersion` (existing).

**`AgentsSeo.tsx`**
- Responsibility: Inject SEO meta + OG + Twitter Card tags via `react-helmet-async` (or document.head useEffect — pattern parity with `PublicProfileSeo`).
- Line count: ≤ 60.
- Dependencies: i18n for localized OG description.

### MCP Workspace Artifacts

**`mcp/tools.json`** — JSON array, single source of truth.

```jsonc
[
  {
    "name": "search_candidates",
    "description": "Find candidates by role, seniority, location, skills. Returns masked profiles (no PII).",
    "billingTier": "free",
    "inputSchema": { /* JSON Schema */ },
    "outputShape": "MaskedCandidate[]"
  },
  { "name": "get_candidate", "billingTier": "coin-debited", /* ... */ },
  /* … 8 more … */
]
```

Consumed by:
- `frontend/src/data/mcp-tools.ts` (build-time copy / re-export)
- `mcp/smithery.yaml` (CI cross-validation)
- `mcp/README.md` (manually authored but cross-checked in CI)

**`mcp/smithery.yaml`** — declarative manifest.

```yaml
schema_version: "1"
name: "@interview-me/mcp"
description: "Agent-native talent layer. OAuth2 + Public API + 10 MCP tools."
homepage: "https://apps.fhgomes.com/interviewme-app/agents"
repository: "https://github.com/<org>/<repo>"
license: "MIT"
runtime:
  type: "node"
  version: ">=20"
env:
  - name: "INTERVIEW_ME_OAUTH_CLIENT_ID"
    required: true
    description: "OAuth2 client_id from /api-clients"
  - name: "INTERVIEW_ME_OAUTH_CLIENT_SECRET"
    required: true
    secret: true
  - name: "INTERVIEW_ME_API_BASE_URL"
    required: false
    default: "https://apps.fhgomes.com/interviewme-app/api/public/v1"
tools:
  - name: "search_candidates"
    description: "..."
  # ... 9 more ...
```

(Actual schema TBD from `smithery.ai/docs` — fetched in research step.)

**`mcp/README.md`** — agent-installer-friendly markdown.

Section order (per FR-13):
1. H1 + tagline
2. Install (single code block: `claude mcp add interview-me npx @interview-me/mcp`)
3. Authentication (provisioning OAuth2 client at `/api-clients`)
4. Tools (10 sub-headings, each with example invocation)
5. Examples (links to `examples/` folder)
6. Support (links to `/agents` + Issues + email)
7. License

**`mcp/PUBLISHING.md`** — runbook (FR-16).

Sections:
1. One-time bootstrap (claim npm org, create Smithery account, register server, generate `NPM_TOKEN`, add to GitHub Secrets)
2. Per-release flow (bump version in `package.json` + `smithery.yaml`, commit, tag `mcp-v<version>`, push tag, monitor CI)
3. Rollback (npm deprecate, Smithery removal)
4. Smoke test (`npx @interview-me/mcp --help`)

### CI Workflow

**`.github/workflows/mcp-release.yml`**

```yaml
name: MCP Release
on:
  push:
    tags:
      - 'mcp-v*'
jobs:
  release:
    runs-on: ubuntu-latest
    permissions:
      contents: write    # for github release
      id-token: write    # if we want npm provenance
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-node@v4
        with:
          node-version: '20'
          registry-url: 'https://registry.npmjs.org'
      - name: Validate Smithery manifest
        run: |
          curl -sL https://smithery.ai/schemas/smithery.schema.json -o /tmp/smithery.schema.json
          npx --yes ajv-cli validate -s /tmp/smithery.schema.json -d mcp/smithery.yaml
      - name: Install
        working-directory: mcp
        run: npm ci
      - name: Test
        working-directory: mcp
        run: npm test
      - name: Publish to npm
        working-directory: mcp
        run: npm publish --access public --provenance
        env:
          NODE_AUTH_TOKEN: ${{ secrets.NPM_TOKEN }}
      - name: Create GitHub Release
        uses: softprops/action-gh-release@v2
        with:
          generate_release_notes: true
      - name: Notify Smithery (optional)
        if: ${{ secrets.SMITHERY_REFRESH_URL != '' }}
        run: curl -X POST -H "Authorization: Bearer ${{ secrets.SMITHERY_TOKEN }}" "${{ secrets.SMITHERY_REFRESH_URL }}"
```

---

## Implementation Phases

### Phase 1: Research + Bootstrap (4h)

**Tasks:**
1. Read `https://smithery.ai/docs` to confirm v1 manifest schema, npm-watcher behavior, optional refresh API.
2. Decide npm scope: `@interview-me` vs `@fhgomes`. Claim it.
3. Create Smithery account, register the (empty) server slot.
4. Audit `react-helmet-async` presence in `frontend/package.json`; decide reuse vs add.
5. Sketch the OG image (1200×630) in Figma/Canva — export as `og/agents.png`.
6. Confirm monorepo migration status (`docs/MONOREPO_MIGRATION_PLAN.md`); if not yet done, run it (~80min) OR adapt paths.

**Deliverables:**
- Bootstrap notes in `mcp/PUBLISHING.md`
- npm + Smithery accounts ready
- OG image exported to `frontend/public/og/agents.png`

**Validation:**
- [ ] `@interview-me` (or fallback) npm org claimed
- [ ] Smithery account exists; server slot reserved
- [ ] Schema URL for Smithery manifest known
- [ ] OG image renders correctly when shared on LinkedIn (use the LinkedIn Post Inspector or similar)

---

### Phase 2: Tool catalog + Smithery manifest (4h)

**Tasks:**
1. Author `mcp/tools.json` — single source of truth, 10 tool entries with name, description, billingTier, inputSchema (skeleton OK), outputShape.
2. Author `mcp/smithery.yaml` against the schema; cross-reference `tools.json` for the tools array.
3. Run schema validation locally: `npx ajv-cli validate -s smithery.schema.json -d mcp/smithery.yaml`.
4. Author `mcp/README.md` — install / auth / tools / examples / support sections.
5. Author `mcp/PUBLISHING.md` runbook.
6. Modify `mcp/package.json`: add `publishConfig`, `files`, `bin`, `keywords`, `repository`, `bugs`, `homepage`.

**Deliverables:**
- `mcp/tools.json` validated
- `mcp/smithery.yaml` validated against Smithery schema
- `mcp/README.md` reviewed for first-screen impact
- `mcp/PUBLISHING.md` complete
- `mcp/package.json` publish-ready

**Validation:**
- [ ] `mcp/tools.json` has exactly 10 entries
- [ ] `mcp/smithery.yaml` validates against Smithery JSON Schema
- [ ] `mcp/README.md` first H2 is "Install"
- [ ] `mcp/package.json` `bin` field allows `npx @interview-me/mcp` to invoke `dist/index.js`

---

### Phase 3: Frontend skeleton (3h)

**Tasks:**
1. Create `src/frontend/src/pages/Agents.tsx` (page shell with stubs).
2. Create the 8 sub-components in `src/frontend/src/components/agents/` (skeleton with `data-testid` only).
3. Add `<Route path="/agents" element={<Agents />} />` to `App.tsx` (in the public-route block, above the `ProtectedRoute` guard).
4. Create `src/frontend/src/data/mcp-tools.ts` — re-exports / duplicates `mcp/tools.json`.
5. Register the `agents` i18n namespace in `i18n.ts`.

**Deliverables:**
- Empty `/agents` page renders with 7 visible section placeholders
- Browser navigation to `/interviewme-app/agents` returns 200 on local dev

**Validation:**
- [ ] `/agents` is reachable on `localhost:5173`
- [ ] React DevTools shows the 7 sub-components mounted
- [ ] All section testids are present in DOM

---

### Phase 4: Frontend content + i18n (5h)

**Tasks:**
1. Author `agents.json` for `en` locale — all hero/why-us/quickstart/tools/use-cases/CTA/footer copy.
2. Author `agents.json` for `pt-BR` locale — full translation.
3. Implement `AgentsHero.tsx` — headline, sub-headline, 2 CTAs.
4. Implement `AgentsWhyUs.tsx` — 3 cards.
5. Implement `AgentsQuickstart.tsx` — 2 code blocks with Copy buttons (`navigator.clipboard.writeText`).
6. Implement `AgentsToolsList.tsx` — 10 cards mapping over `mcp-tools.ts`, with billingTier Chip.
7. Implement `AgentsUseCases.tsx` — 3 persona cards.
8. Implement `AgentsCTA.tsx` — mailto + signup buttons.
9. Implement `AgentsFooter.tsx` — Smithery badge, GitHub/docs/pricing links, LanguageSelector, AppVersion.
10. Implement `AgentsSeo.tsx` — inject `<title>`, OG, Twitter Card tags.

**Deliverables:**
- Fully rendered `/agents` page in en + pt-BR
- All 10 tool cards visible with correct billingTier badges
- Quickstart Copy buttons functional
- Mailto link opens mail client with pre-populated subject/body

**Validation:**
- [ ] Switching language via `LanguageSelector` swaps all copy
- [ ] Code blocks remain in English regardless of locale
- [ ] OG meta tags visible in browser DevTools `<head>`
- [ ] Mobile viewport (375px) — no horizontal page scroll

---

### Phase 5: SEO + assets + responsive polish (2h)

**Tasks:**
1. Drop `og/agents.png` into `frontend/public/og/`.
2. Verify `<meta property="og:image">` resolves to the public asset.
3. Test in LinkedIn Post Inspector / X Card Validator — ensure preview renders.
4. Lighthouse audit on local build → fix any Performance / Accessibility regressions.
5. Mobile responsive QA at 375px / 768px / 1366px.

**Deliverables:**
- OG image renders in social preview
- Lighthouse Performance ≥ 90, Accessibility ≥ 95
- Page passes responsive QA at all 3 breakpoints

**Validation:**
- [ ] LinkedIn Post Inspector shows correct title, description, image
- [ ] Lighthouse scores meet thresholds
- [ ] No CLS jank on slow-3G throttle

---

### Phase 6: CI/CD release pipeline (3h)

**Tasks:**
1. Author `.github/workflows/mcp-release.yml` per the template above.
2. Add `NPM_TOKEN` to GitHub Secrets (granular publish-only token from npmjs.com).
3. Test the workflow end-to-end with a pre-release tag (e.g., `mcp-v0.1.0-rc.1`) — validate it actually publishes a pre-release version, doesn't blow up, and creates a GitHub Release.
4. Smoke-test: on a clean machine, `claude mcp add interview-me npx @interview-me/mcp` then list tools.
5. Confirm Smithery picks up the listing (may take up to 1 hour per FR-15 success criterion).
6. Bump tag to `mcp-v0.1.0` (proper release) and re-run.

**Deliverables:**
- Working `.github/workflows/mcp-release.yml`
- Successful pre-release publish to npm
- Smithery listing live (or pending Smithery's polling)

**Validation:**
- [ ] CI workflow triggers on tag push
- [ ] npm shows the new version
- [ ] GitHub Release page exists with auto-generated notes
- [ ] `npx @interview-me/mcp --help` works on a fresh machine

---

### Phase 7: E2E test (2h)

**Tasks:**
1. Author `e2e/src/tests/agents/agents.public.spec.ts`:
   - navigate to `agents` (relative path per CLAUDE.md subpath rule)
   - assert hero, why-us, quickstart, tools-list, use-cases, get-access, footer testids visible
   - assert quickstart MCP code-block contains the exact `claude mcp add interview-me npx @interview-me/mcp` string
   - assert exactly 10 tool cards render
   - assert the mailto link target on `agents-cta-design-partner`
2. Author `e2e/src/tests/agents/agents.i18n.spec.ts`:
   - switch to pt-BR via `LanguageSelector`
   - assert hero copy is the Portuguese translation
   - assert code blocks remain in English (literal substring check)
3. Run against DEV: `TEST_ENV=dev npx playwright test agents`.

**Deliverables:**
- Two Playwright spec files green
- Page Object Model file `e2e/src/pages/AgentsPage.ts` (per e2e constitution principle)

**Validation:**
- [ ] All E2E tests pass on DEV
- [ ] No flakiness across 3 consecutive runs
- [ ] `npx tsc --noEmit` clean

---

### Phase 8: Launch + measurement (1h + ongoing)

**Tasks:**
1. Bump `gradle.properties` `appVersion` (PATCH or MINOR — call it MINOR for the new public surface, e.g., `v1.42.0`).
2. Bump `frontend/package.json` version to match.
3. Build Docker image: `bash buildImage.sh`.
4. Deploy to DEV: `cd src/others/docker && docker compose up -d`.
5. Run E2E against DEV — green.
6. Ask user permission to deploy to PROD.
7. After PROD deploy: tag `mcp-v0.1.0`, push tag, watch CI publish to npm + Smithery.
8. Post launch tweet / HN show / LinkedIn post linking to `/agents`.
9. Watch GA4 (when wrapper lands) for pageviews + design-partner CTA clicks.

**Deliverables:**
- `/agents` live on PROD
- `@interview-me/mcp` live on npm + Smithery
- Launch post published

**Validation:**
- [ ] PROD `/agents` loads and renders all sections
- [ ] Smithery listing reflects v0.1.0
- [ ] At least 1 design-partner inquiry within 30 days (per spec success criterion 7)

---

## Data Model Implementation

No database schema changes. The only data artifact introduced is `mcp/tools.json`, a flat JSON array:

```typescript
// src/frontend/src/data/mcp-tools.ts
export type BillingTier = 'free' | 'coin-debited';

export interface McpTool {
  name: string;
  description: string;     // i18n key OR literal — TBD; literal preferred for simplicity
  billingTier: BillingTier;
  inputSchema?: object;    // JSON Schema, optional, mostly informational on the page
  outputShape?: string;    // one-liner, e.g., "MaskedCandidate[]"
}

export const MCP_TOOLS: McpTool[] = [
  /* 10 entries — synced with mcp/tools.json at build time or via a build script */
];
```

A simple `tools.test.ts` asserts `MCP_TOOLS.length === 10` and that all `billingTier` values are valid.

---

## API Implementation

**No new API endpoints.** This spec consumes the already-shipped Public API (`/api/public/v1/*`) by linking to it from the page. No backend changes.

### Existing endpoints referenced from `/agents`:

| Method | Path | Purpose | Already shipped? |
|--------|------|---------|------------------|
| GET    | `/api/public/v1/jobs` | cURL example in quickstart | Yes (Wave 21) |
| —      | `/api-clients` (frontend) | OAuth2 client provisioning | Yes (Wave 21) |
| —      | `/register?intent=agent` | Sign-up CTA | Wave 18 + this spec adds the `intent=agent` query plumbing (no-op for now) |

---

## Security Implementation

### Authentication/Authorization Changes

**None.** The `/agents` route is fully public, anonymous, no JWT required. Spring Security config is not touched.

### Data Protection Measures

- **No real credentials in any artifact** — every code block uses `<YOUR_TOKEN>` / `<YOUR_CLIENT_ID>` placeholders. PR review checklist enforces.
- **GitHub Secrets** — `NPM_TOKEN` is publish-only, scoped to `@interview-me` org, rotatable.
- **No tracking cookies on `/agents`** without consent — page is pure static.

### Security Testing

- [ ] Manual review of every PR touching `Agents.tsx`, `AgentsQuickstart.tsx`, `mcp/README.md` — assert no real secrets.
- [ ] CI step: grep for known secret patterns (`sk-`, `Bearer ey...`, `client_secret=`) in changed files; fail if found.

---

## Performance Targets

| Metric | Target | Measurement Method |
|--------|--------|-------------------|
| Page bundle delta | ≤ 25 KB gzipped | Compare before/after `dist/` size |
| FCP (mobile, slow-3G) | ≤ 1.5 s | Lighthouse CI |
| LCP (mobile, slow-3G) | ≤ 2.5 s | Lighthouse CI |
| TBT | ≤ 200 ms | Lighthouse CI |
| CLS | ≤ 0.1 | Lighthouse CI |
| Lighthouse Performance | ≥ 90 | Lighthouse CI |
| Lighthouse Accessibility | ≥ 95 | Lighthouse CI |
| TTFQ for new user | ≤ 5 min | Manual user test |
| Smithery refresh after `npm publish` | ≤ 1 h | Manual check on listing |

---

## Testing Strategy

### Test Pyramid

```
                 E2E Tests (40%)
                /              \
            Integration Tests (10%)
           /                        \
      Unit Tests (50%)
```

The pyramid skews E2E-heavy because (a) the page is mostly composition + content, not logic, and (b) the high-value verification is "does it render correctly end-to-end with i18n".

### Test Coverage Breakdown

**Unit Tests (Vitest):**
- `AgentsToolsList.test.tsx` — given a 10-element `MCP_TOOLS` mock, renders 10 cards.
- `AgentsQuickstart.test.tsx` — Copy button calls `navigator.clipboard.writeText` with the expected string.
- `AgentsCTA.test.tsx` — primary button has the correct `mailto:` href with encoded subject/body.
- `mcp-tools.test.ts` — `MCP_TOOLS.length === 10`, all `billingTier` values valid.

**Integration Tests:**
- `agents-i18n.test.tsx` — render the full page, switch locale, assert key copy strings flip.
- `mcp-smithery-validation.test.ts` (CI-only) — fetch Smithery schema, validate `mcp/smithery.yaml`.

**E2E Tests (Playwright):**
- `e2e/src/tests/agents/agents.public.spec.ts` — full page render assertion with all section testids.
- `e2e/src/tests/agents/agents.i18n.spec.ts` — language switch + Portuguese copy assertion.
- `e2e/src/tests/agents/agents.responsive.spec.ts` — viewport at 375 / 768 / 1366; no horizontal scroll.

**Page Object:**
- `e2e/src/pages/AgentsPage.ts` (per e2e constitution) — exposes typed `Locator`s for hero, why-us cards, quickstart copy buttons, tool cards, CTAs.

**Target Coverage:** ≥ 80% on the new page + sub-components.

---

## Deployment Strategy

### Local Development

```bash
cd src/frontend
npm run dev                # Vite dev server with HMR
# Open http://localhost:5173/interviewme-app/agents
```

For a backend-attached dev:

```bash
cd src
./gradlew :sboot:bootRun   # Spring Boot serves the built frontend
# Open http://localhost:8080/interviewme-app/agents
```

### Docker Deployment

```bash
cd src
# 1. Bump version in gradle.properties + frontend/package.json (e.g., 1.42.0)
bash buildImage.sh

# 2. DEV
cd others/docker && docker compose up -d
# Open https://dev-apps.fhgomes.com/interviewme-app/agents

# 3. PROD (after user approval)
cd src && docker compose up -d
# Open https://apps.fhgomes.com/interviewme-app/agents
```

### Environment Variables

**Frontend:** No new env vars.

**MCP runtime (`@interview-me/mcp`):**

| Variable | Default | Description |
|----------|---------|-------------|
| `INTERVIEW_ME_OAUTH_CLIENT_ID` | — | Required. Client ID from `/api-clients`. |
| `INTERVIEW_ME_OAUTH_CLIENT_SECRET` | — | Required. Secret from `/api-clients` (one-time reveal). |
| `INTERVIEW_ME_API_BASE_URL` | `https://apps.fhgomes.com/interviewme-app/api/public/v1` | Override for self-hosters / DEV testing. |

**CI:**

| Secret | Purpose |
|--------|---------|
| `NPM_TOKEN` | Publish to npm |
| `SMITHERY_REFRESH_URL` (optional) | Smithery refresh webhook |
| `SMITHERY_TOKEN` (optional) | Smithery API auth |

---

## Risk Assessment

| Risk | Probability | Impact | Mitigation |
|------|-------------|--------|------------|
| `@interview-me` npm scope unavailable | Medium | Low | Fall back to `@fhgomes/interview-me-mcp`; decision in Phase 1. |
| Smithery v1 schema changes | Low | Medium | CI validates against the live schema URL; if Smithery breaks, we get a red build and patch quickly. |
| OG image not ready by launch | Medium | Low | Ship with a placeholder OG (text-only, 1200×630 generated from a simple HTML template) and replace later. |
| Quickstart Copy button blocked by browser permissions | Low | Low | Toast fallback message + selectable text. Documented in ERROR-5. |
| Spec 031 (MCP catalog) delayed | Medium | High | Ship `/agents` page with "Coming soon on Smithery" badge; Smithery half lands when 031 ships. |
| Monorepo migration not yet done | Medium | Low | Adapt CI workflow paths to point at `interview-me-mcp-prj/` sibling repo as a fallback. |
| Page traffic spikes (HN front page) | Low | Low | nginx + Cloudflare already in place; static SPA scales fine. |
| Lighthouse Performance < 90 | Low | Medium | Audit early in Phase 5; remove any heavy deps; lazy-load below-fold images. |
| OAuth2 friction (user signs up but bounces at credential reveal) | Medium | Medium | Out-of-spec for 032 (UX of `/api-clients` is Wave 21's). Note as feedback for a future polish wave. |

---

## Success Criteria Verification

### From Specification

1. **`/agents` page is live on PROD**
   - Test: manual visit to `https://apps.fhgomes.com/interviewme-app/agents`
   - Target: 200 response, all 7 sections visible
   - Status: TBD

2. **Smithery listing exists with all 10 tools**
   - Test: visit `https://smithery.ai/server/@interview-me/mcp` (or fallback)
   - Target: 10 tools listed, install command shown
   - Status: TBD

3. **`@interview-me/mcp` installable from npm**
   - Test: `claude mcp add interview-me npx @interview-me/mcp` on a fresh machine
   - Target: install completes, server boots, tools list returned
   - Status: TBD

4. **Quickstart TTFQ ≤ 5 min**
   - Test: 3 user trials with stopwatch
   - Target: median ≤ 5 minutes
   - Status: TBD

5. **CI/CD release pipeline ships end-to-end on tag push**
   - Test: `git tag mcp-v0.1.0 && git push --tags` → watch CI
   - Target: npm + GitHub Release + Smithery (within 1h) all reflect new version
   - Status: TBD

6. **Lighthouse Performance ≥ 90, Accessibility ≥ 95**
   - Test: Lighthouse CI run on PROD URL
   - Target: scores meet thresholds
   - Status: TBD

7. **≥ 1 design-partner inquiry in 30 days**
   - Test: count mailto inbound emails tagged "agents page"
   - Target: ≥ 1
   - Status: TBD

8. **Smithery install count ≥ 10 in 60 days**
   - Test: Smithery listing metric
   - Target: ≥ 10
   - Status: TBD

---

## Migration Path (Future Features)

### To full developer documentation site

1. Replace footer "Docs" placeholder link with the new `/docs` route or external Mintlify URL.
2. Move tool catalog details (currently inline on `/agents`) into a per-tool docs page.
3. Add API reference auto-generated from springdoc OpenAPI.

### To programmatic OG image generation

1. Stand up a small Vercel-OG-style endpoint that renders an HTML-to-PNG OG image with dynamic content (e.g., tool count, version).
2. Replace static `og/agents.png` reference with the dynamic endpoint URL.

### To Tally form (Variant B of design-partner CTA)

1. Create the Tally form.
2. Swap the mailto in `agents.json` for the Tally URL.
3. (Optional) Embed the form inline via Tally's iframe widget.

### To MCP user-delegated PKCE flow

1. Coordinate with Phase 4 of the OAuth2 follow-up roadmap.
2. Update quickstart on `/agents` to mention the new login flow once available.
3. Update `mcp/README.md` Authentication section.

**Backward Compatibility:**
- Existing `client_credentials` quickstart continues to work
- npm package version bump is MINOR (not MAJOR) since user-delegated is additive

---

## Open Questions / Deferred Decisions

**Resolved During Planning:**
- [x] No backend changes — confirmed.
- [x] Reuse existing public-page visual language — confirmed.
- [x] Single source of truth for tools (`mcp/tools.json`) — chosen over duplication.
- [x] Mailto for design-partner CTA in MVP — chosen over Tally for zero infra.

**Deferred to Future Features:**
- [ ] Decision: `@interview-me` npm scope vs `@fhgomes/interview-me-mcp` fallback — resolve in Phase 1.
- [ ] Decision: Smithery refresh webhook vs npm-watcher polling — resolve in Phase 1 research.
- [ ] Decision: react-helmet-async vs existing `PublicProfileSeo` pattern — resolve in Phase 3 audit.
- [ ] OG image: hand-designed vs programmatic — Phase 1, MVP picks hand-designed.

---

## References

- [Feature Specification](./spec.md)
- [Spec 031 — MCP Catalog v0.1](../031-mcp-catalog-v01/spec.md) (BLOCKING dependency)
- [Wave 21 — OAuth2 + Public API](../015-public-apis-oauth2/spec.md)
- [Strategy: Positioning + ICP narrative](file:///home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/strategy/2026-05-06-positioning-icp-narrative.md) §5.4 + §7 ICP-C
- [Smithery docs](https://smithery.ai/docs)
- [Project Constitution](../../.specify/memory/constitution.md) (v2.4.0)
- [Project Overview](../../.specify/memory/project-overview.md) (v2.3.0)
- [Monorepo migration plan](../../docs/MONOREPO_MIGRATION_PLAN.md)
- [OAuth2 follow-up roadmap](../../docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md)

---

## Sign-Off

**Planning Complete:** ✅ Yes
**Constitution Validated:** ✅ All applicable principles satisfied (six PASSED, three N/A)
**Ready for Implementation:** ⚠ Pending clarifications (npm scope decision, Smithery refresh API, helmet-async audit) — all resolvable in Phase 1

**Recommended Next Command:** `/speckit.tasks` to generate the actionable task breakdown (already produced — see `tasks.md`).

---

**Plan Version:** 1.0.0
**Last Updated:** 2026-05-06
**Estimated Implementation Time:** ~3 days (24 hours)
