# Tasks: Smithery Publication + `/agents` Landing Page (A2)

**Feature ID:** 032-smithery-agents-landing
**Status:** Not Started
**Created:** 2026-05-06
**Last Updated:** 2026-05-06

---

## Task Status Legend

- `[ ]` Not Started
- `[P]` In Progress
- `[X]` Completed
- `[B]` Blocked (add blocker note)
- `[S]` Skipped (add reason)

## Task Tag Legend

- **[FE]** — Frontend (page, components, i18n, SEO)
- **[MCP]** — MCP workspace (manifest, README, package.json, runbook)
- **[CI]** — CI/CD (GitHub Actions workflow)
- **[DESIGN]** — Visual design / OG image / copy
- **[TEST]** — Unit / integration / E2E tests
- **[OPS]** — Bootstrap / accounts / secrets / launch
- **[DOC]** — Documentation / runbook
- **[I18N]** — Internationalization

---

## Phase 1: Research + Bootstrap (estimated 4h)

- [ ] T001 [OPS] Read `https://smithery.ai/docs` end-to-end; capture v1 manifest schema URL, npm-watcher behavior, optional refresh API endpoint. **30 min**
- [ ] T002 [OPS] Decide npm scope: attempt to claim `@interview-me`; fall back to `@fhgomes/interview-me-mcp` if unavailable. Document decision in `mcp/PUBLISHING.md`. **30 min**
- [ ] T003 [OPS] Create Smithery account; reserve the server slot (empty manifest stub). **20 min**
- [ ] T004 [OPS] Generate granular `NPM_TOKEN` (publish-only, scoped to chosen org); add to GitHub repo Secrets as `NPM_TOKEN`. **15 min**
- [ ] T005 [FE] Audit `frontend/package.json` for `react-helmet-async` presence; if absent, decide whether to add the dep OR reuse the existing `PublicProfileSeo.tsx` pattern. Document decision. **15 min**
- [ ] T006 [OPS] Confirm monorepo migration status (`docs/MONOREPO_MIGRATION_PLAN.md`). If not yet done, schedule the ~80min migration as a prerequisite OR adapt this spec's CI workflow paths to point at the sibling `interview-me-mcp-prj/` repo. **30 min** (decision only; execution is out of scope)
- [ ] T007 [DESIGN] Sketch and export the OG image (`og/agents.png`, 1200×630 PNG). Use Figma/Canva or an AI image generator. Hero copy: "The first agent-native talent layer". Subtle background, brand color accent. **60 min**
- [ ] T008 [OPS] Verify launch destination URLs work today: `https://apps.fhgomes.com/interviewme-app/api-clients` (admin page), `/api/public/v1/jobs` (public endpoint). Smoke. **15 min**

**Phase 1 deliverables:** bootstrap notes in `mcp/PUBLISHING.md`, npm + Smithery accounts ready, OG image at `frontend/public/og/agents.png`, schema URL noted.

---

## Phase 2: Tool Catalog + Smithery Manifest (estimated 4h)

- [ ] T009 [MCP] Author `mcp/tools.json` — single source of truth, 10 tool entries: `search_candidates`, `get_candidate`, `interview_candidate`, `get_job`, `score_candidate_for_job`, `list_open_jobs`, `get_company`, `get_application_pipeline`, `submit_application`, `get_skill_taxonomy`. Each entry: `name`, `description`, `billingTier` (`free` or `coin-debited`), `inputSchema` (JSON Schema skeleton), `outputShape` (one-line type description). **60 min**
- [ ] T010 [MCP] Author `mcp/smithery.yaml` per Smithery v1 schema. Fields: `schema_version`, `name`, `description`, `homepage`, `repository`, `license`, `runtime`, `env` (3 vars per FR-12), `tools` (mirror tools.json names + descriptions). **45 min**
- [ ] T011 [MCP] Validate manifest locally: `npx --yes ajv-cli validate -s smithery.schema.json -d mcp/smithery.yaml`. Fix any schema errors. **20 min**
- [ ] T012 [MCP] Author `mcp/README.md` (agent-installer-friendly). Section order: H1 + tagline → Install → Authentication → Tools (10 sub-sections) → Examples → Support → License. Include a CI badge. **75 min**
- [ ] T013 [DOC] Author `mcp/PUBLISHING.md` runbook. Sections: One-time bootstrap, Per-release flow, Rollback, Smoke test. Cross-link from `mcp/README.md`. **30 min**
- [ ] T014 [MCP] Modify `mcp/package.json`: add `publishConfig.access: "public"`, `files: ["dist", "README.md", "LICENSE"]`, `bin: { "interview-me-mcp": "./dist/index.js" }`, `keywords` array, `repository`/`bugs`/`homepage`. **20 min**
- [ ] T015 [MCP] Create placeholder `mcp/examples/{recruiter-agent,ats-augmentation,sourcing-automation}/` directories with stub `README.md` files (real examples populated in 031 or follow-up). **15 min**
- [ ] T016 [MCP] Add `LICENSE` file to `mcp/` (MIT, or align with monorepo license). **5 min**

