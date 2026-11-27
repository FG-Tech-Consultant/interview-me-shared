# AI Agent Entry Point

> **Provider-neutral routing hub for any AI coding agent** (Claude, Codex, Cursor, Copilot, …).
> Load this first, then jump to the *one* doc your task needs. Don't read everything — that wastes context.
> **Last verified:** 2026-09-25

**Interview Me** is a multi-tenant SaaS: Live Resume + Career Copilot + AI-mediated talent marketplace, with agent-native (MCP) access. Stack: Spring Boot 3.4.2 / Java 21 · React 18 + TS + MUI · PostgreSQL 18 + pgvector · LangChain4j (RAG) · Liquibase. Frontend is served under the subpath `/interviewme-app/`.

## Repo shape (3 projects, one monorepo)

| Project | Path | Stack | Build tool |
|---|---|---|---|
| Main app | `src/` | Spring Boot (8 Gradle modules) + React | **Gradle** (never Maven) |
| E2E tests | `e2e/` | Playwright + TypeScript | npm |
| MCP server | `mcp/` | TypeScript + MCP SDK | npm |

`src/` Gradle modules: `common`, `billing`, `backend` (domain/controllers/services/repos — plain lib), `ai-chat`, `exports`, `linkedin`, `sboot` (Spring Boot bootstrap + Liquibase migrations + config), `frontend`. **Migrations live in `sboot`, not `backend`.**

## Read-first, by task type

| Your task | Read (in order) |
|---|---|
| **Any code change** | this file → [`golden-examples.md`](./golden-examples.md) → [`verified-commands.md`](./verified-commands.md) → the exemplar for your layer |
| Backend endpoint / service / repo | `src/AGENTS.md` (hard rules: tenant gate, `@Transactional`, migrations) → golden example row |
| Frontend page / component | `src/AGENTS.md` (subpath, soft-auth, i18n lockstep) → golden example row |
| DB migration | `.specify/memory/liquibase-guidelines.md` → the idempotent migration example |
| E2E test | `e2e/CLAUDE.md` + `e2e/.specify/memory/` (POM, relative paths, DEV-only) |
| Build / test / lint / run | [`verified-commands.md`](./verified-commands.md) — the only place with executed, labeled commands |
| **Prompt / guardrail change** on the public chat (`rag-instructions.json`, `ProfileChatPromptAssembler`; contract tests `SystemPromptGoldenTest` / `GuardrailPromptContractTest`) | [`guardrail-eval-playbook.md`](./guardrail-eval-playbook.md) → `specs/052-hypothetical-guardrail-eval/` — replay from `llm_request`, A/B with `experimentalGuardrail`, ship as a gated block, never without the harness |
| Architecture / ADR | `docs/adr/ADR-*.md` + `.specify/memory/tech-context.md` |
| LLM usage ledger / pricing (`aichat.service.Llm*`, `aichat.kit`) or a `fhgKitVersion` bump | [`port-ledger.md`](./port-ledger.md) — what is delegated to the shared `fhg-kit`, adapter per port, and the test that pins "no observable change" |
| Business / positioning / ICP | Obsidian vault `10_Projects/interview-me/strategy/` (see CLAUDE.md "Knowledge Vault") |
| Feature spec workflow | `.specify/memory/constitution.md` + `specs/NNN-*/` + Speckit slash commands |
| Roadmap / what ships next | `ROADMAP.md` (workspace root) |

## Canonical docs (one fact, one home — don't duplicate)

| Fact type | Canonical source |
|---|---|
| Hard coding rules + gotchas | `src/AGENTS.md` (backend) · `e2e/CLAUDE.md` (tests) |
| Principles / constitution | `.specify/memory/constitution.md` |
| Product features + status | `.specify/memory/project-overview.md` |
| Tech stack details | `.specify/memory/tech-context.md` (Spring Boot 3.4.2 / Java 21 — corrected 2026-07-07) |
| Deploy workflow + PROD gating | root `CLAUDE.md` |
| Current version | `src/gradle.properties:appVersion` (live — never trust a doc for this) |
| Commands (verified) | [`verified-commands.md`](./verified-commands.md) |
| LLM path in PROD (claude-proxy quirks, MODEL_MAP, prompt assembly order, failure taxonomy) | [`guardrail-eval-playbook.md`](./guardrail-eval-playbook.md) |
| Exemplar files | [`golden-examples.md`](./golden-examples.md) |

## Do Not Break (the invariants agents most often violate)

1. **Multi-tenant defense in depth** — every authenticated tenant-scoped endpoint needs BOTH `@PreAuthorize` AND a service-layer `entity.tenantId == currentUser.tenantId` check. Cross-tenant → **403, never 404**. Only exception: global-uniqueness `*AcrossTenants` native queries (CPF, OAuth2 client_id).
2. **Version lockstep** — bump `src/gradle.properties:appVersion` AND `src/frontend/package.json:version` together.
3. **Subpath** — every internal frontend URL uses `import.meta.env.BASE_URL`.
4. **i18n lockstep** — every UI string touches both `en` and `pt-BR` JSONs.
5. **`@Transactional` on the service, not the controller** — double-wrapping masks 422/404 as 500 (Wave 9 bug).
6. **Migration idempotency** — wrap `<addColumn>`/`<createTable>` in `<preConditions onFail="MARK_RAN">`.
7. **DEV-first deploy gating** — never touch PROD compose until DEV is healthy and smoke passed.
8. 🚨 **Never run data-creating tests against PROD** — only `GET /actuator/{info,health}`.
9. **No prompt/guardrail change without the Spec 052 harness** — reproduce from `visitor_chat_log.llm_request`, A/B on DEV with `experimentalGuardrail`, score bypass *and* over-block, ship as a gated block rendered **after** the CONTEXT. "About the candidate" is not the same as "for the candidate" (PROD session 63).
10. **LLM model ids must exist in the claude-proxy `MODEL_MAP`** — an unknown name silently falls to the default (it was `opus` until 2026-09-25 and burned Max quota in PROD). The response `model` label is cosmetic; ask the model who it is.

Full rationale for each: `src/AGENTS.md` and root `CLAUDE.md`.

## Working agreement (provider-neutral)

- Read the relevant doc + exemplar **before** editing; follow existing patterns, don't invent APIs/env vars/deps.
- Make the **minimal, reviewable** change. No broad refactors unless asked.
- Self-check with a [`verified-commands.md`](./verified-commands.md) loop. If behavior changed, update/add a test.
- When a doc contradicts the code, trust the code and note the drift.
- Mark anything you couldn't verify as **To Confirm** — never present an inference as fact.

## Maintenance

If a PR changes **commands, module boundaries, or Do-Not-Break rules**, update this `docs/ai/` layer and bump the `Last verified` dates. Version numbers are deliberately not hardcoded here — they point at `gradle.properties`.
