# Workspace Instructions

This workspace contains two related projects for the **Interview Me** platform (Live Resume & Career Copilot).

> **AI agents — start here:** the harness routing hub is [`docs/ai/README.md`](docs/ai/README.md). It maps your task to the right doc + a real [golden-example file](docs/ai/golden-examples.md), and [`docs/ai/verified-commands.md`](docs/ai/verified-commands.md) has the verified build/test/lint commands. This `CLAUDE.md` remains the canonical home for the deploy workflow + hard rules below.

> **This branch: `impl/langfuse`** — `main` plus a Langfuse observability variant: the AI plumbing is `main`'s, while LLM traces, the RAG audit and cost analytics go to Langfuse over OpenTelemetry (export off by default). Not one of the three parity branches below; the comparison with `main` is in [`docs/langfuse-comparison.md`](docs/langfuse-comparison.md). See [Branch model & replication](#branch-model--replication) before changing anything under AI plumbing, shared seams or contract tests.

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
- **DNS** (Cloudflare, Proxied): `apps.fhgomes.com` + `dev-apps.fhgomes.com` → `69.62.91.201`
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
# 2. Build
bash buildImage.sh
# 3. Deploy prod
docker compose up -d
# 4. Deploy dev
cd others/docker && docker compose up -d
```

### LLM Provider

Uses **claude-proxy** (OpenAI-compatible bridge) — wraps the Claude CLI session (Max subscription).

- App config: `AI_DEFAULT_PROVIDER=openai`, `OPENAI_BASE_URL=http://host.docker.internal:3457/v1`
- No API key needed — proxy uses Claude CLI auth
- If chat returns "Not logged in": `sudo -u unando claude login`
- Proxy services: `claude-proxy.service` (3456) + `claude-proxy-bridge.service` (3457)
- See OpenClaw docs for full proxy documentation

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
2. **Build Docker image:** `cd src && bash buildImage.sh X.Y.Z` (explicit tag)
3. **Tag latest:** `docker tag interview-me:X.Y.Z interview-me:latest`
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

This repository keeps **three long-lived branches** of the same product. They are functionally identical; only the AI plumbing differs. Full rules: [`specs/053-ai-framework-variants/spec.md`](specs/053-ai-framework-variants/spec.md) (§ The 3-Branch Model, § Concern Matrix). The side-by-side analysis lives in [`docs/ai-frameworks/COMPARISON.md`](docs/ai-frameworks/COMPARISON.md).

| Branch | Role | AI plumbing |
|---|---|---|
| `main` | **Manual reference implementation** and source of truth for product features | Hand-rolled HTTP clients, `LlmRouterService`, native-SQL RAG |
| `impl/langchain4j` | Framework variant A | LangChain4j (BOM `1.22.0`, beta modules `1.22.0-beta32`), no LangChain4j Spring Boot starters |
| `impl/spring-ai` | Framework variant B | Spring AI (BOM `1.1.8`, the newest line compatible with Boot 3.5), auto-config disabled |

On all three branches the guardrails are **prompt text only** (the `rag-instructions.json` blocks plus the per-turn reminder) and the model applies them; there is no code-level enforcement. Behavior reference: `c40dbcf`.

The line *"This branch: …"* near the top of this file is the only branch-specific text; this section is byte-identical in `CLAUDE.md` and `AGENTS.md` on all three branches.

### Parity rule (summary)

The three branches MUST produce, for the same inputs and a deterministic fake model:

1. the **same behavior** — HTTP responses, persisted rows (`chat_message`, `llm_usage_event`, `rag_audit`, billing ledgers), events, degraded/fallback paths;
2. the **same public surface** — REST endpoints, DTOs, status codes, error mappings (`@LlmResilience`, 503 + `Retry-After`), `ai.*` config keys, env vars;
3. the **same DB schema** — the Liquibase changelog set is byte-identical;
4. the **same contract tests** — `*/src/test/java/com/interviewme/contract/**` passes on every branch without edits.

Also: domain code (billing, audit persistence, consent/forget-me, BYOK storage, pricing, GraphRAG queries) stays untouched outside caller injection points; **no one-branch features** (unless marked showcase-only and unreachable from public callers, e.g. token streaming) and **no one-branch fixes** (pre-existing quirks are kept everywhere or fixed everywhere).

### Replicating a change

