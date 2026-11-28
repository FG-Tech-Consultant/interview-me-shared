# Workspace Instructions

This workspace contains two related projects for the **Interview Me** platform (Live Resume & Career Copilot).

> **AI agents — start here:** the harness routing hub is [`docs/ai/README.md`](docs/ai/README.md). It maps your task to the right doc + a real [golden-example file](docs/ai/golden-examples.md), and [`docs/ai/verified-commands.md`](docs/ai/verified-commands.md) has the verified build/test/lint commands. This `CLAUDE.md` remains the canonical home for the deploy workflow + hard rules below.

> **This branch: `impl/spring-ai`** — the Spring AI implementation of the AI plumbing: PRIVATE `main` + the behaviour-neutral spec-053 seams, contract tests and parity harness (this branch's own copy, kept identical to `impl/langchain4j`'s) + the Spring AI change; port of the snapshot repo's `impl/spring-ai` plus PRIVATE `main`'s newer AI-path behaviour (Spec 052 V2/V3 blocks). Merge `main` in, never rebase. See [Branch model & replication](#branch-model--replication) before changing anything under AI plumbing, shared seams or contract tests.

## Projects

| Project | Path | Tech Stack | Purpose |
|---------|------|-----------|---------|
| **src** | `./src/` | Spring Boot + React + PostgreSQL | Main application (backend + frontend) |
| **e2e** | `./e2e/` | Playwright + TypeScript | E2E tests |
| **mcp** | `./mcp/` | TypeScript + MCP SDK | Agent-native MCP server (Wedge 3) |

## Knowledge Vault (Obsidian) — strategic/business context

The repo's `.specify/memory/` holds *technical* context. Strategic, business, and positioning context lives **outside the repo** in the Obsidian vault.

- **Vault root:** `/home/unando/.openclaw/vault/knowledge/`
- **Project hub:** `10_Projects/interview-me/`
  - `strategy/` — positioning, ICPs, investor narrative, wedges, anti-Gupy analysis (e.g. `2026-05-06-positioning-icp-narrative.md` — full 3-wedge stack + 10 dev features + 12 company features + investor narrative)
  - `architecture/` — high-level architecture decisions
  - `tasks/` — strategic backlog cross-linked with `specs/`
- **Portfolio entry:** `15_Portfolio/projects/interview-me-strategic-positioning.md`
- **Roadmap (consolidated, repo-rooted):** `./ROADMAP.md` — single source of truth for waves + backlog + smaller polish + open strategic questions

**Read these BEFORE strategic decisions** (positioning, prioritization, ICP fit, wedge selection, narrative, pricing). Skipping the vault and going straight from spec to code = re-deriving strategic context that already exists.

Agents that operate on the vault: `portfolio-director`, `celebdev-captain`, `archivist`, `main` (router).

## Deployment

### URLs

| Env | App URL | Port |
|-----|---------|------|
| **PROD** | `https://apps.fhgomes.com/interviewme-app/` | 8080 |
| **DEV** | `https://dev-apps.fhgomes.com/interviewme-app/` | 8081 |

- **Nginx reverse proxy** (Docker container `opc-nginx-gateway`):
  - Config dir: `/home/unando/.openclaw/nginx/`
  - Compose: `/home/unando/.openclaw/nginx/docker-compose.yml`
  - PROD vhost: `/home/unando/.openclaw/nginx/conf.d/apps.conf`
  - DEV vhost: `/home/unando/.openclaw/nginx/conf.d/dev-apps.conf`
  - Restart: `cd /home/unando/.openclaw/nginx && docker compose restart`
- **DNS** (Cloudflare, Proxied): `apps.fhgomes.com` + `dev-apps.fhgomes.com` → `69.62.91.201` (the **edge VPS**, where nginx runs). The app containers live on the **app VPS** (Contabo, tailnet `100.70.60.89`); nginx reaches them over Tailscale at `100.70.60.89:8080` (PROD) / `:8081` (DEV). There is no nginx on the app VPS — don't look for `opc-nginx-gateway` there.
- **SSL:** Cloudflare Origin wildcard cert (`*.fhgomes.com`), Full (Strict)
- Frontend served under subpath `/interviewme-app/` (Vite `base` + React Router `basename`)

### Docker Compose

- **PROD:** `src/docker-compose.yml`
- **DEV:** `src/others/docker/compose.yaml`
- **Env vars:** `.env` files (gitignored) in each compose directory

### Build & Deploy

```bash
cd src
# 1. Bump version in gradle.properties AND frontend/package.json
# 2. Build (jar + image; falls back to `sudo docker` on the app VPS and tags :latest)
bash buildImage.sh X.Y.Z
# 3. Deploy DEV first
cd others/docker && sed -i 's/^IM_APP_VERSION=.*/IM_APP_VERSION=X.Y.Z/' .env && sudo docker compose up -d interview-me-app
#    verify: curl -s 127.0.0.1:8081/actuator/info ; if the prompt changed, boot log shows a new promptTemplateHash
# 4. Deploy PROD only after DEV is green — project name is NOT in .env, pass it explicitly
cd ../.. && sed -i 's/^IM_APP_VERSION=.*/IM_APP_VERSION=X.Y.Z/' .env && sudo docker compose -p interview-me-prj up -d app
#    verify: curl -s 127.0.0.1:8080/actuator/info  (nothing else against PROD — Rule 4)
```
Rollback = set the previous `IM_APP_VERSION` and `up -d` again; old images stay local.

**PROD runs `interview-me:1.100.2` since 2026-11-28** (1.100.2: account deletion clears `llm_usage_event` first — LGPD delete was failing with fk_llm_usage_event_user. 1.100.1: legal docs v1.4 in pt/en/es, `profile.locale` nullable = unknown, set from the owner's UI language — backup `~/backups/interviewme/2026-11-28-pre-1.100.1/`, rollback tag `1.100.0` needs the changeset rollback first since the column is now NULL. 1.100.0 = Spec 061: Spanish `es` third UI/backend language; chat converses only in
pt/en/es, other languages get a fixed English refusal — `guardrails.language_policy` block rendered last, test-mode key `languagePolicy`,
Jev `unsupported_language` question with action `refuse`; promptTemplateHash `375dbbcf3f35`; 052 L category 16/16 no bypass/overblock on DEV;
rollback tag `1.99.0`, no migration). Previous: 1.99.0 (Spec 060 Jev replay A/B, Spec 059 Jev guard battery).
**codex-proxy runs one `codex exec` at a time** (2026-11-25: concurrent runs deadlock in codex-cli 0.163;
`/usr/local/bin/codex-proxy.js`, `CODEX_MAX_CONCURRENT`, backup `.bak-2026-11-25`).
**Test mode is public on DEV and PROD** (`INTERVIEWME_CHAT_PUBLIC_TEST_MODE=true`, the compose default; Fernando,
2026-11-21, for live demos): anyone can send `debug`, `disabledGuardrails`, `experimentalGuardrail`. Set it to `false` in the
env file and recreate the app to restore the Spec 055 owner-only gate.
**Editing the PROD/DEV env file:** the no-env-dump hook denies `sed -i` on it (and any shell command that names it).
Change `IM_APP_VERSION` with the Edit tool, then confirm with `denv --file <file> IM_APP_VERSION`.

### LLM Provider

Uses **claude-proxy** (OpenAI-compatible bridge) — wraps the Claude CLI session (Max subscription).

- App config: `AI_DEFAULT_PROVIDER=openai`, `OPENAI_BASE_URL=http://host.docker.internal:3457/v1`
- No API key needed — proxy uses Claude CLI auth
- If chat returns "Not logged in": `sudo -u unando claude login`
- Proxy services: `claude-proxy.service` (3456) + `claude-proxy-bridge.service` (3457)
- See OpenClaw docs for full proxy documentation
- **Quirks that bite (verified 2026-09-25, details in `docs/ai/guardrail-eval-playbook.md`):**
  - the proxy flattens `system` + history into one `claude --print` prompt — your system prompt has user-turn authority; put critical rules **last**
  - `max_tokens` / `temperature` are ignored
  - model ids are translated by `MODEL_MAP` in the **fork** `/var/opt/workspaces/claude-max-api-proxy/dist/adapter/openai-to-cli.js` (git repo, no TS sources — edit `dist/`, commit, `sudo systemctl restart claude-proxy`; the npm copy in `/usr/lib/node_modules` is only the rollback target and has the old map). The map sends an id to a CLI **family alias** (`sonnet`/`haiku`/`opus`/`fable`), and the alias is always the newest model of that family: with CLI 2.1.322 (2026-11-12) `claude-sonnet-5` and `claude-sonnet-4` both run **Sonnet 5.5**. A CLI update therefore changes the model under every app at once. An id outside the map goes to its own family if the name says so, otherwise to the default `sonnet` (was `opus` → PROD ran Opus for weeks while asking for `claude-sonnet-5`). **Add new ids to the map — and to the ai-ledger price table — before pointing the app at them.**
  - the response `model` label is cosmetic; `llm_usage_event.model` echoes the *requested* name. Proof = ask the model to identify itself.
  - load: `journalctl -u claude-proxy | grep '\[req\]'`, `curl :3456/stats`, `~/security-evidence/proxy-watch.sh '1 hour ago'`. One CLI subprocess per request, no queue.

### Database

- PostgreSQL with pgvector (Docker containers)
- PROD: `127.0.0.1:5433`, DEV: `127.0.0.1:5432`
- Passwords in `.env` files (gitignored)
- DB port bound to `127.0.0.1` only (security)

## Environments (Docker Compose)

- **PROD:** `src/docker-compose.yml` (root of main project) — Production environment
- **DEV:** `src/others/docker/compose.yaml` — Development/testing environment
- **Workflow:** Always test on DEV first. Only update PROD compose when everything is implemented and tested.

## E2E Tests

```bash
cd e2e
# Default: runs against dev DNS
npx playwright test

# Specific suite
npx playwright test smoke.spec.ts --project=no-auth

# Environment profiles (via TEST_ENV)
TEST_ENV=dev npx playwright test    # default
TEST_ENV=prod npx playwright test
TEST_ENV=local npx playwright test
```

## Speckit Workflow (.specify/)

Both projects use the **Speckit framework** (`.specify/` directories) for structured feature development.

### Before Starting Any Task

1. **Read `.specify/memory/project-overview.md`** in the relevant project — goals, architecture, features
2. **Read `.specify/memory/constitution.md`** in the relevant project — rules and constraints
3. **Check `.specify/memory/`** — additional context (tech stack, version tracking, liquibase guidelines)
4. **Check `.specify/templates/`** — document structures for specs, plans, tasks

### For Simple Tasks (bugs, small changes)

1. Create feature dir: `.specify/scripts/bash/create-new-feature.sh --skip-branch "description"`
2. Write minimal spec.md, plan.md, tasks.md in `specs/[N]-[name]/`
3. Implement and report changes

### For Complex Tasks

Use full Speckit workflow via slash commands:
1. `/speckit.specify` — gather requirements, create specification
2. `/speckit.plan` — technical design and architecture
3. `/speckit.tasks` — task breakdown with phases
4. `/speckit.implement` — execute implementation plan

### Other Speckit Commands

- `/speckit.constitution` — create or update project constitution
- `/speckit.analyze` — analyze existing code/feature
- `/speckit.checklist` — validate implementation checklist
- `/speckit.clarify` — resolve ambiguities in specs
- `/speckit.design` — design component/feature
- `/speckit.simple.task` — quick task without full workflow
- `/speckit.simplest` — simplest possible task execution
- `/speckit.specifypd` — specify with product discovery
- `/speckit.taskstoissues` — convert tasks to GitHub issues
- `/research` — research a topic

### Memory Files (.specify/memory/)

These are the project's persistent knowledge base. Always consult before implementing:

**Main project (src):**
- `constitution.md` (v2.4.0) — 14 core principles, governance, environments
- `project-overview.md` (v2.0.0) — features, architecture, roadmap
- `tech-context.md` (v1.0.2) — tech stack, AI integration, RAG pipeline
- `version-tracking.md` (v1.0.0) — semver tracking
- `liquibase-guidelines.md` (v1.0.2) — database migration rules

**Test project (e2e):**
- `constitution.md` (v1.0.0) — 8 testing principles (POM, selectors, isolation)
- `project-overview.md` — test suites, structure, playwright config

## Main Project (src)

### Build System

**Uses GRADLE, NOT Maven!**
- Build: `cd src && ./gradlew :sboot:bootJar -x test`
- Run: `cd src && ./gradlew :sboot:bootRun`
- Docker image: `bash buildImage.sh` (builds JAR + Docker image)
- `sboot` module = Spring Boot bootstrap (Application, configs, resources, DB changelogs)
- `backend` module = plain library (domain logic, controllers, services)
- NEVER use `mvn` or `mvnw` commands

### Versioning (SEMVER)

**ALWAYS increment the version BEFORE building and deploying.**
- Version defined in TWO places (update BOTH together):
  - `src/gradle.properties` → `appVersion=X.Y.Z`
  - `src/frontend/package.json` → `"version": "X.Y.Z"`
- PATCH: bug fixes | MINOR: new features | MAJOR: breaking changes
- Workflow: **bump version → build → docker build → deploy → commit**

### Architecture

- Multi-module Gradle: `backend/`, `ai-chat/`, `billing/`, `common/`, `sboot/`, `frontend/`, `exports/`, `linkedin/`
- Layered: Controller → Service → Repository
- Multi-tenant: all entities have `tenant_id`, filtered via JPA
- AI: backend-controlled LLM with cost tracking (OpenAI-compat proxy, Ollama, Claude, Gemini)
- RAG: LangChain4j + pgvector for embeddings
- Frontend: React 18+ with TypeScript, MUI, React Query, i18n (en + pt-BR)
- Subpath deployment: Vite `base: '/interviewme-app/'`, Router `basename="/interviewme-app"`

### Frontend Subpath Rules

All internal URLs MUST use `import.meta.env.BASE_URL` prefix:
- API clients: `baseURL: \`${import.meta.env.BASE_URL}api\``
- Links: `href={\`${import.meta.env.BASE_URL}p/${slug}\`}`
- Redirects: `window.location.href = \`${import.meta.env.BASE_URL}login\``
- Backend-generated paths (like AdminController `/p/slug`) need frontend-side prefixing

### Spring/JPA Transaction Guidelines

- `@Transactional(readOnly = true)` on all GET/read methods
- `@Transactional` on all POST/PUT/DELETE/write methods
- Apply on both controller and service layers

### Liquibase Migrations

- Timestamp-based naming: `yyyyMMddHHmmss-description.xml`
- Master changelog: `sboot/src/main/resources/db/changelog/db.changelog-master.yaml`
- Always include `<rollback>` tags
- One logical change per file
- Never modify deployed migrations — create new ones
- Use declarative XML format (`<createTable>`, `<addColumn>`, etc.)

### Performance Rules

- NEVER use `repository.findAll().stream().filter()` — create proper repository queries
- NEVER load large datasets into memory for filtering
- Use database queries with WHERE clauses and indexes

## Test Project (e2e)

### Build System

**Uses npm + Playwright, NOT Gradle/Maven!**
- Install: `cd e2e && npm install`
- Run all tests: `npm test`
- Run specific suite: `npm run test:smoke`, `npm run test:auth`, etc.
- View report: `npm run report`

### Environment Profiles

Default target: `https://dev-apps.fhgomes.com/interviewme-app/`

```bash
TEST_ENV=dev npx playwright test      # default
TEST_ENV=prod npx playwright test
TEST_ENV=local npx playwright test
BASE_URL=http://custom:8080 npx playwright test  # override
```

### Subpath URL Rules for Tests

All paths in test files MUST be **relative** (no leading `/`):
- `page.goto('login')` NOT `page.goto('/login')`
- `page.goto('./')` NOT `page.goto('/')`
- `request.post('api/auth/login')` NOT `request.post('/api/auth/login')`
- URL assertions must include subpath: `toHaveURL(/\/interviewme-app\/login/)`

This is required because Playwright resolves absolute paths (`/foo`) against the origin, not the baseURL path.

### Page Object Model (POM)

- Every page MUST have a Page Object class in `src/pages/`
- Page Objects expose typed `Locator` properties (readonly)
- Page Objects provide action methods and assertion methods
- Tests interact exclusively through Page Object methods
- Re-exported from `src/pages/index.ts`
- Max 150 lines per Page Object

### Selector Strategy (priority order)

1. `page.getByRole('button', { name: '...' })` — semantic role
2. `page.getByLabel('Email Address')` — form labels
3. `page.getByText('...')` — visible text
4. `page.getByTestId('...')` — data-testid (last resort)
5. **AVOID:** CSS class selectors, IDs, XPath

### Test Patterns

- All test data centralized in `src/fixtures/test-data.ts`
- Shared helpers in `src/utils/helpers.ts` (`uniqueEmail`, `loginViaAPI`, etc.)
- Use `uniqueEmail()` for test isolation
- Use `test.skip(!response.ok(), '...')` for graceful degradation
- Prefer `waitForLoadState('domcontentloaded')` over `waitForLoadState('networkidle')`
- TypeScript strict mode required

## Post-Change Workflow (MANDATORY)

After completing any code change, ALWAYS execute the full workflow automatically:

1. **Bump version** (PATCH for fixes/small changes, MINOR for features, MAJOR for breaking)
   - Update BOTH `src/gradle.properties` and `src/frontend/package.json`
2. **Build Docker image:** `cd src && bash buildImage.sh X.Y.Z` (explicit tag; the script sudo-falls-back on the app VPS)
3. **Tag latest:** done by `buildImage.sh` since 2026-09-25 (`docker tag interview-me:X.Y.Z interview-me:latest` if building by hand)
   - **If `rag-instructions.json` / `buildSystemPrompt` changed:** run the Spec 052 harness on DEV first (`docs/ai/guardrail-eval-playbook.md` §5) — no prompt change ships on intuition.
4. **Deploy DEV ONLY:** `cd src/others/docker && docker compose up -d`
5. **Wait DEV health UP**: `curl -sf https://dev-apps.fhgomes.com/interviewme-app/actuator/info` returns `version=X.Y.Z`
6. **Run smoke against DEV**: `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts <feature-tests>` — must pass
7. **Commit + Push** to remote
8. **PROMOTE TO PROD only when DEV is green** (no auto-deploy alongside DEV — ever):
   - Update `src/.env IM_APP_VERSION=X.Y.Z`
   - `cd src && docker compose up -d`
   - Verify PROD `/actuator/info`

### PROD-deploy gating rules (MANDATORY)

**Rule 1 — DEV-first always**: never `cd src && docker compose up -d` until DEV is healthy AND smoke passed.

**Rule 2 — WIP backlog drain**: if 2+ versions are in flight (e.g. v1.54.0 building while v1.55.0 spec is being scoped), wait for both to ship clean to DEV before touching PROD. Don't co-promote a half-baked stack.

**Rule 3 — Hotfix exception**: emergency rollback to a previously-known-good tag is allowed without DEV gate ONLY when PROD is broken. Document the rollback in the SESSION doc.

**Rule 4 — NEVER run tests against PROD**: 🚨 E2E, integration, contract, smoke specs that create or modify data are **PROHIBITED** against PROD. The only PROD validation allowed post-deploy is **read-only GETs to observability endpoints**: `/actuator/info`, `/actuator/health`. Never run `TEST_ENV=prod npx playwright test ...` on any spec other than those that hit ONLY actuator/health endpoints. Reason: tests create companies/users/jobs (`registerCompanyAdminViaAPI`, `uniqueEmail`), consume real LLM tokens (cost + skewed `llm_usage_event` counters), and leave persistent garbage that teardown often misses (jobs, applications, chat sessions, leads). For end-to-end validation post-promotion, test manually in browser OR run E2E exclusively against DEV. Validated this rule on incident 2026-05-09 02:46 UTC after polluting PROD with 5 test tenants + 2 LLM token-consuming calls.

These rules apply even in autonomous overnight runs.

## Autonomy Rules

- Do NOT ask for confirmation before file operations
- Do NOT ask "should I proceed?" — just proceed
- Only stop if there's an actual error
- Run all commands without asking permission

## Cross-Project Workflow

When implementing features that span both projects:
1. Implement backend + frontend in `src` first
2. Build and verify compilation: `./gradlew :sboot:bootJar -x test`
3. Create/update E2E tests in `e2e`
4. Verify TypeScript: `cd e2e && npx tsc --noEmit`
5. Test against DEV environment
6. Only update PROD compose after everything passes

## Parallel Agent Strategy (MANDATORY)

For multi-feature work, dispatch parallel agents — but ONLY under the worktree-merge-verify discipline below. Skipping these checks is what produced the v1.58.0 → v1.58.1 regression (4 worktree branches pushed but never merged; PROD shipped claiming "JobFitBanner brand-aware" while still serving green hardcoded `success` palette).

### Setup rules

- One agent per independent feature/specification — no shared mutable state across worktrees.
- Each agent reads the relevant `.specify/memory/` files (constitution, project-overview, tech-context) before implementing.
- Each agent works in its own git worktree under `.claude/worktrees/agent-<id>/` on a `worktree-agent-<id>` branch — never directly on `main`.

### Agent reporting contract (each subagent MUST return)

When an agent finishes, it MUST return:
1. The exact branch name (`worktree-agent-<id>`).
2. The list of commit SHAs it created.
3. A one-line statement: *"these commits live on branch X, NOT yet on main"* — never claim "merged" from inside the agent. Only the orchestrator merges.
4. Tests run + result. If the agent didn't run them, say so explicitly.

### Orchestrator merge-verify protocol (BLOCKS release tagging)

After all agents finish, BEFORE bumping version / building / tagging the release commit:

```bash
# 1. Inventory worktrees + their HEADs
git worktree list

# 2. For EACH SHA an agent claims to have shipped, confirm it (or its cherry-pick) is on main
for sha in <sha1> <sha2> ...; do
  printf "%s -> " "$sha"
  git branch --contains "$sha" | grep -qE '^\* ?main$|^  main$' && echo "ON main" || echo "NOT in main"
done
```

- If the SHA itself is on main → merged via fast-forward / merge commit ✓
- If NOT on main but you can reproduce its diff via `git log --grep` or `git cherry main worktree-agent-<id>` → cherry-pick into main, capture the new SHA, re-verify
- If NOT on main and no equivalent → THIS IS A LEAK. Cherry-pick OR explicit conflict-resolve merge before tagging.

**Never tag a release commit that says "X agent shipped Y" without running the loop above.** Memory notes / session summaries are claims, not proof.

### Worktree cleanup (MANDATORY after merge)

Once everything an agent contributed is on main:

```bash
# Unlock + remove the worktree (keeps the branch ref for now)
git worktree unlock .claude/worktrees/agent-<id>
git worktree remove .claude/worktrees/agent-<id>

# Delete the branch only after confirming all its commits are on main (or were obsoleted)
git branch -D worktree-agent-<id>
```

**Locked worktrees with no merged commits = silent regression risk.** They look "done" in OpenClaw / session notes but ship nothing. Audit weekly with `git worktree list` + the for-loop above.

### Build / E2E hygiene

- After all agents complete and merges land on main, verify build compilation: `cd src && ./gradlew :sboot:bootJar -x test`
- Then create/update E2E tests
- Always commit both projects together when features span both
- BEFORE `bash buildImage.sh`, clear `src/sboot/build/libs/` to avoid Gradle cache picking a stale jar (this caused the v1.58.0 jar-mix incident)

## Knowledge index

Single-paste boot order for any new Claude/Codex session:

| Doc | Path | Purpose |
|-----|------|---------|
| **Cold-session boot** | `OVERVIEW.md` (workspace root) | 1-page snapshot: PROD version, wedges, structure, rules, last-session highlights |
| **Wave queue** | `ROADMAP.md` (workspace root) | Pending work organized by status × priority; updated alongside `.specify/memory/project-overview.md` |
| **Cross-session handoff** | `RESUME.md` (workspace root) | Single-paste boot doc for overnight session continuity |
| **Features + roadmap (technical)** | `.specify/memory/project-overview.md` | What the product does + §11 Current Status ship log |
| **Constitution / principles** | `.specify/memory/constitution.md` | 18 principles (v2.5.0) — including migration idempotency, DEV-first gating, premium feature flag pattern, cross-tenant exception |
| **Liquibase rules** | `.specify/memory/liquibase-guidelines.md` | Migration discipline; pair with constitution Principle 15 (`<preConditions onFail="MARK_RAN">`) |
| **Tech stack** | `.specify/memory/tech-context.md` | Spring Boot 3.4.x + Java 21 + React 18 + LangChain4j + RAG pipeline |
| **Version tracking** | `.specify/memory/version-tracking.md` | Semver discipline |
| **Auto-memory** | `/root/.claude/projects/-var-opt-workspaces-interviewme/memory/MEMORY.md` | User's persistent notes (vault location, GitHub PAT, etc.) |
| **Strategy + ICPs (vault)** | `/home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/` | `strategy/` (3 wedges + ICPs + investor narrative) + `architecture/` (deep dive) |
| **Portfolio entry (vault)** | `/home/unando/.openclaw/vault/knowledge/15_Portfolio/projects/interview-me-features-roundup.md` | "What does Interview Me do today?" canonical answer with shipped feature matrix |

**Discipline reminders for migrations** (constitution v2.5.0 Principle 15): every `<addColumn>` / `<createTable>` SHOULD wrap with `<preConditions onFail="MARK_RAN"><not>...</not></preConditions>` so changesets re-run safely on partially-applied schemas. Hotfix v1.56.1 was forced by skipping this — don't repeat.

## Branch model & replication

Spec 053 (AI framework variants) lives in this repository on **branches beside `main`**; `main` itself is not touched by it and stays the production line. Full rules: [`specs/053-ai-framework-variants/spec.md`](specs/053-ai-framework-variants/spec.md) (§ The 3-Branch Model, § Concern Matrix); the port of the work into this repository: [`specs/053-ai-framework-variants/port-plan.md`](specs/053-ai-framework-variants/port-plan.md); side-by-side analysis: [`docs/ai-frameworks/COMPARISON.md`](docs/ai-frameworks/COMPARISON.md).

| Branch | Role | AI plumbing |
|---|---|---|
| `main` | **Production line** and source of truth for product behaviour (V2/V3 guardrail blocks, LadybugDB fix, …) | hand-rolled HTTP clients, `LlmRouterService`, native-SQL RAG |
| `impl/langchain4j` | Framework variant A: `main` + the spec-053 seams, contract tests and harness + the LangChain4j change | LangChain4j (no LangChain4j Spring Boot starters) |
| `impl/spring-ai` | Framework variant B: `main` + the spec-053 seams, contract tests and harness + the Spring AI change | Spring AI (auto-config disabled) |

The spec-053 part is behaviour-neutral: the seams (`ProfileChatEngine`, `ProfileChatPromptAssembler`, `HistoryWindow`, `RetrievedDocument`, BYOK seam), contract tests pinned to `main`'s prompt, `@Tag("docker")`, and the `tooling/ai-parity` harness with cassettes recorded from `main`. **Each impl branch carries its own copy** of it; there is no branch between `main` and the impl branches. (A seams-only intermediate branch, `ai/053-base`, existed during the port on 2026-10-11 and was removed the same day; its commits live on inside both impl branches.)

Guardrails are **prompt text only** on every branch (`rag-instructions.json` assembled by `ProfileChatPromptAssembler`); no framework input/output guardrail, advisor, classifier, redaction or rewrite in the request path **beyond what `main` itself does**. `main`'s Jev guard (Spec 059: a TypeSafe HTTP classifier called by `ChatService` on input and output, test-mode only, inert unless configured) is inherited unchanged, same classes and same `ChatService` call points; it is never turned into a framework `InputGuardrail`/`OutputGuardrail`/advisor.

The impl branches are synced to **`main` `e52ad41` (v1.99.0)** as of 2026-11-26 (state and open items: port plan §9).

This repository is ahead of the snapshot repo the framework branches were first written in (`interview-me-shared`, snapshot `c40dbcf` = commit `629e7bc` here). Work is ported **from** the snapshot repo **into** this one (3-way, base = the snapshot); **nothing flows back**: the snapshot repo stays behind and never receives content from here.

### Parity rule (summary)

Both impl branches MUST behave exactly like `main`, for the same inputs:

1. the **same behaviour**: prompts and parameters sent to the model, embedding inputs, HTTP responses, persisted rows (`chat_message`, `llm_usage_event`, `rag_audit`, billing ledgers), degraded/fallback paths;
2. the **same public surface**: REST endpoints, DTOs, status codes, error mappings (`@LlmResilience`, 503 + `Retry-After`), `ai.*` config keys, env vars;
3. the **same DB schema**: the Liquibase changelog set is byte-identical to `main`'s;
4. the **same contract tests**: `*/src/test/java/com/interviewme/contract/**` passes on every branch without edits (only `contract/support/**` may differ).

No one-branch features (except showcase-only, unreachable from public callers) and no one-branch fixes: a pre-existing quirk is kept everywhere or fixed on `main` first.

### Replicating a change

- Product changes (domain logic, DTOs, migrations, frontend, prompts in `rag-instructions.json`) land on **`main` first**, then `main` is **merged** directly into each impl branch (merge, never rebase); `main`'s behaviour wins. When a merged change touches `ChatService.buildSystemPrompt`-era code, re-apply it in `ProfileChatPromptAssembler` and in that branch's framework template rendering, and re-pin the contract goldens on that branch.
- Conflicts in AI plumbing on an impl branch: re-implement the change idiomatically for that framework; do not paste `main`'s hand-rolled code into the framework packages.
- Framework-specific changes (`aichat.lc4j.*`, `aichat.springai.*`, a dependency bump that alters behaviour) are mirrored on the sibling impl branch in the same session.
- Changes to the spec-053 part (contract tests, seams, harness) are made identically on both impl branches in the same session. Shared files stay byte-identical between the two: `*/src/test/java/com/interviewme/contract/**` (except `contract/support/**`) and `tooling/ai-parity/**`.

### Gates (a change is done only when it passes on both impl branches)

Behaviour reference: `main` of this repository. Each impl branch behaves **exactly** like it. A product change lands on `main` first, is merged directly into both impl branches, and then these gates pass on each branch. The harness is [`tooling/ai-parity/`](tooling/ai-parity/README.md) (commands, tiers, cassettes, known failures). The reference label is `pmain` (a detached checkout of `main`, e.g. `.claude/worktrees/priv-main-ref`); outputs under `$PARITY_OUT` (`/tmp/claude-1001/ai-parity-priv`).

| # | Gate | Command (from `tooling/ai-parity/`) | Pass condition |
|---|---|---|---|
| 1 | Full Gradle suite **including** `@Tag("docker")` Testcontainers tests | `PARITY_LABEL=<label> ./gradle-docker.sh <checkout>` | Every test that passes on `main` passes on the branch; branch-only tests are green. A `main` test may be absent only if the branch deletes the class it tests and ports every case. |
| 2 | Payload / response / persistence parity (stub LLM) | `./run-scenario.sh <checkout> <label>` then `./compare.py pmain <label>` | `RESULT: IDENTICAL`: LLM and embedding payloads, API responses and DB rows |
| 3 | E2E, replay tier (recorded LLM) | `./e2e.sh <label> <checkout> --tier replay` | Pass set equal to `pmain`'s; 0 LLM cassette misses (a miss = prompt drift) |
| 4 | E2E, live tier (real LLM, at most 2 workers) | `./e2e.sh <label> <checkout> --tier live` | Pass set equal to `pmain`'s; a flip is re-run up to 2 times before it counts |
| 5 | Spec 052 guardrail eval | `./eval.sh <label> <checkout>` | **Informational only, never a gate.** Report verdict agreement with `pmain`; verdicts vary between runs on byte-identical payloads |

- **Known failures are not part of a change.** E2E tests in `tooling/ai-parity/e2e-known-failures.txt` fail on `main` too; leave them alone unless the change is about them. Same for eval verdicts that flip between runs of `main` itself.
- **A deliberate behaviour change** (e.g. new `rag-instructions.json` rules) is made on `main`; after merging it into the impl branches, re-record the harness once from `pmain` (port plan §5: cassette, known failures, baseline status), commit the same files on both impl branches, and re-pin the contract goldens on each; the impl branches must then match the new `main`.
- **Guardrails stay prompt text only** on every branch: the `rag-instructions.json` blocks plus the turn reminder. No framework-level guardrail beyond `main`'s own: no `InputGuardrail`/`OutputGuardrail`, no blocking or rewriting advisor, no PII redaction. The one classifier/output replacement in the request path is `main`'s test-mode Jev guard, carried exactly as on `main`.
- **Frameworks stay idiomatic.** A parity fix bends the framework at its extension points (transport decorator / `RestClient` interceptor, custom `EmbeddingModel`, `QueryTransformer`/`QueryExpander`, `PromptTemplate`); it never reintroduces a hand-rolled HTTP client in place of the framework model.

Host rules: never build under `sudo`; every Gradle call is `flock`ed with `--no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1g`; one full suite (`flock /tmp/claude-1001/heavy-suite.lock`) and one parity stack per host; never touch the DEV/PROD containers or their `.env`.

### Data rule

Harness inputs and committed cassettes hold only synthetic data, the owner's public profile fixture and the committed spec-052 test-set questions, plus model answers about them. Raw visitor data, `specs/052` results/transcripts and DB exports never go into these branches (see the data exposure section below).

## 🚨 Data exposure review before widening access (MANDATORY)

This repo stores and analyses **chat transcripts from real visitors** of the public
profile — names, employers, job titles and verbatim messages. That is third-party
personal data under LGPD. Visitors consented to talk to the chatbot, **not** to be
committed to a repository that other people can read.

**Before any of these, run the `data-exposure-review` skill and act on its findings:**

- granting a person repo access, or making the repo public
- publishing an artifact, doc or post built from repo content
- committing anything derived from `chat_message`, `visitor`, `rag_audit`,
  `visitor_chat_log`, or any eval/export output built from them
- opening a PR to a fork or an external remote

The repo being *private* is not a control: a collaborator reads the **entire history**,
not just the current tree, so deleting a file in a later commit remediates nothing.

**Hard rule for analysis work:** raw transcripts stay in the database or the Obsidian
vault. What goes into git is **aggregated or pseudonymised** — counts, categories, and
examples as `Visitor A (student)`. Never commit a first name next to an employer; that
pair alone identifies someone.

