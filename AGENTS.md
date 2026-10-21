# Agent Instructions

Workspace-level guidance for any AI coding agent working on the Interview Me platform.

> **New here? Start at [`docs/ai/README.md`](docs/ai/README.md)** — the provider-neutral routing hub. It points you to the right doc + [golden example file](docs/ai/golden-examples.md) for your task, and to [verified, labeled commands](docs/ai/verified-commands.md) for your build/test/lint feedback loop. This `AGENTS.md` remains the canonical home for the hard rules below.

> **This branch: `impl/langfuse`** — `main` plus a Langfuse observability variant: the AI plumbing is `main`'s, while LLM traces, the RAG audit and cost analytics go to Langfuse over OpenTelemetry (export off by default). Not one of the three parity branches below; the comparison with `main` is in [`docs/langfuse-comparison.md`](docs/langfuse-comparison.md). See [Branch model & replication](#branch-model--replication) before changing anything under AI plumbing, shared seams or contract tests.

## Codex and other agent runtimes

- Use this file and the task router above as the shared entry point. Read [`CLAUDE.md`](CLAUDE.md) explicitly for the Knowledge Vault, handoff documents and release runbook when that context is needed; it is not an automatic Codex import. Shared coding rules here and in scoped `AGENTS.md` files take precedence over conflicting older advice there (including controller transactions).
- Read [`src/AGENTS.md`](src/AGENTS.md) for application work and [`e2e/AGENTS.md`](e2e/AGENTS.md) for browser tests. The application memory and specs live at root `.specify/memory/` and `specs/`; E2E has its own `e2e/.specify/memory/`.
- Claude slash commands, `.claude/skills/`, hooks, permission settings and named agents are runtime-specific. If unavailable, read the relevant workflow instructions and templates, perform the spec/plan/tasks/checks manually, and report checks actually run. For graphify, check the CLI and graph exist; if unavailable, navigate with `rg` and source files and report that limitation.
- Local documentation and onboarding edits do not trigger a version bump, image build, deployment or git publication. Apply release runbooks only within the delivery scope requested in the conversation; retain the DEV-first and PROD test restrictions below.
- Check `git status --short` and `git branch --show-current` before changes; preserve existing work. The sibling Interview Me directories and internal worktrees may have different branches and instructions: inspect the current checkout instead of copying its status or assuming a shared deployment target.

## Projects

| Project | Path | Tech Stack | Purpose |
|---------|------|------------|---------|
| Main app | `./src/` | Spring Boot + React + PostgreSQL | Backend, frontend, AI/RAG features |
| E2E tests | `./e2e/` | Playwright + TypeScript | End-to-end test suite |
| MCP server | `./mcp/` | TypeScript + MCP SDK | Agent-native API access; see [`mcp/README.md`](mcp/README.md) |

## Deployment Context

| Env | URL | Port |
|-----|-----|------|
| PROD | `https://apps.fhgomes.com/interviewme-app/` | 8080 |
| DEV | `https://dev-apps.fhgomes.com/interviewme-app/` | 8081 |

- Frontend is served under `/interviewme-app/`; preserve Vite `base` and React Router `basename`.
- Nginx reverse proxy container: `opc-nginx-gateway`.
- Nginx config lives under `/home/unando/.openclaw/nginx/`.
- PROD compose: `src/docker-compose.yml`.
- DEV compose: `src/others/docker/compose.yaml`.
- Test DEV before PROD. Only update PROD compose after implementation and verification.
- 🚨 **NEVER run E2E/integration/contract tests against PROD.** Only `GET /actuator/info` and `GET /actuator/health` allowed for PROD validation. Tests create real tenants, consume real LLM tokens, leave persistent garbage that teardown often misses. For end-to-end validation post-deploy: manual browser test OR run E2E exclusively against DEV. Never `TEST_ENV=prod npx playwright test ...` on any spec other than actuator/health-only smoke. Validated by incident 2026-05-09 02:46 UTC.

## LLM Provider

The app uses `claude-proxy`, an OpenAI-compatible bridge wrapping Claude CLI auth.

- App config: `AI_DEFAULT_PROVIDER=openai`.
- Base URL: `OPENAI_BASE_URL=http://host.docker.internal:3457/v1`.
- No API key is needed for the proxy path.
- If chat returns `Not logged in`, the operator should run `sudo -u unando claude login`.
- Proxy services: `claude-proxy.service` on 3456 and `claude-proxy-bridge.service` on 3457.