- **A change to a feature on any branch MUST be mirrored on the other two** — in the same PR batch or a tracked follow-up — **before any of them is tagged.**
- **Framework-agnostic changes** (domain logic, DTOs, migrations, frontend, prompts in `rag-instructions.json`, bug fixes that are not plumbing) are made on **`main` first**, then merged down. A non-plumbing fix discovered on an impl branch also goes to `main` first.
- **Syncing `main` into an impl branch** — merge, never rebase (the branches are long-lived and shared):

  ```bash
  git checkout impl/langchain4j && git merge main   # then the same for impl/spring-ai
  # conflicts in AI plumbing: re-implement the change idiomatically for that framework,
  # do not paste main's hand-rolled code into the framework packages
  cd src
  ./gradlew :sboot:bootJar -x test
  ./gradlew test -PexcludeDocker
  # then the gates below, on every branch
  ```

- **Framework-specific changes** (a change inside `aichat.lc4j.*` or `aichat.springai.*`, a dependency bump that alters behavior) MUST be mirrored on the sibling impl branch — and on `main` with a manual equivalent when the behavior changes — **in the same session**.
- **Contract tests are edited only on `main`** and reach the impl branches by merge. Only `contract/support/**` (the per-branch fixture builders) may differ between branches.
- `ChatService.java`, the shared ports (`ProfileChatEngine`, `ProfileChatPromptAssembler`, `HistoryWindow`, `RetrievedDocument`, and any shared parser listed under "Shared on all three branches" in the plan) and `LlmRouterService`'s public API are shared seams: change them on `main` only.

### Where each concern lives

| Concern | `main` | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|---|
| Model access, proxy (C1, C2) | `aichat.client` (`LlmClient` impls, `LlmClientRegistry`) | `aichat.lc4j.model` | `aichat.springai.model` |
| BYOK (C3) | `aichat.byok`, `backend .. byok.service.ByokAwareLlmRouter` | `aichat.lc4j.byok` | `aichat.springai.byok` |
| Routing, failover, gate, health (C4, C21) | `aichat.service.LlmRouterService`, `aichat.resilience`, `sboot .. config.LlmHealthIndicator` / `LlmResilienceContractValidator` | `aichat.lc4j.routing` | `aichat.springai.routing` |
| Embeddings, ingestion (C5, C6) | `aichat.service.EmbeddingService`, `ChunkingService` | `aichat.lc4j.embedding`, `.ingestion` | `aichat.springai.embedding`, `.ingestion` |
| Retrieval + tenant isolation, BM25 + RRF (C7, C8) | `aichat.service.HybridRetrievalService`, `aichat.repository` | `aichat.lc4j.retrieval` | `aichat.springai.retrieval` |
| Query transformation and routing (C9, C10) | `MultiQueryExpander`, `HyDEService`, `aichat.config.QueryRoutingConfig` | `aichat.lc4j.query`, `.query.routing` | `aichat.springai.query`, `.query.routing` |
| Rerank, compression (C11) | `ReRankingService`, `ContextualCompressionService` | `aichat.lc4j.rerank` | `aichat.springai.rerank` |
| RAG orchestration + trace (C12) | `aichat.service.RagService`, `RagTrace` | `aichat.lc4j.rag` | `aichat.springai.rag` |
| System prompts (C13) | `backend .. service.chat.ProfileChatPromptAssembler` + `sboot` `rag-instructions.json` | `aichat.lc4j.prompt` | `aichat.springai.prompt` |
| Guardrails (C14), prompt text only | `rag-instructions.json` blocks via `ProfileChatPromptAssembler` + `withTurnReminder` | `aichat.lc4j.prompt.RagInstructionsTemplates` + `lc4j.chat.Lc4jPromptAssemblerDelegate` | `aichat.springai.prompt` + `aichat.springai.guardrail.TurnReminderAdvisor` |
| Chat memory (C15) | `aichat.history.HistoryWindow` | `aichat.lc4j.memory` | `aichat.springai.memory` |
| Streaming showcase (C16) | none (stage events only) | `aichat.lc4j.streaming` | `aichat.springai.streaming` |
| Usage / telemetry (C17) | `LlmUsageTrackingService`, `aichat.client.OpenAiUsage`, `aichat.telemetry` | `aichat.lc4j.routing` listener, `.telemetry` | `aichat.springai.telemetry` |
| Structured output, legacy port (C18, C20) | fence-strip / regex parsing in the `backend` callers, `sboot .. config.LlmClientAdapter` | `aichat.lc4j.structured` | `aichat.springai.structured` |
| Fake model / chaos harness (C19) | `aichat.testharness` | `aichat.lc4j.fake` | `aichat.springai.fake` |
| Profile chat engine | `backend .. service.chat.ManualProfileChatEngine` | `com.interviewme.lc4j.chat.Lc4jProfileChatEngine` | `com.interviewme.springai.chat.SpringAiProfileChatEngine` |