**Phase 2 deliverables:** `mcp/tools.json`, `mcp/smithery.yaml` (validated), `mcp/README.md`, `mcp/PUBLISHING.md`, modified `mcp/package.json`, examples folder skeleton, LICENSE.

---

## Phase 3: Frontend Skeleton (estimated 3h)

- [ ] T017 [FE] Create `src/frontend/src/pages/Agents.tsx` page shell — imports, layout container, placeholders for the 7 sub-components and `<AgentsSeo />`. **20 min**
- [ ] T018 [FE] Create directory `src/frontend/src/components/agents/`. Create skeleton files (named exports, `data-testid` only, no copy yet): `AgentsHero.tsx`, `AgentsWhyUs.tsx`, `AgentsQuickstart.tsx`, `AgentsToolsList.tsx`, `AgentsUseCases.tsx`, `AgentsCTA.tsx`, `AgentsFooter.tsx`, `AgentsSeo.tsx`. **30 min**
- [ ] T019 [FE] Add the new public route `<Route path="/agents" element={<Agents />} />` in `src/frontend/src/App.tsx` — placed in the public-route block, above the `ProtectedRoute` guard. **15 min**
- [ ] T020 [FE] Create `src/frontend/src/data/mcp-tools.ts`. Export `MCP_TOOLS: McpTool[]` with the 10 entries (re-export / duplicate `mcp/tools.json`). Define `McpTool` and `BillingTier` types. **25 min**
- [ ] T021 [I18N] Register the `agents` namespace in `src/frontend/src/i18n.ts` (or wherever namespaces are loaded). **10 min**
- [ ] T022 [FE] Smoke-test: `npm run dev` and confirm `/interviewme-app/agents` loads with 7 visible section placeholders. **15 min**
- [ ] T023 [FE] Run `npx tsc --noEmit` in `src/frontend/`; fix any new TS errors. **15 min**

**Phase 3 deliverables:** empty `/agents` page reachable on local dev, all sub-component skeletons in place, route registered.

---

## Phase 4: Frontend Content + i18n (estimated 5h)

