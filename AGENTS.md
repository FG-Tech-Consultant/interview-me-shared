# Agent Instructions

Workspace-level guidance for any AI coding agent working on the Interview Me platform.

> **New here? Start at [`docs/ai/README.md`](docs/ai/README.md)** — the provider-neutral routing hub. It points you to the right doc + [golden example file](docs/ai/golden-examples.md) for your task, and to [verified, labeled commands](docs/ai/verified-commands.md) for your build/test/lint feedback loop. This `AGENTS.md` remains the canonical home for the hard rules below.

## Projects

| Project | Path | Tech Stack | Purpose |
|---------|------|------------|---------|
| Main app | `./src/` | Spring Boot + React + PostgreSQL | Backend, frontend, AI/RAG features |
| E2E tests | `./e2e/` | Playwright + TypeScript | End-to-end test suite |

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

