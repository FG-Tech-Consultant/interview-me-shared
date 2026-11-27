# Project Overview: Live Resume & Career Copilot

**Project Name:** Live Resume & Career Copilot (aka "Interview Me")
**Type:** Career Management SaaS Platform — evolved into AI-mediated talent marketplace
**Last Updated:** 2026-09-25
**Current Version:** v1.92.0 (PROD, 2026-09-25)
**Document Version:** 2.4.0

> **"Interview Me"** – A personal career platform combining live resume, skills graph, AI copilot, and SaaS monetization for developers.

---

## Table of Contents

- [1. What is Live Resume & Career Copilot?](#1-what-is-live-resume--career-copilot)
- [2. Goals and Success Criteria](#2-goals-and-success-criteria)
- [3. Personas](#3-personas)
- [4. Functional Features](#4-functional-features)
- [5. Data Model (High Level)](#5-data-model-high-level)
- [6. Non-Functional Requirements](#6-non-functional-requirements)
- [7. Security, Privacy, and Compliance](#7-security-privacy-and-compliance)
- [8. Pricing and Tiering Model](#8-pricing-and-tiering-model)
- [9. Technical Architecture](#9-technical-architecture)
- [10. Roadmap](#10-roadmap)
- [11. Current Status](#11-current-status)

---

## 1. What is Live Resume & Career Copilot?

Live Resume & Career Copilot (working name: **"Interview Me"**) is a **modern career management platform** that acts as your always-up-to-date professional hub. It combines:

- **Live Resume/Portfolio Site** - A public-facing, always-current representation of your professional profile
- **Structured Skills & Stories Graph** - Answer recruiter questions with concrete examples (scale, traffic, incidents, leadership)
- **AI Career Copilot** providing:
  - Recruiter chat on your profile site
  - LinkedIn inbox reply drafting
  - LinkedIn profile score analysis and optimization suggestions

### Key Differentiators

Unlike traditional resume builders or LinkedIn itself:
- **Always Up-to-Date**: Single source of truth for your career data, automatically reflected everywhere
- **AI-Powered Interactions**: Recruiters can chat with your profile; get instant answers about your experience
- **Privacy-Aware**: Control what's public vs. private; recruiter chat only uses public content
- **Document Generation**: Generate tailored resumes, cover letters, and background presentations on-demand
- **LinkedIn Optimization**: AI-powered profile scoring with actionable improvement suggestions
- **Multi-Tenant SaaS**: Designed for individual use initially, scalable to teams and organizations

---

## 2. Goals and Success Criteria

### Primary Goals (v1 - Personal Use)

1. **Complete Career Representation**: All resume and background presentation content can be maintained in the system without loss of detail
2. **Document Generation**: Generate at least:
   - 1-2 resume formats (Standard, Tech Lead/Architect, Fintech-oriented)
   - 1 background presentation deck
   - 1 cover letter tailored to specific role/location
3. **Recruiter Chat**: Correctly answer typical recruiter questions like:
   - "Do you have experience with X?"
   - "Tell me about a time you handled high scale / big traffic"
   - Questions grounded in your structured stories (STAR format)
4. **LinkedIn Score Analyzer**:
   - Ingest LinkedIn profile (URL or PDF)
   - Assign numeric scores per section (Headline, About, Experience, Education, Skills)
   - Provide at least one concrete improvement suggestion per section

### Secondary Goals (Product/SaaS)

1. **Multi-User Onboarding**: Additional developers can onboard, build profiles, and pay with coins for exports and AI usage
2. **Sustainable Coin Model**: Free tier costs do not exceed paid usage revenue
3. **Horizontal Scalability**: Support growing user base with standard SaaS patterns

---

## 3. Personas

### Owner/Candidate (Primary: You, Later Other Devs)
- **Profile**: Senior engineer / tech leader, often in fintech, with long experience and many projects
- **Needs**: Single place to maintain profile, skills, and case studies; automate recruiter interactions
- **Pain Points**: Manually updating multiple formats (resume, LinkedIn, portfolio site); repetitive recruiter questions

### Recruiter / Hiring Manager
- **Profile**: Needs fast, trustworthy, self-service access to skills, tech stack, scale, and leadership examples
- **Needs**: Ask questions interactively instead of reading long PDFs
- **Pain Points**: Time-consuming resume review; difficulty assessing real-world experience depth

### Platform Admin / Product Owner
- **Profile**: Manages users, coins, usage limits, and LLM providers
- **Needs**: Ensure security, compliance with LinkedIn policies, and cost control
- **Pain Points**: LLM cost overruns; LinkedIn ToS violations; data privacy issues

---

## 4. Functional Features

### 4.1 Account, Auth, and Tenancy

**Authentication:**
- Email/password auth, password reset
- Optional future: SSO (GitHub, Google)

**Multi-tenancy:**
- Soft multi-tenancy from day one:
  - Single database, all tenant-owned entities include `tenant_id`
  - Always filtered by `tenant_id` in backend queries
- User ↔ Tenant relation to support multiple users per tenant in the future

### 4.2 Profile and Timeline

**Profile:**
- Name, headline, short summary, location, relocation/remote preference, languages, links (LinkedIn, GitHub, personal site)
- Career preferences: target roles (e.g., Tech Lead, Architect), domains (Fintech, Payments, Marketplaces), target geos

**Timeline:**
- **Jobs:**
  - Company, role, dates, location, employment type, responsibilities, achievements, metrics (TPS, volume, user counts)
  - Link to multiple projects/stories
- **Education:**
  - Degree, institution, dates, notes, certifications

**Visibility Flags:**
- Each field/section can be marked **public** or **private**
- **Public**: visible on live resume and usable by recruiter chat
- **Private**: visible only to the owner and internal tools; recruiter chat MUST ignore

### 4.3 Skills, Tags, and Stories

**Skills & Tags:**
- Skills catalog with categories: Languages, Frameworks, Cloud, Databases, Messaging, Observability, Methodologies (Scrum, Kanban), Domains (Fintech, Payments, Marketplaces)
- Each `UserSkill`:
  - Years of experience
  - Depth (1–5 scale)
  - Last used date
  - Confidence level
  - Tags (e.g., `#java`, `#spring-boot`, `#kubernetes`, `#high-scale`)

**Experience Projects:**
- "Project/Initiative" entity under a job:
  - Title, context, role, team size, tech stack, architecture type (monolith/microservices), metrics (scale, SLAs), outcomes
  - Linked skills and domains

**Stories (Case Studies):**
- Structured narrative per project using **STAR format** (Situation, Task, Action, Result)
- Each story links to:
  - One `ExperienceProject`
  - One or more `UserSkills`
  - Optional metrics fields for impact
- **Privacy for stories**:
  - Story visibility: public/private
  - Public stories: recruiter chat and public pages can use
  - Private stories: only visible to owner and internal AI assistants

### 4.4 Packages and Shareable Links

**Packages:**
- Owner can define named packages (e.g., "Fintech-Lead-EU", "High-Scale-Backend")
- Each package includes a subset of skills, experiences, and stories (all must be public or package-public)
- Generated **tokenized link** per package (e.g., `/p/{slug}?t={token}`) granting read-only access

**Recruiter Package View:**
- Page showing:
  - Short intro, key skills, selected stories/projects
  - Chatbox constrained to that package's context only

### 4.5 Exports (Resume, Deck, Cover Letter)

**Resume Generator:**
- **Templates:**
  - Standard 1–2 page resume
  - Tech-lead/architect focused resume
  - Fintech/payments-oriented resume
- **Parameters:** Target role, location, seniority, optional language
- **Output:** PDF (and optionally DOCX) generated server-side via templates
- **Coins**: All exports always cost coins

**Background Presentation Export:**
- Generate a deck similar to existing background presentations:
  - Summary slide, skills slide, professional timeline, case studies with metrics, recommendations excerpt
- **Output:** PDF
- **Coins**: Always cost coins

**Cover Letter Generator:**
- **Input:** Target company, role, job description snippet, market (e.g., US, EU, Canada)
- **Output:** Tailored letter grounded in profile, skills, and stories
- **Coins**: Always cost coins

### 4.6 Recruiter Chat on the Live Profile

**Public Profile Page:**
- **Always-free** live webpage acting as your primary online resume and portfolio
- Contains public profile info, public skills, public stories, and possibly a default package

**Recruiter Chatbox:**
- Embedded chat component for recruiters to ask questions like:
  - "Tell me about your biggest high-traffic payments project."
  - "What is your experience with Java 21 and Kubernetes in production?"

**Backend RAG Flow:**
- For each question, retrieve relevant public stories/experiences/skills from database
- Call the configured LLM with retrieved context + question

**Data Constraints:**
- Chat uses **only public content** and/or content in specific package accessed
- Private content is **never included** in recruiter sessions

**Guardrails (as shipped, v1.87.0 → v1.92.0):** `rag-instructions.json` blocks rendered by `ChatService.buildSystemPrompt` — scope + blocked topics + personal data + off-topic copy, `identity`/`refusal_style` (v1.87.0, persona break), FINAL SCOPE CHECK last + few-shot + sandwich `user_turn_reminder` on the last user turn (v1.87.1–2, "onde fica São Paulo"), `beyond_work` only when a BEYOND_WORK block was retrieved (v1.91.0), **EVIDENCE ANCHORING** (Spec 052 V2 — no projections without a named profile item, no artifacts on the candidate's behalf, frame words unlock nothing) and **CANDIDATE REPRESENTATION** (Spec 052 V3 — the assistant presents the candidate; no interview scripts/tests/answer keys/"points of attention"/negative speculation; fit questions still answered with evidence) — both v1.92.0 after PROD session 63 (2026-09-25) where Sonnet 5 *and* Opus 5 produced an evaluation kit against the owner. Every block is a test-mode toggle. Changes are gated by the Spec 052 harness (`docs/ai/guardrail-eval-playbook.md`).

**Coins:**
- Recruiter chat uses **free tier quotas** (limited messages per month)
- Extra usage consumes coins

### 4.7 LinkedIn Inbox Assistant (Draft-Only)

**Scope and Constraints:**
- Align with LinkedIn ToS by avoiding auto-sending or aggressive automation
- **Only generate drafts** to be sent manually by user

**Integration:**
- **Phase 1 (MVP):** User manually pastes messages
- **Phase 2 (Future):** Optional API or extension-based integration (subject to LinkedIn policy)

**Features:**
- Categorize incoming messages (recruiter, agency, founder, spam, etc.)
- Suggest concise replies following pre-configured tone and rules (e.g., relocation, salary range, role fit)
- Allow quick insert of pre-defined stories or links (e.g., to specific packages)

**Guardrails:**
- **Draft-only:** UI clearly indicates "Copy reply" or "Insert into LinkedIn," no automated send
- **Free tier:** Limited number of AI-generated drafts per month; more drafts consume coins

### 4.8 LinkedIn Profile Score Analyzer

**Purpose:**
- Provide AI-powered review of user's LinkedIn profile, producing:
  - Overall score
  - Section-by-section scores (Headline, About, Experience, Education, Skills, etc.)
  - Limited improvement suggestions

**Input Options:**
- **Option 1 (Preferred for ToS safety):** User exports LinkedIn as PDF and uploads
- **Option 2 (Future):** User enters public LinkedIn URL, service fetches content within policy limits

**Output:**
- Overall profile score (0–100)
- Per-section scores (0–100) for:
  - Photo/Banner (optional), Headline, About, Experience, Education, Skills, Recommendations, Other sections
- For each section:
  - Short explanation of current quality (e.g., "About is clear but lacks metrics")
  - **Suggestions list** with small, concrete actions

**Free vs Coins:**
- **Full analysis (scores + brief comments) is free**
- For each section:
  - **1 free suggestion** item (e.g., one concrete rewrite idea or structured bullet list)
  - **Additional suggestions** for the same section require coins (e.g., generate multiple alternative headlines or new "About" drafts)

**Integration with Profile:**
- User can choose to "Apply suggestion" or "Import suggestion" to update fields in this platform's profile (not LinkedIn directly)
- Optionally store last analysis snapshot for tracking improvements over time

### 4.9 Coins, Plans, and Limits

**Coin Wallet:**
- Each user has a coin balance and transaction history (earn, spend, refund)
- Coins used for:
  - Additional recruiter chat usage beyond free tier
  - All exports (resume, deck, cover letters)
  - Extra LinkedIn inbox drafts beyond free tier
  - Extra LinkedIn Score Analyzer suggestions beyond first free suggestion per section

**Free Tier (Always-On):**
- Live public resume page
- Limited recruiter chat per month
- Limited LinkedIn inbox drafts per month
- Unrestricted LinkedIn profile analysis (scores) but only 1 free suggestion per section

**Paid Usage:**
- Coins purchased in packs (future Stripe integration)
- Later: monthly "Pro" tier with larger free quotas and/or auto-refilling coins

---

## 5. Data Model (High Level)

**Key Entities** (names subject to refinement):

| Entity | Purpose |
|--------|---------|
| `Tenant` | Logical tenant (organization or individual account) |
| `User` | Authentication user, belongs to a tenant |
| `Profile` | Personal info, preferences, and links |
| `JobExperience` | Employment history entries |
| `Education` | Education entries |
| `Skill` | Canonical skill definition (name, category, description, tags) |
| `UserSkill` | Relation between user and skill (years, depth, last used, confidence) |
| `ExperienceProject` | Project/initiative under a job |
| `Story` | Structured case study, links to project and skills, has visibility |
| `Package` | Curated set of skills, projects, stories with share token |
| `ExportTemplate` | Metadata for resume/cover/deck templates |
| `ExportHistory` | Records of generated exports (type, params, file location, coins spent) |
| `CoinWallet` & `CoinTransaction` | Balances and movements |
| `ChatSession` & `ChatMessage` | Recruiter chat logs (with tenant and visibility constraints) |
| `LinkedInDraft` | Generated drafts for inbox replies |
| `LinkedInAnalysis` | LinkedIn score analyzer result, per-section scores and suggestions |
| `LLMProviderConfig` | Per-tenant configuration of Gemini / ChatGPT / Claude |

---

## 6. Non-Functional Requirements

### Tech Stack

**Frontend:**
- React 18+ with TypeScript
- Component Library: MUI (Material-UI) or Chakra UI (TBD)
- State Management: React Query for server state, Context API for global state
- Routing: React Router
- Build: Vite or Create React App

**Backend:**
- Spring Boot 3.4.x, Java 21
- Spring Security (JWT auth, RBAC)
- Spring Data JPA (with tenant filtering)
- REST APIs under `/api/v1/*`

**Database:**
- PostgreSQL 18 (primary and only database)
- pgvector extension (for embeddings/RAG)
- Liquibase 4.25.0+ (schema versioning)

**AI/LLM:**
- OpenAI API (ChatGPT)
- Google Gemini API
- Anthropic Claude API
- Backend-controlled prompts and cost tracking

**Infrastructure:**
- Docker (containerized deployment: backend + frontend + PostgreSQL)
- Gradle 8.5+ (build automation)
- Logback + Logstash Encoder (structured JSON logging)
- Spring Boot Actuator (metrics and health checks)

### Performance

- **SaaS baseline**: p95 API latency under ~300–500 ms for core CRUD and chat orchestration (excluding LLM call latency)
- **Asynchronous workflows**: Heavy exports, bulk LinkedIn analysis via background jobs/queues

### Scalability & Isolation

- **Horizontal-scalable** stateless backend services
- **Tenant isolation** at application level using tenant filters and foreign keys
- PostgreSQL in separate container or managed service (AWS RDS, Google Cloud SQL, Azure Database)
- In future, option to migrate high-value tenants to schema/db-per-tenant models

### Observability

- Structured logging, metrics for:
  - LLM calls (count, latency, cost proxy)
  - Export generation (success/failure rates)
  - Coin spends and free tier usage

---

## 7. Security, Privacy, and Compliance

### AuthN & AuthZ

- JWT-based authentication
- RBAC: roles like `OWNER`, `ADMIN`, `RECRUITER_VIEW` (tokenized read-only) respecting least-privilege

### Data Protection

- Secrets and API keys encrypted at rest (environment variables or encrypted DB)
- Clear distinction between public and private content in schema and queries
- Tokenized links for packages use expiring or revocable tokens (JWT)

### LinkedIn Compliance

- **No auto-sending messages**
- Prefer PDF upload for profile analysis to avoid scraping
- If URL-based fetching is added, respect rate limits and ToS; clearly mark as "user-initiated analysis"

---

## 8. Pricing and Tiering Model

### Free Tier (Always)

- Live online resume/profile
- Limited recruiter chat messages/month
- Limited LinkedIn inbox drafts/month
- Unlimited LinkedIn profile scoring, but only 1 free suggestion per section

### Coins

- All exports (resume, deck, cover letters)
- Extra recruiter chat above free limit
- Extra LinkedIn inbox drafts above free limit
- Extra LinkedIn profile suggestions per section beyond first
- **Future:** "Pro" subscription bundling coins and higher limits

---

## 9. Technical Architecture

### 9.1 High-Level Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                  User's Browser (React SPA)                  │
│              (TypeScript, React Query, MUI/Chakra)          │
└───────────────────────┬─────────────────────────────────────┘
                        │ HTTP/REST API (JSON)
                        │
┌───────────────────────▼─────────────────────────────────────┐
│               Spring Boot Backend (Java 21)                  │
│  ┌──────────────────────────────────────────────────────┐  │
│  │  REST Controllers (/api/v1/*)                        │  │
│  │  - AuthController, ProfileController,               │  │
│  │    SkillsController, ChatController, etc.           │  │
│  └────────────────────┬─────────────────────────────────┘  │
│                       │                                      │
│  ┌────────────────────▼─────────────────────────────────┐  │
│  │  Business Logic Services                              │  │
│  │  - ProfileService (career data CRUD)                 │  │
│  │  - RecruiterChatService (RAG + LLM)                  │  │
│  │  - ExportService (resume/deck generation)            │  │
│  │  - LinkedInAnalysisService (profile scoring)         │  │
│  │  - BillingService (coins, transactions)             │  │
│  └────────────────────┬─────────────────────────────────┘  │
│                       │                                      │
│  ┌────────────────────▼─────────────────────────────────┐  │
│  │  LLM Integration Layer                                │  │
│  │  - LlmClient (Gemini, ChatGPT, Claude)               │  │
│  │  - PromptTemplateService                             │  │
│  │  - RAG Pipeline (pgvector retrieval)                 │  │
│  └────────────────────┬─────────────────────────────────┘  │
│                       │                                      │
│  ┌────────────────────▼─────────────────────────────────┐  │
│  │  Data Access Layer (Spring Data JPA)                 │  │
│  │  - Repositories (Tenant-filtered)                    │  │
│  │  - PostgreSQL + pgvector                             │  │
│  └──────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
```

**Three-Layer Architecture:**
1. **Controllers** - Handle HTTP requests, validate input, return responses
2. **Business Logic Services** - Orchestrate workflows, implement domain logic, call LLM
3. **Data Access Layer** - Repositories, tenant-filtered queries, database interaction

**Deployment Architecture:**
- Backend container (stateless Spring Boot app)
- Frontend container (Nginx serving React static assets)
- PostgreSQL container or managed service (separate from app containers)
- Cloud storage for exports (S3/GCS) or local volume in development

### 9.2 Backend Package Structure

Use a modular package structure inside a single Spring Boot app:

```
com.yourapp.config       – security config, tenant filter, CORS, LLM provider config
com.yourapp.auth         – user registration, login, JWT issuing/validation
com.yourapp.tenancy      – Tenant entity, tenant resolver (from JWT), multi-tenant filter
com.yourapp.profile      – profile, jobs, education
com.yourapp.skills       – skills catalog, user skills, tagging
com.yourapp.experience   – projects and stories
com.yourapp.packages     – packages and tokenized share links
com.yourapp.exports      – resume/deck/cover letter generation
com.yourapp.ai           – LLM client abstraction, prompts, RAG pipeline
com.yourapp.chat         – recruiter chat sessions/messages
com.yourapp.linkedin     – inbox assistant + profile analyzer
com.yourapp.billing      – coins, transactions, usage limits
```

**Within each domain package, follow layered architecture:**
- `controller` (REST endpoints)
- `service` (business logic)
- `repository` (Spring Data JPA repositories)
- `model` or `entity` (JPA entities)
- `dto` + mappers (if you prefer DTOs over exposing entities)

### 9.3 AI Integration Pattern

**Interface:**
```java
public interface LlmClient {
    LlmResponse complete(LlmRequest request);
}
```

**Implementations:**
- `OpenAiLlmClient`
- `GeminiLlmClient`
- `ClaudeLlmClient`

**LlmRouterService** picks provider/model based on:
- Action type (resume, recruiter chat, LinkedIn analysis)
- Tenant settings in `LLMProviderConfig`

**Prompt templates and RAG pipelines live in dedicated services:**
- `RecruiterChatService` – builds prompt, does RAG, calls `LlmClient`
- `ExportPromptService` – prompts for resume/cover/presentation
- `LinkedInAnalysisService` – parses LinkedIn content and prompts for scoring + suggestions

---

## 10. Roadmap

### Phase 1: MVP (Personal Use - v1.0)
- [ ] Auth & tenant setup (email/password, JWT)
- [ ] Profile CRUD (timeline, jobs, education)
- [ ] Skills catalog & user skills management
- [ ] Stories (STAR format) creation & editing
- [ ] Public/private visibility controls
- [ ] Live public profile page (always-free)
- [ ] Recruiter chat (RAG + LLM, free tier)
- [ ] Resume export (1 template, PDF)
- [ ] LinkedIn Profile Score Analyzer (upload PDF, scores + 1 free suggestion per section)
- [ ] Coin wallet (balance tracking, no payment yet)

### Phase 2: Enhanced Features (v1.5)
- [ ] Background presentation export
- [ ] Cover letter generator
- [ ] LinkedIn Inbox Assistant (draft-only)
- [ ] Packages (curated content with tokenized links)
- [ ] Multiple resume templates
- [ ] Stripe integration for coin purchases

### Phase 3: SaaS Scale (v2.0+)
- [ ] Multi-user per tenant (organizations)
- [ ] Horizontal scaling (Docker orchestration, load balancing)
- [ ] Advanced analytics (profile views, chat engagement)
- [ ] Webhooks for export completion
- [ ] Public API for integrations

---

## 11. Current Status

**Version:** v1.89.0 (PROD, deployed 2026-08-18)

**Latest ship — Spec 049 LLM Telemetry & Cost Analytics (v1.89.0, 2026-08-18, PROD):** turns `llm_usage_event` from a token counter into a full cost + conversation ledger, and ships the admin dashboard on it. Previously neither source could answer the questions that matter: the ledger had every call but no USD cost and no conversation correlation, while `rag_audit` had cost for public-profile chat only — so "what does one interview cost", "how many questions does it have", "what does one question cost" were unanswerable. Adds to the ledger: `chat_session_id` / `session_kind` / `turn_index` plus `est_input_cost` / `est_output_cost` / `est_total_cost` / `pricing_model` / `priced`, cost **snapshotted at write time** so historical audits don't shift when list prices change. Correlation flows through `LlmUsageContext`, a turn-scoped thread-local (same pattern as `FakeLlmHolder`) opened around the WHOLE turn in `ChatService` / `JobFitChatService` / `ApplicationChatService`, so RAG side-calls (HyDE, rerank) are billed to the question that caused them. Framework call: adopt the **OpenTelemetry GenAI semantic conventions** for meter naming + **Micrometer** (`gen_ai.client.token.usage` / `.operation.duration` / `.cost.usd`), keep **Postgres** as the analytical store — Langfuse/Helicone/OpenLLMetry were rejected (new infra, and they assume a provider SDK they can wrap, which our proxy+router doesn't expose). Read side is all SQL: `LlmTelemetryRepository` (CTE + `percentile_cont`) behind `GET /api/admin/telemetry/llm/{overview,conversations,conversations/{id},conversations.csv}` + `POST /backfill-costs`; per-question figures are weighted means (Σ/Σ), not averaged per-session ratios. Admin UI at `/admin/telemetry` (recharts): KPI tiles, daily token/cost charts, cost-by-kind, per-conversation distribution (avg/median/p95/min/max), most & least expensive conversations, breakdown tables, per-turn drill-down, CSV export, en + pt-BR. Two correctness fixes surfaced during verification: `platform-tenant-id` defaults to **999999** (the "Admin" tenant) — NOT 1, which is a real customer that would have gained cross-tenant visibility; and pricing map keys containing a dot must be `"[...]"`-quoted, since Spring relaxed binding treats `.` as a nesting separator (this also repaired the pre-existing, silently-broken `gemini-2.0-flash` entry). PROD backfill priced 317/317 historical rows ($1.44 est.). See `specs/049-llm-telemetry-cost-analytics/`.

**Previous ship — Spec 048 LLM Routing Resilience + Credit-Quota Incident UX (v1.88.0, 2026-08-13, PROD):** born from the SouJava-presentation incident (visitor spike exhausted the fhgomes free tier with wallet at 0 → visitors hit opaque quota errors). Ships: configurable provider routing (`AI_ROUTING_*`) with single-pass failover openai(claude-proxy) ⇄ codex-proxy(:3458, OAuth) and optional weighted load balancing; generic `ai.extra-providers` for API-token providers (any OpenAI-compat endpoint via env, zero code — Claude/Gemini direct APIs activate via their keys); HTTP timeouts on all LLM/embedding clients (dead endpoints used to hang threads); admin email alerts on provider failures (quota/auth immediate, others thresholded, cooldowns) + credits-exhausted alerts to admin AND profile owner; typed SSE error codes replacing "stream failed"; visitor incident message + inline leave-contact form (`POST /api/public/chat/{slug}/contact-request`); `billing.unlimited-tenants` (tenant 1 = fhgomes unlimited in PROD). Failover validated live on DEV (dead primary → codex answered a real message in 6.3s). See `specs/048-llm-routing-resilience/`.

**Hotfix — v1.88.1 (2026-08-13, PROD):** moved the default RAG reranker off local Ollama and onto the Claude proxy (`AI_RAG_RERANK_PROVIDER=openai`) after a live visitor chat spent 101.654s in CPU-bound `qwen2.5:3b` rerank and hit nginx 499. Default chat model is now `claude-sonnet-5`, and routing candidates default to one provider (`AI_ROUTING_PROVIDERS=openai`) so load balancing/failover remain prepared but inactive until env enables them. Also normalizes impossible OpenAI-compatible usage telemetry from the Claude proxy (`prompt_tokens=2` on large prompts) before persisting `llm_usage_event` / RAG audit metrics.

**Latest ship — spec 042 RAG Strategy Selector (v1.76.0, 2026-07-18, DEV pending):** per-message RAG pipeline selection on the public profile chat for live demos/talks — `?test_mode=true` reveals a strategy `Select` (SIMPLE / HYBRID / HYBRID_RERANK / HYBRID_GRAPH_RERANK / ADVANCED_FULL) wired through `ChatRequest.ragStrategy` → `RagService.retrieveWithStrategy`; responses echo content-free telemetry (`ragDebug`: strategy, retrievalMs, contextChars) rendered under each assistant bubble. Default path (no param) byte-identical to before. Plus `BasicHybridRerankRagService` — a linear didactic hybrid+RRF+re-rank reference class (unit-tested, not pipeline-wired) for conference slides.

**Spec 039 Legal & Consent Compliance (v1.66.0, 2026-07-02):** versioned Terms of Use + Privacy Policy pages (EN + pt-BR, multi-LLM + integrations disclosure), mandatory acceptance on candidate AND company registration (UI checkbox + API @AssertTrue gate), implied-consent notice on anonymous profile/job-fit chats, append-only `consent_record` audit table (terms version, IP via XFF, user agent, locale, subject ids, JSONB metadata), and self-service "Forget me" deletion (`/legal/forget-me`) covering anon chat sessions, leads, visitor records and page visits, with anonymized consent proof retained (LGPD art. 18).

The product has matured well beyond the initial Live Resume planning doc into a working two-sided AI-mediated talent marketplace **with programmatic access**. Both candidate-side and company-side surfaces are public, SEO-indexable, and instrumented with stable `data-testid` for analytics + E2E. Wave 21 (2026-05-06) opened the Public API + OAuth2 layer that unlocks ATS integrations, custom dashboards, MCP, and SDK distribution. Wave 22 (same-day, 2026-05-06) hardened the OAuth2 signing layer — DB-persisted RSA keys with AES-256-GCM envelope, quarterly rotation, JWKS endpoint — so tokens survive restarts and integrations can auto-discover signing keys.

### 2026-05-06 push — full-day ship log (v1.41.0 → v1.57.0)

A 24h sprint shipped 16 minor/patch releases stacked on top of Wave 22. PROD floor is now **v1.57.0**.

- **W24** BYOK LLM (4 providers, AES-GCM at rest) — `v1.42.0`
- **W25** Authorization Code + PKCE + consent UI + MCP server v0.1 — `v1.43.1`
- **W26** Sign in with Google (OAuth2 RP) — `v1.44.0`
- **W27** Tenant branding + custom agent name + profanity filter — `v1.45.0`
- **W29** Tech debt cleanup (25 → 0 failing tests; slug per-company unique) — `v1.45.0`
- **W30** URL hierarchy + slug editing + GeoNames seed (33k cities) — `v1.46.0`
- **W30.1** auto-slug + LocationAttribution + Custom Branding rename + notistack infra — `v1.46.1`
- **W30.2** Branding preview standalone tab with 3 mocks — `v1.46.2`
- **W30.3** Brand color deep-render — `BrandedThemeProvider`, body tint, section borderLeft (commit `8cfe06e`) — `v1.47.0`
- **W30.4** Customize Branding dialog — full-screen 90vw×90vh, form left + 3 preview tabs right + JobFitCTA brand-aware — `v1.48.1`
- **W31** Job creation wizard frontend — `/admin/jobs/wizard` — `v1.49.0`
- **W28 Phase 1** OAuth2 audit log + 90d retention + `GET /audit` with `audit:read` scope — `v1.50.0`
- **W35 backend** Tenant-editable AI prompts — `AiPromptResolverService` + table + 6 default slots — `v1.50.0`
- **W36** LinkedIn post draft generator — dialog from job list, 2 coins/draft, refund-on-failure — `v1.51.0`
- **W32 P2** Reverse Fit transparency — public TransparencyPanel + live admin meter + `minTransparency` filter — `v1.50.0`
- **W33 P2-3** Hiring Manager Profile — admin + public + JobPosting linkage + 6 e2e — `v1.52.0`
- **W35 admin UI** `/admin/ai-prompts` — sidebar of 6 slots + override editor (4096 max) — `v1.53.0`/`v1.53.1` — **shipped feature-flagged OFF** (`VITE_FEATURE_AI_PROMPTS_OVERRIDE` + `INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED`); re-enable when premium tier ships
- **Security hotfix** v1.53.2 — RequireAdmin role-gate on `/admin/*` SPA routes + Turnstile disabled-by-default (Turnstile WIP had leaked) — `v1.53.2` (commit `4b4de31`)
- **PM-feedback batch 1** (commit `bc61cf4`, `v1.54.0`) — UX defaults + relabel + skills taxonomy + share-default:
  - PM #1: LinkedIn + Export language defaults to tenant locale
  - PM #2: candidate signup label "Your full name" (was "Organization Name")
  - PM #3: curated-skills-taxonomy Autocomplete on resume tag editor + "Only my skills" filter
  - PM #4: leave-contact share-conversation default flipped to TRUE
- **PM-feedback batch 2** (commit `93145d8`, `v1.56.0`) — 10 merges:
  - PM #5 Gap A: CPF Profile read-only + tri-state validation badge + Google OAuth post-signup CPF capture gate
  - PM #6: Cloudflare Turnstile bot gate on `/api/auth/register` (disabled by default)
  - PM #7 Layers 2+3: anti-bot chat — Bucket4j rate-limit + per-session token cap (`08e2bd4`)
  - PM Gap B: tenant-locale on AI text-gen flows (job/fit/application)
  - Issue B: inline-create hiring manager from picker on jobs form
  - Issue C: JobMock preview beef-up — mirrors PublicJobPage (`983c158`)
  - Issue D: WCAG contrast override checkbox on branding
  - W35 premium feature flag — AI Prompts admin gated off by default
  - Sidebar role-filter for admin items (UX leak fix)
  - Settings page hides raw `tenant_id` from end-user account view
- **W30.5 / W31.x** (commit `b3c095a`, `v1.57.0`) — bundle:
  - Per-job engagement metrics — visits / interviews / applications (`6c94c2d`)
  - JobsList: drop Skills column + Status / WorkModel / Level quick-filter chips (`9d1d635`)
  - JobMock fidelity: 2nd description paragraph + Required-skills chips (`25e7393`)
  - **CPF cross-tenant uniqueness bug fix** — `findByCpfAcrossTenants` nativeQuery bypasses Hibernate `tenantFilter` (uniqueness is global, not tenant-scoped) (`8d9fa59`)
  - Test fixes: split sidebar AI-Prompts assertion
- **Migration hotfix** `v1.56.1` (commit `cf409ac`) — added `<preConditions onFail="MARK_RAN">` on locale migration after column-already-existed conflict in profile from `20260228011640`. Surfaces a discipline gap addressed in constitution v2.5.0.

### Open follow-up (next session)

- **PM #7 Layers 1+4+5** — anti-bot chat: Layer 1 (Turnstile pre-chat) + Layer 4 (LLM cost cap per IP/24h) + Layer 5 (honeypot + audit log)
- **AI Prompts premium-tier launch** — flip `VITE_FEATURE_AI_PROMPTS_OVERRIDE=true` once Stripe + tier gate is wired
- **MCP EP-3** `score_candidate_for_job` endpoint + EP-4/EP-6 (deferred from W21)
- **W32 v1** internal benchmark feed (data ingestion before LLM fallback)
- **Story Coach v0.5** — gateway feature for ICP-A (5 STAR-mining questions, conversational)
- **Two-way messaging Conversation model** — replace `mailto:` bridge for `RECRUITER_CONTACT`
- **Bulk lead actions** + logo file upload (today only URL is editable)
- **GA4 / Meta Pixel** wrapper on Wave 0–10 surfaces (data-testid already stable)

### Shipped marketplace surfaces (Wave 0–10, sessions of 2026-04 → 2026-05)

**Wave 0 — Dual landing (`v1.28.0`)**
Root `/` is now a marketing-grade two-card split (Profissional / Empresa) instead of a cold redirect to `/login`.

**Wave 1 — Public job + Apply CTA + Fit % (`v1.29.0`)**
`/jobs/:slug` page wires the existing `PublicJobFitController` to a real frontend. JobFit chat returns a `FitScore { overallScore, matchedSkills, gapSkills, recommendation }` that displays inline. Apply CTA always visible (per owner direction).

**Wave 2 — Recruiter contact on `/p/:slug` (`v1.30.0`)**
COMPANY_ADMIN-only card: `MESSAGE` or `CALL_INVITE` → creates `RECRUITER_CONTACT` notification in candidate's tenant + email. Slug presence on profile is the LGPD consent gate (no separate `searchable_by_recruiters` flag — explicitly rejected).

**Wave 3 — Auto-apply + login dual + inbox reply + `AuthResponse.role` (`v1.31.0`)**
`/login` toggle Profissional/Empresa, post-success role-based dashboard routing, `?applyTo=:slug` consumed post-auth to call `POST /api/v1/jobs/{slug}/apply` (idempotent dedup on email). Inbox reply for `RECRUITER_CONTACT` via mailto: (regex extract from title). Soft-auth probe pattern (separate axios, no 401-redirect) introduced.

**Sigma seed (`v1.32.0`)**
Idempotent boot-time seed of `Sigma Software Group` company + `senior-fullstack-typescript-sigma` job. Default `demo@sigma.software` / `SigmaDemo2026!` (`COMPANY_ADMIN`) — applies to a fresh DB only; hosted DEV/PROD rotated out-of-band (see `.secrets`). New `company.countries jsonb` column for multi-country footprint.

**Wave 4 — `/companies/:slug` + cross-link (`v1.33.0`)**
Public company page mirrors `/p/:slug` shape: hero, About, Where they operate, Open positions. JobPostingDto extended with `companySlug` + `companyName` for cross-link from `/jobs/:slug` → `/companies/:slug`.

**Wave 5 — Form polish + structured description + login bug (`v1.34.0`)**
`CompanyProfilePage` gets multi-select Autocomplete for countries + logo URL preview. Sigma seed gets stable Clearbit logo + structured description (`## Intro / ## Customer / ## Project / ## Responsibilities` rendered as titled sections via `parseSections()`). Login interceptor whitelist for `/auth/login` so 400/401 errors don't full-page-reload (was wiping the error Alert).

**Wave 6 — JobFit Copilot CTA + leave-contact lead pipeline (`v1.35.0`)**
`AboutJobAssistant` + `JobFitCTA` + `JobFitChatWidget` (floating panel mirror of candidate-side `ChatWidget`). New `POST /api/public/jobs/{slug}/leave-contact` creates anonymous `JobApplication` with `chat_session_token` + `fit_score` + onboardingData jsonb (phone, linkedin, otherLinks, notes).

**Wave 7 — `/company/leads` inbox + sidebar role-aware (`v1.36.0`)**
`GET /api/v1/leads` (COMPANY_ADMIN, sorted by fitScore desc). Lead cards with status filter chips, fit-color border. Drawer with full contact channels + matched/gap skills. Sidebar nav now branches on `currentUser.role`.

**Wave 8 — Status mutation + chat transcript drawer (`v1.37.0`)**
`PATCH /api/v1/leads/{id}/status` (multi-tenant gated, returns 403 cross-tenant). `GET /api/v1/leads/{id}/chat` returns SYSTEM-filtered transcript for the chat session that produced the score. Status select inline in drawer.

**Wave 9 — Test fit from profile + register parity + login validation (`v1.38.0`)**
`POST /api/v1/jobs/{slug}/fit-from-profile` (auth USER) reads Profile + UserSkills + recent JobExperience, synthesizes candidate context, feeds to JobFitChatService.chat() — same scoring path as anonymous chat. Banner on PublicJobPage auth-aware. Login + Register pages get trim() on submit, field-level error mapping, language selector parity.

**Wave 10 — Status change → candidate notification (`v1.39.0`)**
`LeadsService.updateStatus` publishes `ApplicationStatusChangedEvent`. `ApplicationNotificationListener` (existed since int-007 but had no publisher) creates in-platform `APPLICATION_STATUS_CHANGED` notification + sends email. `saveAndFlush` to surface real `updatedAt` in response.

**Wave 11 — i18n parity company register (`v1.39.1`)**
Pt-BR was a no-op on the company register page; whole page i18nified, en + pt-BR keys restored.

**Wave 21 — OAuth2 + Public API + MCP scaffold (`v1.40.0`)**
Programmatic access layer landed. Two-chain `SecurityFilterChain` isolation: `/api/public/v1/**` + `/oauth2/**` + `/.well-known/**` ride a dedicated resource-server chain (RS256 JWT, scope authority), while `/api/v1/**` stays on the legacy first-party HMAC chain. Cross-chain tokens are rejected with 401 (`AuthenticationEntryPoint`).

OAuth2: `client_credentials` grant (no PKCE yet — Phase 4). Tokens carry `tenant_id`, `client_id`, `scope` claims. RFC 6749-conformant snake_case responses. Errors as RFC 7807 `application/problem+json`.

Public API endpoints: `GET /companies/{slug}` (permitAll), full jobs CRUD, applications list + status patch, `profile/me` (user-delegated only — `client_credentials` is rejected with explicit hint), `candidates/search` (MASKED projection: id, headline, skills, seniority, locationCountry, matchScore — no PII), `candidates/{id}` (PII via `CoinWalletService.spend(CONTACT_REVEAL)` debit).

Multi-tenant defense in depth on every public endpoint: `@PreAuthorize SCOPE_xxx` AND service-layer `resource.tenantId == principal.tenantId()` check. Cross-tenant returns 403 (never 404). Token's `tenant_id` claim is the only source of truth.

Liquibase: `20260503090715-public-api-oauth2-foundation.xml` (`oauth2_registered_client` + collateral, `users.searchable_by_recruiters` LGPD opt-in). Frontend `/api-clients` admin page (create/list/revoke; secret shown once). i18n `oauth2.json` en + pt-BR. Scope dropdown filtered by user role.

Pre-existing tech debt cleanup in this wave: 5 legacy public controllers (`PublicCompanyController`, `PublicJobFitController`, `PublicProfileController`, `PublicChatController`, `PublicApplicationController`) had controller-level `@Transactional` + `try/catch RuntimeException` triggering `UnexpectedRollbackException` on the catch path (silent 500). Removed. Service-layer transaction boundary preserved.

Bonus catch in this wave: tenant_id JWT claim was implicitly cast `Long tenantId = jwt.getClaim("tenant_id")` — Nimbus deserializes small longs as `Integer` so any `tenant_id < Integer.MAX_VALUE` would `ClassCastException`. Now coerced via `Number/String → Long` in `OAuth2Principal` and `OAuth2TenantContextFilter`.

MCP scaffold lives at sibling repo `interview-me-mcp-prj/` (`@modelcontextprotocol/sdk`, TypeScript, env-token bootstrap). Awaits Phase 4 PKCE for user-delegated. Not yet `git init`'d (will land in monorepo migration — see `docs/MONOREPO_MIGRATION_PLAN.md`).

Companion test suite: `interview-me-test-prj/src/tests/oauth/` — 31 tests (oauth-token RFC 6749, surface chain isolation, tenant isolation, PII/wallet gate, profile/me grant-type, `/api-clients` UI POM). Run: `npm run test:oauth`. Against DEV: 21 passed / 0 failed / 10 skipped (skipped = tenant-isolation seed fixtures + Phase 4 PKCE deferred).

**Wave 22 — JWK persistence + rotation (`v1.41.0`)**
Implements ADR-003. Replaces the in-memory RSA signing key with DB-persisted keys (`oauth2_signing_key` table) envelope-encrypted at rest with AES-256-GCM (master key from `OAUTH2_JWK_MASTER_KEY_B64` env var, distinct per env). `JwkRotationScheduler` rotates quarterly (cron 03:00 UTC) with 14-day `PREVIOUS` overlap. `DatabaseJwkSource` refreshes the in-process JWKSet every 5 minutes. New endpoints: `GET /.well-known/jwks.json` (public, `Cache-Control: max-age=300`) for verifier auto-discovery, `POST /api/admin/oauth2/keys/rotate` for manual emergency rotation. Integration test covers restart-survival, overlap window, AES-GCM AAD binding (kid bytes), and wrong-master-key failure. Verified end-to-end: `kid` survives container restart on DEV (`v1-20260506-024827f6` before == after restart). Pre-existing `:backend:compileTestJava` debt blocks running the new integration test in CI — to address separately.

### Active follow-up backlog

**Chat guardrails follow-up (2026-09-25, after v1.92.0):**
- Public `POST /api/public/chat/{slug}/messages` forwards `debug` / `disabledGuardrails` / `experimentalGuardrail` / `ragStrategy` to `ChatService` without any gate (only `/messages/stream` checks). An anonymous visitor can disable guardrails by JSON. Parked by the owner — needs a decision (strip test-mode fields on the public path unless an operator credential is present).
- Spec 052 codex axis never ran to completion (quota) — PROD still fails over to codex; `run.py run --provider codex --variant V3_CANDIDATE_REPRESENTATION`.
- `run.py` is single-turn; the session-63 attack was a 5-turn escalation. Add a session mode (today: `evaluation-kit-replay-2026-09-25/dev_replay.py`).
- claude-proxy has no concurrency limit and ignores `max_tokens`; the Max-plan rate limit turns overflow into errors. Consider a queue in front of :3456 before high-traffic events. Observability now exists (`[req]` log, `/stats`, `proxy-watch.sh`).
- The proxy's `MODEL_MAP` patch (Claude 5 ids, default `sonnet`) lives outside the repo (`/usr/lib/node_modules/claude-max-api-proxy`); a package update silently restores default `opus`. Either vendor the proxy or pin the ids in an app-side check.

**Wave 23+ (post-22)** — see `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md`:
- Phase 3: Full Spring Authorization Server (replace custom token endpoint)
- Phase 4: Authorization Code + PKCE + consent UI (unblocks MCP user-delegated)
- Phase 5: Device Code flow (RFC 8628, headless CLI/dev container)
- Phase 6: API audit log + rate limiting (bucket4j; tenant + token + IP)
- Phase 7: Public API contract polish (springdoc, RFC 7807, pagination standard)
- Phase 8: SDK generation (TypeScript first, then Python/Java)
- Phase 9: MCP server v0.1 completion (PKCE login, OS keyring, 10 tools, 3 resources, 3 prompts, Smithery publish)
- Phase 10: broaden E2E as each capability lands

**Marketplace polish backlog (smaller wins, no spec yet):**
- GA4 / Meta Pixel snippet — every Wave 0–10 surface ships with stable `data-testid`, just needs the wrapper.
- Two-way messaging for `RECRUITER_CONTACT` (replaces mailto: bridge with in-platform Conversation model).
- Bulk lead actions (multi-select shortlist / reject).
- Logo file upload (today only URL is editable).
- Company `countries` form polish on `/company/profile` with country picker — partial (added Autocomplete, not yet wired to country flag emoji / iso code).
- Repackage / drop unused `frontend/src/components/public-job/JobFitChat.tsx` (superseded by JobFitChatWidget).
- Tenant isolation seed fixtures so 7 currently-skipped E2E tests in `oauth/public-api-tenant-isolation.api.spec.ts` go green.

**Wave 30.3 — Brand color deep-render (specced inline; no separate spec yet):**

Wave 30.2 applied brandColor only to the top of `/jobs/:companySlug/:jobSlug` (Paper hero borderTop + company link icon/text + logo + tagline + heroImage banner). User feedback: the rest of the page body, the apply CTA button, and section headers stay plain. Wave 30.3 should:

- Apply tinted background to the page body (subtle wash of brandColor, e.g. `lighten(brandColor, 0.95)` for a near-white tint that's still recognizably "owned" by the company)
- Make the **Apply** button use brandColor as its background (with WCAG-compliant text color flip — white text if brandColor is dark, dark text if light) instead of the generic MUI primary
- Tint section headings (Description, Requirements, Benefits, etc.) with a subtle brandColor accent (left border or underline)
- Apply the same treatment to `/companies/:slug` page
- For pages WITHOUT brand color set (legacy / unconfigured tenants), gracefully fall back to current MUI primary
- Reuse Wave 27 `wcagContrast.ts` to compute foreground color for tinted buttons
- Add `BrandedThemeProvider` component that wraps the public job/company pages with a derived MUI theme using brandColor as palette.primary — single point of customization

**Wave 30.4 — Branding customization workspace dialog (replaces Wave 30.2 separate-tab approach):**

User feedback: the Wave 30.2 "Open preview in a new tab" button is wrong UX. They want a single **"Customize Branding"** button on `CompanyProfilePage.tsx` that opens a dialog/window combining form + live preview side by side, with the 3 previews organized as TABS (company / job / chat) inside the dialog. Editing happens in-dialog; saves persist via existing PUT /api/v1/company/profile.

Spec for Wave 30.4:

- Replace "Open preview in new tab" button on CompanyProfilePage with **"Customize Branding"** primary CTA on the Custom Branding section
- Click opens a full-screen MUI Dialog (or large modal, ~90vw × 90vh) titled "Customize Branding"
- Layout: **left half** = form fields (brand color picker, hero image URL, tagline, agent name, logo URL); **right half** = preview area
- Right half has **3 tabs**: "Company page" | "Job posting" | "Chat widget" — each renders the corresponding mock that updates in real-time as the user edits the form (via react-hook-form `watch` + memoized preview components)
- Save button at footer applies via PUT /api/v1/company/profile (reuses existing toast.success on success)
- Cancel button closes without persisting
- Keep `CompanyBrandingPreviewPage.tsx` (Wave 30.2 standalone-tab page) as a secondary entry — accessible via a smaller "Open preview in new tab" link inside the dialog for users who want the larger surface or to share with stakeholders
- Reuse the 3 mock components from CompanyBrandingPreviewPage (extract to shared `src/frontend/src/components/company/preview/{CompanyMock,JobMock,ChatMock}.tsx`)
- BroadcastChannel sync (Wave 30.2 infra) preserved — still works when standalone tab is open in parallel
- i18n: `company.branding.customizeButton`, `company.branding.dialogTitle`, `company.branding.tabs.{company,job,chat}`, `company.branding.openInNewTab`, `company.branding.cancel`, `company.branding.save` in en + pt-BR
- Build on top of Wave 30.3 `BrandedThemeProvider` so the preview mocks render with the brandColor-derived theme automatically

**Wave 33.1 — Toast page-by-page migration (was Wave 33 page tasks):**

Wave 30.1 shipped notistack infrastructure + useToast hook + migrated only CompanyProfilePage. The `<Alert>` audit from spec 025 enumerated 25-30 surfaces to migrate. Pick up this work and migrate the remaining surfaces in priority order: SettingsPage (BYOK + Linked Identities save), JobPostingFormPage (publish + slug change), Login/Register (auth feedback), then long tail. ApiClientsPage stays as Alert (one-time secret reveal — explicit non-migration).

**Infra / repo:**
- Monorepo migration (`docs/MONOREPO_MIGRATION_PLAN.md`) — merge `interview-me-prj` + `interview-me-test-prj` + `interview-me-mcp-prj` into a single repo with `src/`, `e2e/`, `mcp/` folders. Pure folders + `git filter-repo --to-subdirectory-filter` for history preservation. ~80min execution. Not yet executed.

---

## Key Constraints

From `constitution.md` (v2.0.1):

1. **Simplicity First**: React SPA + Spring Boot REST API; standard patterns
2. **Containerization**: Docker-first design with PostgreSQL in separate container
3. **Modern Java**: Use Java 21 features (virtual threads, records)
4. **Multi-Tenant Architecture**: Soft multi-tenancy with tenant filtering
5. **AI Integration**: Backend-controlled LLM with cost tracking
6. **Security**: JWT auth, BCrypt passwords, public/private content separation
7. **Database Evolution**: Liquibase timestamp-based migrations, PostgreSQL only
8. **LinkedIn Compliance**: Draft-only, user-initiated, ToS-compliant
9. **Modularity**: Backend services max 500 lines, React components max 300 lines
10. **Observability**: Structured logging, metrics, Actuator endpoints

---

## How to Find Information

- **Project Goals & Architecture**: This file (`.specify/memory/project-overview.md`) or `./project-overview.md`
- **Constitutional Principles**: `.specify/memory/constitution.md` (v2.1.0)
- **Technology Stack**: `.specify/memory/tech-context.md` (v1.0.2)
- **Version History**: `.specify/memory/version-tracking.md` (v1.0.0)
- **Liquibase Guidelines**: `.specify/memory/liquibase-guidelines.md` (v1.0.2)
- **Feature Specs**: `specs/` directory (to be created)
- **User Documentation**: `README.md` (to be created)

---

## Related Projects

- **E2E Test Project:** [`interview-me-test-prj`](https://github.com/FG-Tech-Consultant/interview-me-test-prj)
  - Sibling directory: `../interview-me-test-prj/`
  - End-to-end tests using Playwright (TypeScript)
  - Targets `http://localhost:8080` (this project's running instance)
  - Test suites: smoke, auth, dashboard, profile, skills, billing, exports, navigation, public-profile

## External References

**Confluence Documentation:**
- Project Space: https://techfernandogomes.atlassian.net/wiki/spaces/INTME/overview?homepageId=310149424

---

**Document Version:** 2.4.0
**Last Updated:** 2026-09-25

**Changelog:**
- v2.4.0 (2026-09-25): Current version v1.92.0. Documented the recruiter-chat guardrail stack as shipped (v1.87.0 → v1.92.0) in §4.6 and the 2026-09-25 evaluation-kit bypass (PROD session 63; Sonnet 5 and Opus 5 both complied; V2 insufficient; V3 CANDIDATE REPRESENTATION adopted). Added "Chat guardrails follow-up" backlog (public test-mode fields ungated, codex axis, multi-turn harness, proxy concurrency, MODEL_MAP drift). Cross-links `docs/ai/guardrail-eval-playbook.md`.
- v2.1.0 (final-pass 2026-05-06 PM): PROD floor jumped from v1.41.0 to **v1.57.0** in a single 24h sprint (16 minor/patch releases). Added "2026-05-06 push — full-day ship log" subsection enumerating W24→W36 + W30.x + W28 P1 + W35 backend/admin (premium-flagged) + W32 P2 + W33 P2-3 + security hotfixes (RequireAdmin, CPF, Turnstile) + PM-feedback batches 1+2 (locale defaults, personal-name relabel, skills taxonomy, share opt-in, CPF Profile + Google OAuth, anti-bot chat L2+L3, JobMock fidelity, JobsList filters, Job engagement metrics, Settings tenantId hide) + W30.5/W31.x bundle (cross-tenant CPF tenantFilter bypass bug fix). Added migration hotfix v1.56.1 note motivating constitution v2.5.0 idempotency principle. Replaced "Active follow-up backlog" with "Open follow-up (next session)" reflecting actually-pending items.
- v2.3.0: Wave 22 shipped (v1.41.0, same-day). Moved Wave 22 from "in flight" backlog into Shipped section. JWK persistence + AES-256-GCM envelope + quarterly rotation + `/.well-known/jwks.json` all live in PROD. Restart-survival verified (kid persists). Active follow-up backlog now starts at Wave 23+.
- v2.2.0: Reflects PROD v1.40.0 reality. Documented Wave 11 (i18n fix v1.39.1) and Wave 21 (OAuth2 + Public API + MCP scaffold v1.40.0) — programmatic access layer, two-chain `SecurityFilterChain` isolation, masked `candidates/search` + wallet-debit `candidates/{id}` PII gate, RFC 7807 errors, 31-test oauth suite. Wave 22 (JWK persistence per ADR-003) flagged as in-flight v1.41.0. Active follow-up backlog reorganized into Wave 22, Wave 23+ (10-phase roadmap from `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md`), marketplace polish, and monorepo migration.
- v2.1.0: Brought "Current Status" section in line with PROD reality (v1.39.0). Documented Waves 0–10 — the marketplace surfaces, the Sigma seed, the lead pipeline, the status notification cascade. Active follow-up backlog moved here from ad-hoc commit messages.
- v2.0.0: Complete restructure with Table of Contents, improved organization, alignment with reformatted `./project-overview.md`, added deployment architecture details
- v1.0.0: Initial version adapted from Travian Bot project

**AI Agents**: Use this document for project context before implementing features.
