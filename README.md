# Interview Me

> ### Open source for non-commercial use
>
> Licensed under the [PolyForm Noncommercial License 1.0.0](./LICENSE). You can **use, study, run,
> modify and share** this code for any **non-commercial** purpose: learning, research, talks,
> personal projects, teaching, and use by non-profits, schools and public institutions.
> **Commercial use needs a separate license** (see [License](#license)).
>
> **PT-BR:** open source para fins **não comerciais** (PolyForm Noncommercial 1.0.0). Pode usar,
> estudar, rodar, modificar e compartilhar para estudo, pesquisa, palestras, projetos pessoais,
> ensino e por ONGs, escolas e instituições públicas. **Uso comercial exige licença à parte.**
>
> **ES:** código abierto para fines **no comerciales** (PolyForm Noncommercial 1.0.0). El uso
> comercial requiere una licencia aparte.

Multi-tenant SaaS that turns a CV into a conversational profile and lets companies post AI-interviewable jobs. Both sides — candidate and recruiter — meet through public, SEO-indexable surfaces and an AI scoring path that reuses the same prompt across self-fit, anonymous-fit, and recruiter-side triage.

**PROD:** https://apps.fhgomes.com/interviewme-app/  ·  **DEV:** https://dev-apps.fhgomes.com/interviewme-app/  ·  **Current:** v1.100.4

## Monorepo

This is a single git repo containing three independently-built sub-projects:

| Folder | Purpose | Stack | README |
|--------|---------|-------|--------|
| [`src/`](./src) | Spring Boot + React main app | Java 21, Spring Boot 3.4, PostgreSQL 18, React 18, MUI, Vite | [src/README.md](./src/README.md) |
| [`e2e/`](./e2e) | Playwright E2E test suite | TypeScript, Playwright | [e2e/README.md](./e2e/README.md) |
| [`mcp/`](./mcp) | MCP server (PKCE login + 10 tools) | TypeScript, `@modelcontextprotocol/sdk` | [mcp/README.md](./mcp/README.md) |

Plus workspace-level:

- [`docs/`](./docs) — cross-cutting docs (e.g. monorepo migration plan)
- [`tooling/`](./tooling) — build helpers (e.g. GeoNames seed importer)
- [`CLAUDE.md`](./CLAUDE.md) · [`AGENTS.md`](./AGENTS.md) — instructions for AI coding sessions starting from the workspace root

The git root is the workspace root. Originated from merging the legacy single-project repos (`interview-me-prj`, `interview-me-test-prj`, `interview-me-mcp-prj`) via `git filter-repo --to-subdirectory-filter` — full history preserved end-to-end. See [`docs/MONOREPO_MIGRATION_PLAN.md`](./docs/MONOREPO_MIGRATION_PLAN.md).

## What it does

**Candidates** build a Live Resume that recruiters can chat with via an embedded RAG-powered Career Assistant. Land on any vacancy and interview the role with the Job Fit Copilot — an AI conversation that produces a structured `FitScore`. Drop a contact (anonymous lead) or sign in to auto-apply. Sign in with email/password or Google. **Bring Your Own Key** to use your own LLM provider for chat.

**Companies** register a tenant, post jobs (AI-assisted with optional wizard mode), customize branding (color + logo + tagline + agent name with WCAG-enforced contrast), preview branding live in a separate tab, see leads ranked by AI fit score with status triage, and reach high-fit candidates via in-platform messaging. Public API + ATS integrations via OAuth2 client_credentials.

**Demo company on every boot:** Sigma Software Group at `/companies/sigma-software-group`.
On a **fresh local or DEV database** the seed creates `demo@sigma.software` with the password
`SigmaDemo2026!`. ⚠️ **This is a dev/local-only credential.** The hosted DEV and PROD
environments have this account rotated to a secret password that is not published anywhere in
this repository — the seed never overwrites an existing user, so the rotation sticks. Do not
attempt to use it against the live sites.

## Quickstart

```bash
# Run the full app (single bundle)
cd src && ./gradlew :sboot:bootJar -x test
java -jar src/sboot/build/libs/sboot-1.0.0.jar    # http://localhost:8080

# Or split dev mode (Vite frontend + Spring backend)
cd src/others/docker && docker compose up -d db
cd src && ./gradlew :sboot:bootRun
cd src/frontend && npm install && npm run dev      # http://localhost:5173

# E2E tests
cd e2e && npm install && TEST_ENV=dev npx playwright test

# MCP server (after login flow)
cd mcp && npm install && npm run build
npx interview-me-mcp login
```

## Build & deploy

Bump version in BOTH `src/gradle.properties` and `src/frontend/package.json`, then:

```bash
cd src && bash buildImage.sh X.Y.Z
cd src/others/docker && IM_APP_VERSION=X.Y.Z docker compose up -d   # DEV
cd src && IM_APP_VERSION=X.Y.Z docker compose up -d                 # PROD
```

Detailed build/deploy/env-var contract in [`src/README.md`](./src/README.md).

## Specs & decisions

Speckit framework. Memory at [`.specify/memory/`](./.specify/memory). Numbered specs at [`specs/`](./specs) (015..025) covering OAuth2, BYOK, PKCE+MCP, Google sign-in, branding, audit/rate-limit, tech debt, URL hierarchy, wizard+salary, salary benchmark, toast notifications.

ADRs (Architecture Decision Records) live alongside their specs under `src/specs/{NNN}/adr-*.md`.

## Roadmap

Currently in PROD: v1.88.1 (Waves 0–36 + Specs 037–048). See `.specify/memory/project-overview.md` §11 for the ship log.

In flight / specced:

- Wave 31 — Job creation wizard frontend (backend live)
- Wave 33 — Page-by-page Alert→toast migration (notistack infra live)
- Wave 28 — Audit log + rate limiting
- Wave 32 — Internal salary benchmark v2

Forward 90 days: full Spring Authorization Server (Phase 3), OpenAPI 3.1 polish (Phase 7), TS/Python/Java SDK gen (Phase 8), MCP v0.1 publish to npm + Smithery (Phase 9). See [`src/docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md`](./src/docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md).

## License

**[PolyForm Noncommercial License 1.0.0](./LICENSE)** — © 2026 Fernando Gomes.

| ✅ Allowed (non-commercial) | ❌ Needs a commercial license |
|-----------|---------------|
| Read, study, run and modify the code | Running it as a paid product or SaaS |
| Fork it and share copies or changes (keep the `LICENSE` and its `Required Notice` line) | Using it inside a company's product, service or internal tooling for profit |
| Use it in talks, courses, research and personal projects | Selling it, or work for clients built on it |
| Use by charities, schools, public research and government bodies | Any other use with an anticipated commercial application |

If you are unsure whether your use is commercial, ask before using it.

Any `"license"` value inside a `package.json` or similar manifest only points to this license —
[`LICENSE`](./LICENSE) is the controlling document for this entire repository.

Contributions are welcome via pull request. By submitting one, you grant Fernando Gomes a perpetual, irrevocable,
worldwide, royalty-free license to use, modify, relicense and distribute your contribution under any terms,
including commercial licenses, and you confirm you have the right to grant it.

Commercial licensing: **tech.fernando.gomes@gmail.com**
