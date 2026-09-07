# Interview Me — Live Resume & AI-Mediated Marketplace

> **Not open source.** This repository is proprietary and source-available. You may read and study
> it to learn; you may not copy, modify, redistribute, deploy, or commercially use it. Full terms in
> the root [`LICENSE`](../LICENSE). · *PT-BR: pode ler pra aprender, não pode copiar nem usar.*

Multi-tenant SaaS that turns a CV into a conversational profile and lets companies post AI-interviewable jobs. Both sides — candidate and recruiter — meet through public, SEO-indexable surfaces and an AI scoring path that reuses the same prompt across self-fit, anonymous-fit, and recruiter-side triage.

PROD: https://apps.fhgomes.com/interviewme-app/  ·  DEV: https://dev-apps.fhgomes.com/interviewme-app/

## What it does

**For candidates** (`/`, `/p/:slug`, `/jobs/:slug`):
- Build a Live Resume that recruiters can chat with via the embedded **Career Assistant** (per-profile RAG over experience, skills, projects).
- Land on any vacancy at `/jobs/:slug` and **interview the role with the Job Fit Copilot** — an AI conversation that produces a `FitScore { overallScore, matchedSkills[], gapSkills[], recommendation }`.
- Either **drop a contact** (anonymous lead with phone / LinkedIn / chat session attached) or **register / sign in** to auto-apply with `?applyTo=:slug`.
- Authenticated candidates get a **one-click "Test fit from my profile"** banner that scores the role against their stored skills + experience without typing.

**For companies** (`/login?audience=company`, `/company/dashboard`, `/company/leads`, `/companies/:slug`):
- Register a company tenant, post jobs (AI-assisted description generation), and own a public company page with multi-country footprint and active job cards.
- Inbox of **inbound leads ranked by AI fit score** with status triage (SUBMITTED → UNDER_REVIEW → SHORTLISTED / REJECTED). Status changes notify the candidate via in-platform notification + email.
- Drawer shows phone, LinkedIn, notes, matched/gap skills, and the **chat transcript** that produced the fit score.
- Reach high-fit candidates directly through the **Recruiter Contact** action on `/p/:slug` (CALL_INVITE / MESSAGE).

**Demo company seeded on every boot:** Sigma Software Group at `/companies/sigma-software-group`
(21-country footprint, 1 active job at `/jobs/senior-fullstack-typescript-sigma`).

On a **fresh local or DEV database** the seed creates `demo@sigma.software` / `SigmaDemo2026!`.
⚠️ **Dev/local only.** Hosted DEV and PROD have this account rotated to a secret password kept
outside the repo; `SigmaSoftwareSeedRunner` skips users that already exist, so the rotation is
not undone on restart. Set `interviewme.seed.sigma.enabled=false` to skip the seed entirely.

## Project structure

```
interview-me-prj/
├── sboot/        Spring Boot bootstrap (Application, configs, Liquibase)
├── backend/      Domain logic — controllers, services, models
├── common/       Shared DTOs (AuthResponse, etc.)
├── billing/      Credits / wallet
├── ai-chat/      Chat session + message + LLM client + RAG
├── exports/      PDF export
├── linkedin/     LinkedIn analyzer + import pipeline
├── frontend/     React + TS + MUI (Vite, served bundled inside the JAR)
├── .specify/     Speckit memory (constitution, project-overview, tech-context)
└── specs/        Feature specifications by ID
```

## Tech stack

| Layer | Choice |
|---|---|
| Backend | Java 21 · Spring Boot 3.4 · Spring Security 6 · Hibernate 6 |
| DB | PostgreSQL 18 + pgvector |
| Graph DB | LadybugDB embedded (MIT, JNI) — see `docs/adr/ADR-001-graph-db-selection.md` |
| Migrations | Liquibase, timestamp-based filenames |
| Multi-tenancy | Hibernate `@Filter` + JWT `tenantId` claim |
| LLM | Claude Sonnet via OpenAI-compat proxy (port 3457) · Ollama for embeddings + RAG routing |
| RAG | Hybrid: BM25 + pgvector + RRF + LLM re-rank (commit `7c76814`) + multi-query / HyDE / Graph RAG (commit `5b1ef52`) |
| Frontend | React 18 · TypeScript · MUI · TanStack Query · i18n (en + pt-BR) |
| Container | Docker — pre-built JAR copied into `eclipse-temurin:21-jre` |

## Running locally

```bash
# 1. Local Postgres + pgvector
cd others/docker && docker compose up -d db

# 2. Backend
./gradlew :sboot:bootRun

# 3. Frontend (separate terminal — Vite proxies /api to :8080)
cd frontend && npm install && npm run dev    # http://localhost:5173
```

Or full bundle:

```bash
./gradlew :sboot:bootJar -x test
java -jar sboot/build/libs/sboot-1.0.0.jar
```

The JAR includes the React bundle as static resources, so the bundle is served from the same Spring Boot process.

## Environment variables

See `.env.example` at the repo root for the contract. **Never commit live values.** All `.env` files are gitignored.

