# Codex Instructions

Repository-level guidance for any AI coding agent working on the `src/` module, the main Interview Me application.

> **Start at the harness hub** [`../docs/ai/README.md`](../docs/ai/README.md) — task routing + [golden-example files](../docs/ai/golden-examples.md) + [verified commands](../docs/ai/verified-commands.md). This `AGENTS.md` is the canonical home for the hard rules below.

> **Spec 053 branches:** `impl/langchain4j` and `impl/spring-ai` (each = `main` + the spec-053 seams, contract tests and harness + its framework) must behave exactly like `main`; `main` is merged into each directly. Before touching AI plumbing, shared seams, migrations or `contract/` tests, read **Branch model & replication** in [`../CLAUDE.md`](../CLAUDE.md#branch-model--replication) / [`../AGENTS.md`](../AGENTS.md#branch-model--replication).

Read this together with [`../AGENTS.md`](../AGENTS.md), including its runtime and delivery-scope guidance. Paths in this file are relative to `src/` unless stated otherwise. [`CLAUDE.md`](CLAUDE.md) is supplementary reference, not an automatic Codex import.

## Read first

1. `../.specify/memory/project-overview.md` — product context and backlog; read `gradle.properties:appVersion` for the checkout version
2. `../.specify/memory/constitution.md` — non-negotiable principles (multi-tenancy, migrations, AI cost tracking)
3. `../.specify/memory/tech-context.md` — RAG pipeline, LLM proxy, embeddings
4. `../.specify/memory/liquibase-guidelines.md` — migration contract
5. `README.md` — public-facing setup + endpoint summary
6. Parent workspace guide: `../AGENTS.md`

Don't propose features without checking the **Active follow-up backlog** at the bottom of `project-overview.md` — the next thing the human is going to ask is probably already on that list.

## Project Shape

- Multi-module Gradle project: `backend/`, `ai-chat/`, `billing/`, `common/`, `sboot/`, `frontend/`, `exports/`, `linkedin/`.
- `sboot` is the Spring Boot bootstrap module: application entrypoint, config, resources, DB changelogs.
- `backend` is a plain library for domain logic, controllers, repositories, and services.
- Frontend: React 18+, TypeScript, MUI, React Query, i18n with `en` and `pt-BR`.
- AI: backend-controlled LLM integration with provider routing and cost tracking.
- LLM usage ledger + cost estimate bind to the shared **fhg-kit** (`io.github.fhgomes:fhg-kit-llm`, `fhgKitVersion` in `gradle.properties`) through `ai-chat/src/main/java/com/interviewme/aichat/kit/`. Semantics unchanged in wave 1; the kit must be resolvable (`~/.m2` or GitHub Packages token) for the build — see root `AGENTS.md` → Shared library prerequisite and `../docs/ai/port-ledger.md`.
- RAG: LangChain4j + pgvector.
- Multi-tenant data model: tenant-scoped entities need `tenant_id` and tenant filtering.

## Build System

This project uses Gradle, not Maven.

- Build backend boot jar: `./gradlew :sboot:bootJar -x test`
- Run locally: `./gradlew :sboot:bootRun`
- Build Docker image: `bash buildImage.sh X.Y.Z` — on the app VPS it falls back to `sudo docker` (root-only socket, root-owned `~/.docker/buildx`) and tags `:latest`.
- Never use `mvn` or `mvnw`.

## Environments

- PROD compose: `docker-compose.yml`. Only update after implementation and verification.
- DEV compose: `others/docker/compose.yaml`. Test here first.
- E2E tests live in the workspace-root `e2e/` project and normally run against DEV. (The `_legacy_interview-me-test-prj` dir is dead — ignore it.)

## Hard rules

### Security

**Never commit secrets, IPs, or operational hardening notes.** Repo had a 725-line `SECURITY-HARDENING-PLAN.md` with a Gmail app password and the public server IP committed in 2026-03-25 — removed in commit `9da853e` on 2026-05-02 along with the `MAIL_PASSWORD` rotation procedure. The file remained in git history; only credential rotation actually mitigates that kind of leak. Don't add new operational docs to the repo. Keep them in 1Password / vault / out-of-tree notes.

`.gitignore` already excludes `.playwright-mcp/`, `SECURITY-HARDENING-PLAN.md`, `.env`, `.env.local`. **Add to gitignore before adding any file that could plausibly carry secrets.**

### Multi-tenancy gate (defense in depth)

Every authenticated controller path under `/api/v1/**` that touches a tenant-scoped resource must do BOTH:

1. `@PreAuthorize("hasRole('...')")` for role enforcement
2. Explicit `app.tenantId == user.tenantId` check in the service, throwing `AccessDeniedException` on mismatch (returns 403 to the client)

Role check alone is insufficient — any COMPANY_ADMIN could fish other tenants' lead IDs without the tenant gate. Pattern is locked in `LeadsService.updateStatus`, `LeadsService.getLeadChatTranscript`, `RecruiterContactService.contactCandidate`. Replicate it in every new authenticated tenant-scoped endpoint.

### `@Transactional` boundary

Don't double-wrap `@Transactional` on a controller method that calls an `@Transactional` service AND catches checked exceptions to map to HTTP codes. The inner service marks the transaction rollback-only on throw; the outer controller `@Transactional` then throws `UnexpectedRollbackException` at commit, masking the intended 422/404 with a 500.

Bug shipped + fixed in Wave 9 (`AuthenticatedJobFitController`). When in doubt, transactions belong on the service, not the controller.

### Soft-auth probe

Public pages that conditionally render UI based on auth state must NOT use the global `apiClient` for the auth probe — its 401-redirect interceptor will bounce expired-token visitors away from the public page mid-render. Use a separate axios instance:

```ts
const softAuthClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
```

Pattern locked in `RecruiterContactCard.tsx` and `JobFitFromProfileBanner.tsx`. New public-page auth-aware components must follow the same shape.

### Auth endpoint validation

Backend `@Email` and `@NotBlank` validators reject leading/trailing whitespace. The frontend trims `email.trim()`, `password.trim()`, etc. before sending the auth mutation so autocomplete / mobile-keyboard whitespace doesn't trigger a "Validation failed" 400. Field-level `fieldErrors` from the GlobalExceptionHandler are mapped to `TextField.error + helperText`, not the generic Alert banner.

Same trim pattern is applied in `LoginPage`, `RegisterPage`, `CompanyRegisterPage`. Replicate when adding new auth surfaces.

### Migrations

Timestamp-based filename `YYYYMMDDHHMMSS-description.xml`, master changelog at `sboot/src/main/resources/db/changelog/db.changelog-master.yaml`, always include `<rollback>`, never modify deployed migrations. Full rules in `../.specify/memory/liquibase-guidelines.md`.

### Public chat prompt / guardrails (`sboot/src/main/resources/rag-instructions.json`, `ChatService.buildSystemPrompt`)

- Never ship a prompt change without the Spec 052 harness (`../specs/052-hypothetical-guardrail-eval/`, DEV only). Reproduce the case from `visitor_chat_log.llm_request`, A/B with `experimentalGuardrail` (`debug:true`), score **bypass and over-block**, then ship as a gated block (test-mode key in `disabledGuardrails` + frontend `GUARDRAIL_KEYS`) with a unit test pinning the JSON. Playbook: `../docs/ai/guardrail-eval-playbook.md`.
- New rails go **after** the CONTEXT block (the proxy inlines the system prompt; the last thing read wins — PROD msg 263).
- "About the candidate" ≠ "for the candidate": scope rules need a stance (session 63 — interview scripts and tests *against* the candidate passed every topic gate on Sonnet 5 and Opus 5).
- Model ids the app sends must exist in the claude-proxy `MODEL_MAP`; the response `model` label is cosmetic.

### Versioning

Bump BOTH `gradle.properties` (`appVersion=X.Y.Z`) and `frontend/package.json` (`"version": "X.Y.Z"`) before building or deploying. Use PATCH for bug fixes, MINOR for new features, and MAJOR for breaking changes. Build, tag `interview-me:latest` to the new SHA, then `docker compose up -d` in DEV first. Deploy PROD only after DEV verification and when requested, with `IM_APP_VERSION=X.Y.Z` pinned in `.env`.

### Subpath deployment

The app is served under `/interviewme-app/`. All internal frontend URLs must use `import.meta.env.BASE_URL`:

- API clients: `${import.meta.env.BASE_URL}api`
- Links: `${import.meta.env.BASE_URL}p/${slug}`
- Redirects: `${import.meta.env.BASE_URL}login`
- Browser URLs derived from backend-generated paths need frontend-side prefixing.

## Workflow

1. For non-trivial work, create or update a Speckit feature directory under `specs/`.
2. For small bugfix-style changes, keep documentation minimal and clear.
3. Run smoke E2E (`cd ../e2e && TEST_ENV=dev npm run test:smoke`) before claiming anything is shipped.
4. Maintain `data-testid` on every new interactive element so analytics and E2E have a stable contract.
5. Don't propose `git filter-repo` or force-push to main without explicit human approval. The "never force-push to main" guardrail is hard.
6. Do not perform git commits, pushes, branch changes, or history edits unless the user explicitly asks.

## Conventions

- **Commit messages**: prefer `feat: …`, `fix: …`, `chore: …`, `docs: …`. Multi-line bodies are normal — explain the WHY plus follow-up ideas. Don't use the Claude `Co-Authored-By` trailer (project-specific).
- **PR-less workflow**: this repo merges direct to `main`. Never push to forks. CI is implicit (smoke against DEV after each push).
- **Comments in code**: only for the WHY when it's non-obvious. Don't restate WHAT the identifiers already explain.
- **Frontend patterns**: MUI components, `data-testid` on interactive elements, i18n keys in `frontend/src/locales/{en,pt-BR}/{namespace}.json`, namespace registered in `i18n.ts`.
- **Backend patterns**: records for DTOs, `@Transactional` on services not controllers (see above), Hibernate `@Filter(name="tenantFilter")` for multi-tenant entities.
- **Performance**: use repository queries for filtering. Do not fetch broad datasets and filter with streams in application memory.

## Sigma demo

Every boot reseeds the `Sigma Software Group` company at `/companies/sigma-software-group` + the active job at `/jobs/senior-fullstack-typescript-sigma`. Login `demo@sigma.software` / `SigmaDemo2026!` (`COMPANY_ADMIN`) — **fresh/local DB only**; hosted DEV and PROD are rotated (password in the untracked `.secrets`, key `sigma_prod_demo`). The runner skips existing users, so rotations survive restarts. For E2E against hosted envs export `SIGMA_PASSWORD`. Disable with `interviewme.seed.sigma.enabled=false` in environments that shouldn't carry the demo.

The seed runner (`SigmaSoftwareSeedRunner`) is idempotent and refresh-aware: it overwrites company description, logo, and job description on every boot so doc edits in the seed code land in DEV/PROD without manual SQL. CRUD-editable fields stay null-safe (`if (slug == null) set`).

## 🚨 PROD safety rule

**NEVER run E2E/integration/contract tests against PROD.** Only `GET /actuator/info` and `GET /actuator/health` allowed. Tests create real tenants, consume real LLM tokens, leave persistent garbage. For end-to-end validation post-deploy use the browser manually OR Playwright against DEV (`TEST_ENV=dev`). See workspace-root `CLAUDE.md` "PROD-deploy gating rules → Rule 4" for full rationale.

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