- [ ] T024 [I18N] Author `src/frontend/src/locales/en/agents.json` — full English copy: hero (title, subtitle, CTAs), whyUs (3 cards × {title, body}), quickstart (intro + headers + linkText), toolsList (intro + per-tool descriptions if not inlined), useCases (3 × {title, persona, body, exampleLink}), getAccess (intro + primary/secondary CTAs + mailto subject/body templates), footer (links + copyright). **60 min**
- [ ] T025 [I18N] Author `src/frontend/src/locales/pt-BR/agents.json` — full pt-BR translation of the en namespace. Match key structure exactly. **45 min**
- [ ] T026 [FE] Implement `AgentsHero.tsx` — H2 headline, sub-headline, two CTAs (`#quickstart` anchor + `#get-access` anchor). Use MUI `Container`/`Typography`/`Stack`/`Button`. `data-testid="agents-hero"`, `agents-hero-cta-primary`, `agents-hero-cta-secondary`. **30 min**
- [ ] T027 [FE] Implement `AgentsWhyUs.tsx` — MUI `Grid container` with 3 `Paper` cards. Each card: icon (MUI icons-material), heading, body. Three differentiators per FR-3. `data-testid="agents-why-us"`, `agents-why-card-{1,2,3}`. **45 min**
- [ ] T028 [FE] Implement `AgentsQuickstart.tsx` — two `<pre><code>` blocks (`claude mcp add ...` + cURL with `<YOUR_TOKEN>`). Copy buttons using `navigator.clipboard.writeText` with toast fallback. Inline link "Provision an OAuth2 client →" → `${import.meta.env.BASE_URL}api-clients`. `data-testid="agents-quickstart"`, `agents-quickstart-copy-mcp`, `agents-quickstart-copy-curl`. **45 min**
- [ ] T029 [FE] Implement `AgentsToolsList.tsx` — map over `MCP_TOOLS`, render 10 cards in a responsive Grid. Each card: tool name (monospace), description, billingTier `Chip` (green for free, amber for coin-debited), collapsible example. `data-testid="agents-tools-list"`, `agents-tool-card-{name}`. **60 min**
- [ ] T030 [FE] Implement `AgentsUseCases.tsx` — 3 persona cards. Each: title, persona pill, narrative, "see code example →" link → `https://github.com/<org>/interview-me/tree/main/mcp/examples/<slug>`. `data-testid="agents-use-cases"`, `agents-use-case-{1,2,3}`. **30 min**
- [ ] T031 [FE] Implement `AgentsCTA.tsx` — primary `<a href="mailto:...">` button (subject/body from i18n), secondary `<Link to="/register?intent=agent">`. `data-testid="agents-get-access"`, `agents-cta-design-partner`, `agents-cta-signup`. **20 min**
- [ ] T032 [FE] Implement `AgentsFooter.tsx` — Smithery badge `<img>` (with "Coming soon" fallback if listing not live), GitHub link, Docs link, Pricing link, `<LanguageSelector />`, `<AppVersion />`. `data-testid="agents-footer"`. **30 min**
- [ ] T033 [FE] Implement `AgentsSeo.tsx` — inject `<title>`, `<meta name="description">`, OG tags, Twitter Card tags. Use `react-helmet-async` OR mirror existing `PublicProfileSeo` pattern (decision from T005). i18n-aware OG description. **30 min**
- [ ] T034 [FE] Wire up `RegisterPage` to accept `?intent=agent` query param without erroring (no behavioral change required for MVP — just don't crash). **10 min**

**Phase 4 deliverables:** fully rendered `/agents` page in en + pt-BR, all 10 tool cards visible, Copy buttons functional, mailto + signup CTAs wired.

---

## Phase 5: SEO + Assets + Responsive Polish (estimated 2h)

- [ ] T035 [DESIGN] Drop final `og/agents.png` (1200×630) into `src/frontend/public/og/`. Verify it loads at `/interviewme-app/og/agents.png`. **10 min**
- [ ] T036 [FE] Verify `<meta property="og:image">` in DevTools resolves to the public asset URL. **10 min**
- [ ] T037 [DESIGN] Test OG preview in LinkedIn Post Inspector (`https://www.linkedin.com/post-inspector/`) and X Card Validator. Iterate on description/title length if previews are awkward. **20 min**
- [ ] T038 [FE] Run Lighthouse on a local production build (`npm run build && npm run preview`). Target Performance ≥ 90, Accessibility ≥ 95. Fix any regressions (image lazy-loading, alt text, color contrast). **45 min**
- [ ] T039 [FE] Mobile responsive QA: viewport at 375 / 768 / 1366. Verify no horizontal page scrollbar, code blocks scroll horizontally internally, hero CTAs stack on mobile. **20 min**
- [ ] T040 [FE] Bundle size check: compare `dist/` size before/after. Target delta ≤ 25 KB gzipped. If exceeded, audit imports (no syntax-highlight library, no full lodash, etc.). **15 min**

**Phase 5 deliverables:** OG image renders in social previews, Lighthouse thresholds met, page passes responsive QA.

---

## Phase 6: CI/CD Release Pipeline (estimated 3h)

- [ ] T041 [CI] Author `.github/workflows/mcp-release.yml` per the plan template. Trigger: `push: tags: ['mcp-v*']`. Steps: checkout → setup-node@20 → validate `mcp/smithery.yaml` against fetched schema → `npm ci` → `npm test` → `npm publish --access public --provenance` → create GitHub Release with `softprops/action-gh-release@v2` (auto-changelog) → optional Smithery refresh ping (gated by `secrets.SMITHERY_REFRESH_URL`). **60 min**
- [ ] T042 [CI] Add a "no real secrets" pre-commit / CI grep step on changed files (`grep -E "(sk-[a-zA-Z0-9]+|client_secret=[^<])" -r mcp/ src/frontend/src/components/agents/ || true`); fail the build if matches found. **20 min**
- [ ] T043 [OPS] Test the workflow with a pre-release tag: `git tag mcp-v0.1.0-rc.1 && git push --tags`. Verify CI publishes `0.1.0-rc.1` to npm, creates a Release. **30 min**
- [ ] T044 [OPS] On a clean machine (or fresh Docker container), run `claude mcp add interview-me npx @interview-me/mcp@0.1.0-rc.1`. Verify the server boots, lists 10 tools. **30 min**
- [ ] T045 [OPS] Confirm Smithery picks up the listing within 1 hour. If not, manually trigger refresh via Smithery's UI / API. **30 min** (mostly waiting)
- [ ] T046 [OPS] Verify `mcp/README.md` renders correctly on (a) `npmjs.com/package/@interview-me/mcp`, (b) `smithery.ai/server/@interview-me/mcp`. Iterate if anything looks broken. **20 min**

**Phase 6 deliverables:** working CI workflow, npm pre-release published, Smithery listing live (or pending propagation).

---

## Phase 7: E2E Tests (estimated 2h)

- [ ] T047 [TEST] Create Page Object `e2e/src/pages/AgentsPage.ts` per e2e constitution. Expose typed `Locator`s: `hero`, `whyUsCards`, `quickstartCopyMcp`, `quickstartCopyCurl`, `toolCards`, `useCaseCards`, `designPartnerCta`, `signupCta`, `smitheryBadge`. Re-export from `e2e/src/pages/index.ts`. **30 min**
- [ ] T048 [TEST] Author `e2e/src/tests/agents/agents.public.spec.ts`:
  - navigate to `agents` (relative path per CLAUDE.md subpath rule)
  - assert all 7 section testids visible
  - assert quickstart MCP code-block contains literal `claude mcp add interview-me npx @interview-me/mcp`
  - assert exactly 10 `agents-tool-card-*` testids
  - assert `agents-cta-design-partner` has `mailto:` href
  **40 min**
- [ ] T049 [TEST] Author `e2e/src/tests/agents/agents.i18n.spec.ts`:
  - load `/agents` in en, capture hero text
  - switch to pt-BR via `LanguageSelector`
  - assert hero text differs (and matches expected pt-BR string)
  - assert MCP code block remains in English (literal substring check on `claude mcp add`)
  **25 min**
- [ ] T050 [TEST] Author `e2e/src/tests/agents/agents.responsive.spec.ts`:
  - run at viewports 375 / 768 / 1366
  - assert no horizontal page scroll (`document.documentElement.scrollWidth <= window.innerWidth`)
  **20 min**
- [ ] T051 [TEST] Run E2E against DEV: `cd e2e && TEST_ENV=dev npx playwright test agents`. All green. Verify across 3 consecutive runs (no flakiness). **15 min**
- [ ] T052 [TEST] Run `npx tsc --noEmit` in `e2e/`; clean. **5 min**
- [ ] T053 [TEST] Author Vitest unit tests in `src/frontend/src/`:
  - `AgentsToolsList.test.tsx` — renders 10 cards from a mock array
  - `AgentsCTA.test.tsx` — primary button has correct `mailto:` href with encoded subject/body
  - `mcp-tools.test.ts` — `MCP_TOOLS.length === 10`, all `billingTier` values valid
  **30 min**

**Phase 7 deliverables:** 3 Playwright specs + 3 Vitest specs all green, AgentsPage POM in place.

---

## Phase 8: Launch + Measurement (estimated 1h + ongoing)

- [ ] T054 [OPS] Bump version: `src/gradle.properties` → `appVersion=1.42.0`, `src/frontend/package.json` → `"version": "1.42.0"`. (MINOR — new public surface.) **5 min**
- [ ] T055 [OPS] Build Docker image: `cd src && bash buildImage.sh`. **10 min**
- [ ] T056 [OPS] Deploy to DEV: `cd src/others/docker && docker compose up -d`. **5 min**
- [ ] T057 [TEST] Smoke-run E2E against DEV: `cd e2e && TEST_ENV=dev npx playwright test agents`. Green. **5 min**
- [ ] T058 [OPS] Manual QA on `https://dev-apps.fhgomes.com/interviewme-app/agents` — sanity check copy, mailto, language switch. **15 min**
- [ ] T059 [OPS] Ask user permission to deploy to PROD. Wait for explicit approval. **— (gating)**
- [ ] T060 [OPS] After approval: deploy to PROD: `cd src && docker compose up -d`. Verify `https://apps.fhgomes.com/interviewme-app/agents` loads. **10 min**
- [ ] T061 [OPS] Tag `mcp-v0.1.0` (proper release): `git tag mcp-v0.1.0 && git push origin mcp-v0.1.0`. Watch CI publish to npm + Smithery. **15 min**
- [ ] T062 [OPS] Smoke test post-publish: `npx @interview-me/mcp --help` on a fresh machine; confirm tool list. **5 min**
- [ ] T063 [OPS] Replace "Coming soon" Smithery badge fallback in footer with the real badge URL once listing is live. Hot-fix patch release if needed. **10 min**
- [ ] T064 [OPS] Author launch post for HN, Twitter/X, LinkedIn (per strategy doc §5.4 distribution channels). Schedule + publish. **45 min**
- [ ] T065 [OPS] Outreach to YC W25/S25 batch + Anthropic/OpenAI partner programs + Smithery community per strategy doc. **— (ongoing)**

**Phase 8 deliverables:** v1.42.0 live on PROD, `@interview-me/mcp@0.1.0` live on npm + Smithery, launch post out, outreach started.

---

## Phase 9: Post-Launch Measurement (ongoing — 30/60/90 days)

- [ ] T066 [OPS] Track design-partner inquiries: count mailto inbound emails tagged "agents page" (target: ≥1 in 30 days per spec success criterion 7). **— (ongoing)**
- [ ] T067 [OPS] Track Smithery install count (target: ≥10 in 60 days per spec success criterion 8). **— (ongoing)**
- [ ] T068 [OPS] When GA4/Pixel wrapper lands (per marketplace polish backlog), confirm `/agents` pageview + `agents-cta-design-partner` click events fire. **— (depends on backlog)**
- [ ] T069 [OPS] At 90 days: review per strategy doc Sinais 90d. If ≥3 design partners signed (even gratis), wedge validated. If 0, write a postmortem and decide: pivot back to ICP-A/B emphasis OR double down on outbound. **— (90d milestone)**

---

## Blocked Tasks

[None at draft time. Likely blockers if they emerge:]

- [ ] TXXX [B] T044 (smoke test) is blocked if spec 031 (`@interview-me/mcp` runtime) hasn't shipped — there is no working package to install.
  - **Blocker:** Spec 031 must reach v0.1.0 first
  - **Owner:** spec 031 maintainer
  - **ETA:** see spec 031 timeline
- [ ] TXXX [B] T041 (CI workflow) is blocked if monorepo migration hasn't happened AND we choose not to adapt paths to the sibling repo.
  - **Blocker:** monorepo migration OR path adaptation decision
  - **Owner:** Fernando
  - **ETA:** Phase 1 decision (T006)

---

## Skipped Tasks

[None planned. Document any skips with rationale here.]

---

## Notes

**Cross-spec dependency:**

This spec depends on **031 — MCP Catalog v0.1**. The Smithery publication in Phase 6 cannot complete without a working `@interview-me/mcp` package shipping the 10 tools. Coordinate timing:

- If 031 ships first → 032 plugs into the working package, full pipeline lands.
- If 031 is delayed → 032 ships the `/agents` page with "Coming soon on Smithery" badge fallback (T032 already accounts for this), and the Smithery half lands in a follow-up patch when 031 is ready.

**Parallel work opportunity:**

Phases 1, 2, and 3 are roughly independent and can run in parallel if multiple agents/contributors are available. Phase 4 depends on Phase 3 (skeletons must exist). Phase 5 depends on Phase 4 (content must exist to QA). Phase 6 depends on Phase 2 (manifest + package.json must exist). Phase 7 depends on Phase 4 (testids + content). Phase 8 depends on all prior phases.

**Constitution alignment:**

Every task tagged with the relevant tag — frontend tasks respect the 300-line page / 150-line component limits (Principle 10), CI tasks respect the no-real-secrets rule (Principle 7), tool catalog tasks tag billingTier (Principle 9). Re-validate against the constitution at the end of Phase 4 and Phase 6.

**Hour estimate notes:**

Estimates are for an experienced dev familiar with this codebase. Add ~30% buffer if unfamiliar. Heavy lift is Phase 4 (content + i18n + 8 components) at 5h; everything else is 2–4h chunks.

---

## Progress Summary

**Total Tasks:** 69 numbered (T001–T069) across 9 phases
**Estimated Total Hours:** ~24 hours focused work (~3 days), excluding ongoing Phase 9 measurement
**Per-phase breakdown:**
- Phase 1 (Research + Bootstrap): 4h (T001–T008, 8 tasks)
- Phase 2 (Tool Catalog + Manifest): 4h (T009–T016, 8 tasks)
- Phase 3 (Frontend Skeleton): 3h (T017–T023, 7 tasks)
- Phase 4 (Frontend Content + i18n): 5h (T024–T034, 11 tasks)
- Phase 5 (SEO + Assets + Polish): 2h (T035–T040, 6 tasks)
- Phase 6 (CI/CD Pipeline): 3h (T041–T046, 6 tasks)
- Phase 7 (E2E Tests): 2h (T047–T053, 7 tasks)
- Phase 8 (Launch): 1h gated work (T054–T065, 12 tasks; T065 ongoing)
- Phase 9 (Measurement): ongoing (T066–T069, 4 tasks)

**Completed:** 0
**In Progress:** 0
**Blocked:** 0
**Skipped:** 0
**Completion:** 0%

---

**Last Updated:** 2026-05-06
**Next Review:** After Phase 1 completes — re-confirm npm scope decision, Smithery refresh API, monorepo migration status.
