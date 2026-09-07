# Interview Me — Cold-Session Boot

> **One-page snapshot for any new Claude/Codex session.** Read this first; deep links at the bottom.
> **Last refreshed:** 2026-05-06 PM (final-pass)
> **PROD floor:** v1.57.0

## What Interview Me is

**Live Resume + Career Copilot + AI-mediated talent marketplace** with **agent-native programmatic access**. Multi-tenant SaaS (Spring Boot 3.4.x + React 18 + PostgreSQL 18 + pgvector + LangChain4j + Liquibase). Two public surfaces (candidate `/p/:slug`, company `/companies/:slug` + `/jobs/:companySlug/:jobSlug`) with conversational JobFit chat, RAG-grounded recruiter chat, OAuth2 Public API, and MCP scaffold v0.1. The product wedges three audiences: senior devs (B2C/PLG), scale-up tech hiring teams (B2B SMB anti-Gupy), and AI agent builders (B2B Infra MCP-first).

## 3 wedges (single-line positioning)

1. **Career Copilot pro Senior Dev** — your profile interviews recruiters 24/7 grounded in STAR stories (B2C/PLG, ICP-A)
2. **Anti-Gupy candidate experience layer** — branded conversational `/careers` that ranks leads by fit + transparency, plugs into your existing Greenhouse/Ashby (B2B SMB, ICP-B)
3. **Agent-Native Talent API + MCP server** — first canonical talent data source for AI agents (B2B Infra, ICP-C)

## Current PROD + access URLs

| Env | URL | Port |
|-----|-----|------|
| **PROD** (`v1.57.0` floor) | `https://apps.fhgomes.com/interviewme-app/` | 8080 |
| **DEV** | `https://dev-apps.fhgomes.com/interviewme-app/` | 8081 |
| **Health check** | `/actuator/info` returns `version=X.Y.Z` |

Frontend served under subpath `/interviewme-app/` (Vite `base` + React Router `basename`). Reverse proxy: nginx in Docker (`/home/unando/.openclaw/nginx/`). DNS: Cloudflare proxied → `69.62.91.201`.

## Project structure

```
/var/opt/workspaces/interviewme/
├── OVERVIEW.md                      ← you are here
├── CLAUDE.md                        ← workspace instructions (autonomy + workflow)
├── AGENTS.md                        ← agent rules of engagement
├── ROADMAP.md                       ← wave queue + open backlog (single source of truth)
├── RESUME.md                        ← cross-session handoff
├── src/                             ← Spring Boot + React monorepo
│   ├── gradle.properties            ← appVersion=X.Y.Z
│   ├── frontend/package.json        ← MUST match appVersion
│   ├── backend/, ai-chat/, billing/, common/, sboot/, exports/, linkedin/  (Gradle modules)
│   ├── frontend/                    ← React + TS + MUI + i18n (en + pt-BR)
│   ├── docker-compose.yml           ← PROD compose
│   ├── others/docker/compose.yaml   ← DEV compose
│   ├── .specify/memory/             ← TECHNICAL context (constitution, overview, liquibase, etc.)
│   ├── specs/                       ← speckit feature specs (NNN-name/{spec,plan,tasks}.md)
│   └── docs/                        ← roadmaps, ADRs, monorepo migration plan
├── e2e/                             ← Playwright + TS test project
│   └── .specify/memory/             ← e2e principles + project overview
├── mcp/                             ← MCP server scaffold (Wedge 3, TS + @modelcontextprotocol/sdk)
└── .specify/memory/                 ← workspace-level memory (cross-project)
```

## Memory + vault entry points

- **Workspace memory:** `/var/opt/workspaces/interviewme/.specify/memory/{project-overview,constitution,liquibase-guidelines,tech-context,version-tracking}.md`
- **Auto-memory (persists across sessions):** `/root/.claude/projects/-var-opt-workspaces-interviewme/memory/MEMORY.md`
- **Vault project hub (strategic/business):** `/home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/`
  - `strategy/2026-05-06-positioning-icp-narrative.md` — 3-wedge stack + ICPs (D1-D7, C3-C9) + investor narrative + 2026-05-06 PM update
  - `architecture/2026-05-06-features-and-stack-roundup.md` — deep architecture + crypto inventory + integration audit