| Var | Notes |
|---|---|
| `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | Postgres |
| `JWT_SECRET` | min 32 chars, rotate to invalidate all tokens |
| `JWT_EXPIRATION_MS` | default 24h |
| `SPRING_PROFILES_ACTIVE` | `dev` or `prod` |
| `AI_DEFAULT_PROVIDER` | `openai` (proxy) / `claude` / `gemini` / `ollama` |
| `OPENAI_BASE_URL` | claude-proxy (default `http://host.docker.internal:3457/v1`) |
| `OPENAI_CHAT_MODEL` | default `claude-sonnet-4` |
| `LADYBUGDB_PATH` | `/app/data/graph.lbug` (PROD) |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | SMTP for application status + recruiter contact emails |
| `NOTIFICATION_EMAIL_ENABLED` | `true` / `false` |
| `NOTIFICATION_BASE_URL` | full URL prepended to in-email links |
| `IM_APP_VERSION` | docker compose pin (e.g. `1.39.0`) — fallback `latest` |
| `interviewme.seed.sigma.enabled` | `true` (default) — disable in environments that don't want the demo |

## Public endpoints (no auth)

```
GET   /api/public/profiles/{slug}                Live Resume + sections
GET   /api/public/jobs/{slug}                    Job posting + companySlug
POST  /api/public/jobs/{slug}/chat               Job Fit Copilot conversation
POST  /api/public/jobs/{slug}/leave-contact      Anonymous lead (creates JobApplication)
GET   /api/public/companies/{slug}               Company hero + active jobs
```

## Authenticated endpoints (sample)

```
POST  /api/auth/register                            (permitAll)
POST  /api/auth/login                               (permitAll)
GET   /api/auth/me                                  (any)
POST  /api/v1/jobs/{slug}/apply                     (any) — auto-apply post-?applyTo
POST  /api/v1/jobs/{slug}/fit-from-profile          (USER) — instant fit from saved profile
POST  /api/v1/recruiter/contact/{slug}              (COMPANY_ADMIN)
GET   /api/v1/leads?status=SUBMITTED                (COMPANY_ADMIN) — inbox
PATCH /api/v1/leads/{id}/status                     (COMPANY_ADMIN) — triage + fires event → email + notif
GET   /api/v1/leads/{id}/chat                       (COMPANY_ADMIN) — chat transcript
GET   /actuator/health                              (any)
```

Multi-tenant isolation: every controller path under `/api/v1/**` checks `app.tenantId == user.tenantId` before returning. Cross-tenant fishing returns 403, not 200.

## Build & deploy

```bash
# Bump version (BOTH must match)
# - gradle.properties      → appVersion=X.Y.Z
# - frontend/package.json  → "version": "X.Y.Z"

# Build image (gradle bundles frontend into the JAR, then docker copies)
bash buildImage.sh X.Y.Z

# Tag latest so docker-compose.yml's default lookup wins
docker tag interview-me:X.Y.Z interview-me:latest

# DEV
cd others/docker && docker compose up -d

# PROD — pin IM_APP_VERSION in .env first to make the version explicit
cd ../.. && sed -i 's/^IM_APP_VERSION=.*/IM_APP_VERSION=X.Y.Z/' .env
docker compose up -d
```

## Liquibase

Timestamp-based filenames, master changelog at `sboot/src/main/resources/db/changelog/db.changelog-master.yaml`. Always include `<rollback>`. Never modify deployed migrations — write a new one. See `.specify/memory/constitution.md` Principle 10 for the full contract.

## Multi-tenancy

JWT carries `tenantId`. Every multi-tenant entity has `tenant_id` and a Hibernate `@Filter(name="tenantFilter")` that gets applied automatically. Public endpoints (`/api/public/**`) explicitly skip the filter and use slug-based resolution instead, with the slug acting as the LGPD consent gate (a profile / job / company is only public when its slug is set).

## Security

- BCrypt 12 for password hashing.
- JWT tokens expire after 24h (configurable via `JWT_EXPIRATION_MS`).
- All `/api/**` requires authentication except whitelisted paths in `SecurityConfig`.
- Rotate any credential the moment it lands in a tracked file. Operational hardening notes live outside the repo (1Password / vault).

## Testing

```bash
./gradlew test                           # all backend + JVM tests
./gradlew :backend:test                  # backend only

# E2E (separate repo: ../interview-me-test-prj)
cd ../interview-me-test-prj
TEST_ENV=dev npx playwright test         # default
TEST_ENV=prod npx playwright test
npm run test:smoke                       # fastest signal
```

## Documentation

- `.specify/memory/constitution.md` — project principles + governance
- `.specify/memory/project-overview.md` — features, architecture, roadmap
- `.specify/memory/tech-context.md` — RAG pipeline, AI integration
- `.specify/memory/liquibase-guidelines.md` — migration contract
- `.specify/memory/version-tracking.md` — semver tracking
- `docs/adr/` — Architecture Decision Records (ADR-001 graph DB, ADR-002 operational hardening)

## License

**Proprietary source-available — © 2026 Fernando Gomes / FG-Tech-Consultant. All rights reserved.**

Not open source. Read and learn: yes. Copy, modify, redistribute, deploy, or use commercially: no.
See the root [`LICENSE`](../LICENSE) — it controls this entire repository and overrides any
`"license"` value found in a `package.json`.
