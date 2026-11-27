# Agent Instructions

Workspace-level guidance for any AI coding agent working on the Interview Me platform.

> **New here? Start at [`docs/ai/README.md`](docs/ai/README.md)** — the provider-neutral routing hub. It points you to the right doc + [golden example file](docs/ai/golden-examples.md) for your task, and to [verified, labeled commands](docs/ai/verified-commands.md) for your build/test/lint feedback loop. This `AGENTS.md` remains the canonical home for the hard rules below.

> **This branch: `impl/spring-ai`** — the Spring AI implementation of the AI plumbing: PRIVATE `main` + the behaviour-neutral spec-053 seams, contract tests and parity harness (this branch's own copy, kept identical to `impl/langchain4j`'s) + the Spring AI change; port of the snapshot repo's `impl/spring-ai` plus PRIVATE `main`'s newer AI-path behaviour (Spec 052 V2/V3 blocks). Merge `main` in, never rebase. See [Branch model & replication](#branch-model--replication) before changing anything under AI plumbing, shared seams or contract tests.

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
- Nginx config lives under `/home/unando/.openclaw/nginx/` **on the edge VPS (69.62.91.201)**. The app containers run on the app VPS (tailnet `100.70.60.89`); nginx reaches `100.70.60.89:8080/8081` over Tailscale. No nginx on the app VPS.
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
- Proxy services: `claude-proxy.service` on 3456 and `claude-proxy-bridge.service` on 3457 (`codex-proxy.service` on 3458, failover only).
- The proxy flattens system + history into one CLI prompt, ignores `max_tokens`/`temperature`, maps model ids via `MODEL_MAP` (unknown id → default; it was `opus` until 2026-09-25) and returns a cosmetic `model` label. Add new model ids to the map first. Details + eval workflow: `docs/ai/guardrail-eval-playbook.md`.
- Any change to `rag-instructions.json` or `ChatService.buildSystemPrompt` is gated by the Spec 052 harness on DEV (reproduce from `visitor_chat_log.llm_request`, A/B via `experimentalGuardrail`, check over-block too). New rails render **after** the CONTEXT block.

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
- Docker image: `cd src && bash buildImage.sh X.Y.Z` (sudo fallback + `:latest` tag built in). PROD compose needs `-p interview-me-prj`.
- Multi-module Gradle modules include `backend/`, `ai-chat/`, `billing/`, `common/`, `sboot/`, `frontend/`, `exports/`, and `linkedin/`.
- `ai-chat/.../com/interviewme/aichat/kit/` holds the adapters to the shared library **fhg-kit** (`io.github.fhgomes:fhg-kit-llm`, pinned by `fhgKitVersion` in `src/gradle.properties`): `LlmUsageEventRecorder` (kit `AiUsageEvent` → `llm_usage_event` row), `LlmPriceTables` + `PrefixFallbackPriceTable` (`ai.pricing` → kit price table). What moved and what is observably different: [`docs/ai/port-ledger.md`](docs/ai/port-ledger.md).
- `sboot` is the Spring Boot bootstrap module.
- `backend` is a plain library for domain logic, controllers, and services.
- Never use `mvn` or `mvnw`.

### Shared library prerequisite (fhg-kit)

- The build resolves `io.github.fhgomes:fhg-kit-*` from `~/.m2` first, then GitHub Packages; Maven Central is content-filtered to **exclude** that group (anti-squatting). A fresh machine needs ONE of: `./gradlew publishToMavenLocal` in the fhg-kit checkout at the pinned version, or `GITHUB_ACTOR`/`GITHUB_TOKEN` (read:packages) in the environment (or `gpr.user`/`gpr.key` in `~/.gradle/gradle.properties`). Never commit credentials.
- Bumping `fhgKitVersion` is a deliberate change: read the kit `CHANGELOG`, re-run `:ai-chat:test` and `:backend:test`, and update `docs/ai/port-ledger.md`.
- Wave 1 (2026-10-25) changed **no semantics**: `llm_usage_event` rows keep the same columns and values, success-only, `REQUIRES_NEW`, same `gen_ai.*` meters; cost arithmetic reproduces the previous numbers to the last decimal for the shipped (whole-dollar) rate card (a 0.000001 total-rounding divergence exists only for cent-level prices — see the ledger). Model-id **prefix matching is now a documented fallback** (`PrefixFallbackPriceTable`, used only when the kit's exact match misses) that wave 2 replaces with explicit `aliases` in `ai.pricing`. The one visible difference: `pricing_model` names the price entry actually applied on a prefix hit.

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

Spec 053 (AI framework variants) lives in this repository on **branches beside `main`**; `main` itself is not touched by it and stays the production line. Full rules: [`specs/053-ai-framework-variants/spec.md`](specs/053-ai-framework-variants/spec.md) (§ The 3-Branch Model, § Concern Matrix); the port of the work into this repository: [`specs/053-ai-framework-variants/port-plan.md`](specs/053-ai-framework-variants/port-plan.md); side-by-side analysis: [`docs/ai-frameworks/COMPARISON.md`](docs/ai-frameworks/COMPARISON.md).

| Branch | Role | AI plumbing |
|---|---|---|
| `main` | **Production line** and source of truth for product behaviour (V2/V3 guardrail blocks, LadybugDB fix, …) | hand-rolled HTTP clients, `LlmRouterService`, native-SQL RAG |
| `impl/langchain4j` | Framework variant A: `main` + the spec-053 seams, contract tests and harness + the LangChain4j change | LangChain4j (no LangChain4j Spring Boot starters) |
| `impl/spring-ai` | Framework variant B: `main` + the spec-053 seams, contract tests and harness + the Spring AI change | Spring AI (auto-config disabled) |

The spec-053 part is behaviour-neutral: the seams (`ProfileChatEngine`, `ProfileChatPromptAssembler`, `HistoryWindow`, `RetrievedDocument`, BYOK seam), contract tests pinned to `main`'s prompt, `@Tag("docker")`, and the `tooling/ai-parity` harness with cassettes recorded from `main`. **Each impl branch carries its own copy** of it; there is no branch between `main` and the impl branches. (A seams-only intermediate branch, `ai/053-base`, existed during the port on 2026-10-11 and was removed the same day; its commits live on inside both impl branches.)

Guardrails are **prompt text only** on every branch (`rag-instructions.json` assembled by `ProfileChatPromptAssembler`); no framework input/output guardrail, advisor, classifier, redaction or rewrite in the request path.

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
- **Guardrails stay prompt text only** on every branch: the `rag-instructions.json` blocks plus the turn reminder. No `InputGuardrail`/`OutputGuardrail`, no blocking or rewriting advisor, no input classifier, no PII redaction, no output rewrite in the request path.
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