- **Vault portfolio:** `/home/unando/.openclaw/vault/knowledge/15_Portfolio/projects/interview-me-features-roundup.md` — "what does Interview Me do today?" canonical answer

## Strict rules (cite when applying)

1. **DEV-first deploy gating** (constitution v2.5.0 Principle 16): never `cd src && docker compose up -d` until DEV is healthy AND smoke E2E passed. WIP backlog drains to DEV before any PROD touch. Hotfix exception only when PROD is broken.
2. **Agent-driven coding**: implementer agents (im-dev, im-frontend) execute specs; main thread coordinates and reviews. Do NOT code on main while agents are in flight.
3. **Hotfix exception**: emergency rollback to a previously-known-good `IM_APP_VERSION` allowed without DEV gate, but MUST be documented in the SESSION doc.
4. **Multi-tenant defense in depth** (Principle 8 + 18): every protected endpoint has `@PreAuthorize` AND service-layer `entity.tenantId == currentUser.tenantId()` check. Cross-tenant returns 403, never 404. Single exception: global-uniqueness checks via `*AcrossTenants` `nativeQuery` (CPF, OAuth2 client_id).
5. **Migration idempotency** (Principle 15): every `<addColumn>` / `<createTable>` SHOULD use `<preConditions onFail="MARK_RAN">` (root cause of v1.56.1 hotfix).
6. **Premium feature flag** (Principle 17): paid-tier features ship behind `VITE_FEATURE_*` + `INTERVIEWME_FEATURES_*_ENABLED` defaulting OFF, with controller 403 + sidebar/route gate.
7. **Versioning**: bump BOTH `gradle.properties:appVersion` AND `frontend/package.json:version`, in lockstep.
8. **Subpath**: every internal URL uses `import.meta.env.BASE_URL` prefix.
9. **i18n lockstep**: every UI string change updates `en` AND `pt-BR` JSONs together.
10. **No coding on docs sessions**: docs-only changes → no version bump, no deploy, just commit + push.

## Last session highlights (2026-05-06 PM)

- **PROD floor v1.41.0 → v1.57.0** in 24h (16 minor/patch releases stacked on top of W22)
- **Security hotfixes** v1.53.2 (`RequireAdmin` route gate + Turnstile WIP rollback) and v1.56.1 (`<preConditions>` on locale migration)
- **PM-feedback batches 1+2** (10 items): locale defaults, "Your full name" relabel, curated skills taxonomy, share opt-in flip, CPF Profile + Google OAuth gate, anti-bot chat Layers 2+3 (Bucket4j), JobMock fidelity, JobsList filters, Job engagement metrics, Settings tenantId hide
- **Cross-tenant CPF tenantFilter bypass bug fix** (`findByCpfAcrossTenants`) — codified as constitution v2.5.0 Principle 18
- **W35 admin UI shipped feature-flagged OFF** — re-enable when premium tier (Stripe + plan) is wired

## Open questions for Fernando

1. **D1 Story Coach v0.5 — what 5 STAR-mining questions?** Gateway feature for ICP-A; without it, "5+ STAR stories in 14d" cohort metric stays at <10%.
2. **ICP-B outreach kit** — top 20 BR/LATAM scale-ups using Greenhouse/Ashby (BuiltWith sourcing), 1-line cold-email pitch. Without this, W30.3/W30.4/W31 stay invisible.
3. **AI Prompts premium tier launch trigger** — Stripe + plan gate? Or design-partner preview tier? Bloqueador do W35 unflag.
4. **MCP v0.1 distribution** — Smithery first, npm public, or private to design partners?
5. **CPF + captcha as guardrails for non-BR free tier** — passport upload? email-domain reputation? Decision blocks ICP-A US/EU expansion.

## Quick links

- Workspace instructions: `CLAUDE.md`
- Wave queue + smaller polish backlog: `ROADMAP.md`
- Cross-session handoff: `RESUME.md`
- Last session reports: `OVERNIGHT_FINAL_2026-05-06.md`, `SESSION_FINAL_2026-05-06_PM.md`, `SESSION_FINAL_2026-05-06_PM2.md`
- Build: `cd src && bash buildImage.sh X.Y.Z`
- Deploy DEV: `cd src/others/docker && docker compose up -d`
- Smoke: `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts`