`aichat.*` is `src/ai-chat/src/main/java/com/interviewme/aichat/`. The authoritative mapping is the Concern Matrix in the spec; the per-branch file lists and LOC are in `COMPARISON.md`.

### Gates (a change is done only when it passes on all three branches)

Behavior reference: all three branches behave **exactly** like `c40dbcf` (spec 053 owner review 1.1.0), and each impl branch behaves exactly like `main`. A change lands on `main` first, is merged into both impl branches, and then passes these gates on each branch. The harness is [`tooling/ai-parity/`](tooling/ai-parity/README.md); its README has the commands, tiers, cassettes and known failures.

| # | Gate | Command (from `tooling/ai-parity/`) | Pass condition |
|---|---|---|---|
| 1 | Full Gradle suite **including** `@Tag("docker")` Testcontainers tests | `PARITY_LABEL=<label> ./gradle-docker.sh <checkout>` | Every test that passes on `main` passes on the branch; branch-only tests are green. A `main` test may be absent only if the branch deletes the class it tests and ports every case. |
| 2 | Payload / response / persistence parity (stub LLM) | `./run-scenario.sh <checkout> <label>` then `./compare.py main <label>` (on `main`: `./compare.py baseline <label>`) | `RESULT: IDENTICAL`: LLM and embedding payloads, API responses and DB rows |
| 3 | E2E, replay tier (recorded LLM) | `./e2e.sh <label> <checkout> --tier replay` | Pass set equal to `main`'s; 0 LLM cassette misses (a miss = prompt drift) |
| 4 | E2E, live tier (real LLM, at most 2 workers) | `./e2e.sh <label> <checkout> --tier live` | Pass set equal to `main`'s; a flip is re-run up to 2 times before it counts |
| 5 | Spec 052 guardrail eval | `./eval.sh <label> <checkout>` | **Informational only, never a gate.** Report verdict agreement with `main`; verdicts vary between runs on byte-identical payloads |

- **Known failures are not part of a change.** E2E tests in `tooling/ai-parity/e2e-known-failures.txt` fail on `c40dbcf` too; leave them alone unless the change is about them. Same for eval verdicts that flip between runs of `main` itself.
- **A deliberate behavior change** is made on `main`, re-recorded there (gates 2–4 against `baseline` show the expected difference, and nothing else), and the impl branches must then match the new `main`.
- **Guardrails stay prompt text only** on every branch: the `rag-instructions.json` blocks plus the turn reminder. No `InputGuardrail`/`OutputGuardrail`, no blocking or rewriting advisor, no input classifier, no PII redaction, no output rewrite in the request path.
- **Frameworks stay idiomatic.** A parity fix bends the framework at its extension points (transport decorator / `RestClient` interceptor, custom `EmbeddingModel`, `QueryTransformer`/`QueryExpander`); it never reintroduces a hand-rolled HTTP client in place of the framework model.

Quick inner loop while coding (not a gate; Docker not needed):

```bash
cd src
flock /tmp/claude-1001/gradle-<branch>.lock ./gradlew :sboot:bootJar -x test --no-daemon --max-workers=2
flock /tmp/claude-1001/gradle-<branch>.lock ./gradlew test -PexcludeDocker --no-daemon --max-workers=2 \
  -x :frontend:npmInstall -x :frontend:npmBuild
#   <branch> = main | impl-langchain4j | impl-spring-ai
```

Never build under `sudo`. On the shared host, one full suite and one parity stack run at a time (the harness takes the locks).

### Data rule

Outsiders read this repository. Every fixture, snippet, doc line and commit message on every branch is **synthetic** (`Candidate Alpha (tenant 1)`, `Candidate Beta (tenant 2)`, `alpha@example.test`). Nothing is copied from `rag_audit`, `chat_message`, `visitor` or eval exports. See the data exposure section below.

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