## Database

- PostgreSQL with pgvector in Docker.
- PROD: `127.0.0.1:5433`.
- DEV: `127.0.0.1:5432`.
- Passwords live in gitignored `.env` files.
- DB ports bind to localhost only.

## Speckit

Both projects use `.specify/` as the persistent project memory and feature workflow.

Before implementation in the relevant project:

1. Read `.specify/memory/project-overview.md`.
2. Read `.specify/memory/constitution.md`.
3. Check other `.specify/memory/` files relevant to the change.
4. Check `.specify/templates/` when creating specs, plans, or tasks.

For small bugfixes, use a minimal feature directory only when the scope justifies it. For complex work, follow the full Speckit flow: specify, plan, tasks, implement.

## Main Project Rules

- Uses Gradle, not Maven.
- Build: `cd src && ./gradlew :sboot:bootJar -x test`.
- Run: `cd src && ./gradlew :sboot:bootRun`.
- Docker image: `cd src && bash buildImage.sh`.
- Multi-module Gradle modules include `backend/`, `ai-chat/`, `billing/`, `common/`, `sboot/`, `frontend/`, `exports/`, and `linkedin/`.
- `sboot` is the Spring Boot bootstrap module.
- `backend` is a plain library for domain logic, controllers, and services.
- Never use `mvn` or `mvnw`.

## Versioning

Increment version before building or deploying.

Update both files together:

- `src/gradle.properties`: `appVersion=X.Y.Z`.
- `src/frontend/package.json`: `"version": "X.Y.Z"`.

Use PATCH for bug fixes, MINOR for features, and MAJOR for breaking changes. Expected release flow: bump version, build, docker build, deploy DEV, verify, deploy PROD when requested, then commit if requested.

## Frontend Subpath Rules

All internal URLs must respect `import.meta.env.BASE_URL`.

- API clients: `${import.meta.env.BASE_URL}api`.
- Links: `${import.meta.env.BASE_URL}p/${slug}`.
- Redirects: `${import.meta.env.BASE_URL}login`.
- Backend-generated app paths need frontend-side prefixing when rendered as browser URLs.

## Backend Rules

- Prefer service-layer `@Transactional` boundaries.
- Use `@Transactional(readOnly = true)` for read/query service methods.
- Use `@Transactional` for writes.
- Do not load large datasets and filter in memory. Add repository queries with `WHERE` clauses and indexes.
- Never use `repository.findAll().stream().filter()` for production filtering.

## Liquibase

- New migration names: `yyyyMMddHHmmss-description.xml`.
- Master changelog: `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml`.
- Include rollback blocks.
- One logical change per file.
- Never modify deployed migrations; create a new migration.
- Prefer declarative XML (`createTable`, `addColumn`, `createIndex`) over raw SQL.

## E2E Project Rules

- Uses npm + Playwright, not Gradle or Maven.
- Install: `cd e2e && npm install`.
- Run all tests: `cd e2e && npm test`.
- Default target is DEV: `https://dev-apps.fhgomes.com/interviewme-app/`.
- Profiles: `TEST_ENV=dev`, `TEST_ENV=prod`, `TEST_ENV=local`, or `BASE_URL=...`.

Test paths must be relative, without a leading slash:

- Use `page.goto('login')`, not `page.goto('/login')`.
- Use `request.post('api/auth/login')`, not `request.post('/api/auth/login')`.
- URL assertions should include `/interviewme-app/`.

Follow the Page Object Model:

- Page objects live in `src/pages/`.
- Expose typed readonly `Locator` properties.
- Tests interact through page object methods.
- Re-export page objects from `src/pages/index.ts`.
- Keep page objects focused and under 150 lines when possible.

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

When the user types `/graphify`, invoke the `skill` tool with `skill: "graphify"` before doing anything else.

Rules:
- For codebase questions, first run `graphify query "<question>"` when graphify-out/graph.json exists. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- Dirty graphify-out/ files are expected after hooks or incremental updates; dirty graph files are not a reason to skip graphify. Only skip graphify if the task is about stale or incorrect graph output, or the user explicitly says not to use it.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).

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

