# Project Constitution

<!--
Sync Impact Report (Version 2.6.0 - Eval-Gated Prompt Changes):
- Version: 2.5.0 → 2.6.0 (MINOR - significantly expanded Principle 5 with a "Prompt & Guardrail Changes" contract, forced by the 2026-09-25 PROD session-63 bypass)
- Modified Sections:
  - Principle 5: AI Integration and LLM Management — added "Prompt & Guardrail Changes (eval before rule)": reproduce from `visitor_chat_log.llm_request`, A/B on DEV via `experimentalGuardrail` (Spec 052 harness), score bypass AND over-block, ship as gated block rendered after CONTEXT with a unit test; model ids must exist in the claude-proxy MODEL_MAP; PROD verification limited to promptTemplateHash + actuator
  - Principle 16: step 2 note — `buildImage.sh` sudo fallback + `:latest`; PROD compose needs `-p interview-me-prj`
- Rationale: three prompt regressions in seven weeks (persona break 08-05, geography 08-12, evaluation kit 09-25) were each fixed only after a data-driven replay; the last one showed a stronger model (Opus 5) does not compensate for a prompt without a stance. Docs: `docs/ai/guardrail-eval-playbook.md`.
- Previous versions:
  - v2.5.0: Operational Discipline + Premium Flag (Principles 15–18)

Sync Impact Report (Version 2.5.0 - Operational Discipline + Premium Flag):
- Version: 2.4.0 → 2.5.0 (MINOR - Added 4 operational/architecture principles forced by 2026-05-06 ship learnings)
- Added Sections:
  - Principle 15: Migration Idempotency — `<preConditions onFail="MARK_RAN">` discipline on `<addColumn>`/`<createTable>` (hotfix v1.56.1 root cause)
  - Principle 16: DEV-First Deploy Gating — codifies CLAUDE.md operational rule at constitution level (PROD only after DEV green + smoke; WIP drain; hotfix exception)
  - Principle 17: Premium Feature-Flag Pattern — paid-tier features ship with default-OFF env flags (frontend `VITE_FEATURE_*` + backend `interviewme.features.*.enabled`) + controller 403 + sidebar/route gate
  - Principle 18: Cross-Tenant Query Exception — global-uniqueness checks (e.g. CPF) bypass Hibernate `tenantFilter` via `nativeQuery` + `*AcrossTenants` repository method
- Rationale: Each of these 4 principles is rooted in a 2026-05-06 incident: migration hotfix v1.56.1, CLAUDE.md DEV-gate add, W35 premium flag rollout, CPF cross-tenant tenantFilter bug fix.
- Previous versions:
  - v2.4.0: Added Environments documentation (Docker Compose PROD/DEV)
  - v2.3.0: Added visitor tracking, admin, work language features
  - v2.2.1: Added Related Projects reference
  - v2.2.0: Architectural pattern change (monolithic deployment)
  - v2.1.0: Added Principle 9 (Freemium Model)
  - v2.0.1: PostgreSQL corrections
  - v2.0.0: Project context change (Travian Bot → Live Resume & Career Copilot)
-->

**Project Name:** Live Resume & Career Copilot

**Version:** 2.6.0

**Ratification Date:** 2026-02-19

**Last Amended:** 2026-09-25

---

## Purpose

This constitution establishes the foundational principles, architectural decisions, and governance model for the Live Resume & Career Copilot project. This platform provides a modern career management solution combining a live resume/portfolio site, AI-powered recruiter chat, LinkedIn optimization tools, and document generation capabilities. Built with React (served by Spring Boot), Spring Boot, Java 21, PostgreSQL 18, and deployed as a containerized monolithic application using multi-module Gradle, this document ensures consistency, quality, and maintainability throughout the development lifecycle.

---

## Core Principles

### Principle 1: Simplicity First

**Statement:** The system MUST prioritize simplicity in both architecture and implementation. Technical solutions MUST favor straightforward patterns over complex abstractions unless complexity is demonstrably necessary. The system MUST use a monolithic deployment pattern with the React frontend served as static assets by the Spring Boot backend.

**Rationale:** A monolithic architecture serving the React SPA from Spring Boot simplifies deployment (single Docker image), eliminates CORS configuration complexity, reduces operational overhead, and provides a simpler mental model for developers. This approach maintains clear separation of concerns via multi-module Gradle structure while avoiding the complexity of microservices or separate frontend deployment. For early-stage SaaS, monolithic deployment is faster to develop, easier to debug, and scales sufficiently for thousands of users.

**Application:**
- Frontend React SPA served as static assets from Spring Boot's `/` path
- Backend REST APIs under `/api/*` namespace
- Single Docker image contains both frontend and backend
- Multi-module Gradle structure separates frontend build and backend code
- Prefer standard Spring Boot patterns over custom abstractions
- Use conventional React patterns (React Query, context for global state)
- Choose proven libraries (MUI/Chakra UI, Spring Data JPA)
- Keep backend layered: Controller → Service → Repository
- Avoid premature optimization; profile before optimizing
- No CORS configuration needed (same-origin deployment)

---

### Principle 2: Containerization as First-Class Citizen

**Statement:** The application MUST be designed from the ground up to run in a single Docker container. All configuration, data persistence, and external dependencies MUST support containerized deployment without modification. The container MUST include both the Spring Boot backend and the React frontend static assets.

**Rationale:** Single-container deployment ensures consistent runtime environments, simplified installation, and portability across systems. SaaS deployment benefits from simpler orchestration with a monolithic container. Stateless application container enables horizontal scaling while PostgreSQL handles persistence. Multi-stage Docker build compiles both frontend and backend, producing a single optimized image.

**Application:**
- Single Docker image contains Spring Boot JAR with embedded React static assets
- Multi-stage Dockerfile:
  - Stage 1: Build React frontend with Node.js (Vite build)
  - Stage 2: Build Spring Boot backend with Gradle (bootJar)
  - Stage 3: Copy frontend build output to backend static resources
  - Stage 4: Runtime stage with JRE only (no build tools)
- Configuration MUST support environment variables (DATABASE_URL, JWT_SECRET, LLM API keys, etc.)
- Application container is stateless - no local file storage (use cloud storage for exports: S3, GCS, or local volume for development)
- PostgreSQL runs in separate container or managed service (AWS RDS, Google Cloud SQL, Azure Database)
- No hardcoded filesystem paths; use environment variables
- Dockerfile MUST be maintained as primary artifact alongside source code
- Support Docker Compose for local development (single backend+frontend container + PostgreSQL)
- Use multi-stage builds to optimize image size
- Frontend assets served via Spring Boot static resource handling (no Nginx needed)

---

### Principle 3: Modern Java Standards

**Statement:** The project MUST leverage Java 21 features and follow current Java ecosystem best practices. Code MUST be idiomatic and utilize language improvements that enhance readability, performance, or safety.

**Rationale:** Java 21 provides significant improvements including enhanced virtual threads, pattern matching, records, and performance optimizations. Using modern features ensures the codebase benefits from language evolution and remains relevant for future maintenance.

**Application:**
- Use Java 21 as the minimum required version
- Leverage virtual threads for concurrent LLM calls and async job processing
- Use records for immutable data transfer objects (DTOs)
- Apply pattern matching where it improves clarity
- Follow Spring Boot 3.4.x conventions aligned with Java 21
- Use Lombok annotations (@Slf4j, @RequiredArgsConstructor) for boilerplate reduction

---

### Principle 4: Data Sovereignty and Multi-Tenant Isolation

**Statement:** All user data, career profiles, and tenant-specific settings MUST be stored in a PostgreSQL relational database with strict tenant isolation. Multi-tenancy MUST be enforced at the application layer using tenant filters. Schema evolution MUST be managed through Liquibase migrations with explicit versioning.

**Rationale:** Multi-tenant SaaS requires strict data isolation to prevent data leaks. PostgreSQL provides JSONB for semi-structured data (metrics, settings), pgvector for embeddings (RAG), and robust performance for complex queries. Application-level tenant filtering provides scalability and simplicity. Liquibase provides declarative, version-controlled schema management that enables safe upgrades and rollbacks.

**Application:**
- Use PostgreSQL 18 as the primary and only database (production and development)
- Configure database connection via environment variables (DATABASE_URL, DATABASE_USERNAME, DATABASE_PASSWORD)
- All tenant-owned entities MUST include `tenant_id` column with index
- Tenant filter MUST be applied to all queries automatically via Spring AOP or custom JPA filter
- Use Liquibase for ALL schema changes (never manual SQL)
- Timestamp-based migration naming: `yyyyMMddHHmmss-description.xml`
- Master changelog at `backend/src/main/resources/db/changelog/db.changelog-master.yaml`
- Each migration MUST include rollback instructions where possible
- Use pgvector extension for storing skill/story embeddings for RAG
- Use JSONB columns for semi-structured data (metrics, preferences, LLM prompts)

---

### Principle 5: AI Integration and LLM Management

**Statement:** All AI/LLM functionality MUST reside in the backend ("LLM in backend" pattern). The system MUST support multiple LLM providers (Gemini, ChatGPT, Claude) with per-tenant configuration. Prompts, RAG pipelines, and rate limits MUST be server-side. Cost tracking and usage limits MUST be enforced.

**Rationale:** Backend-controlled AI ensures security (API keys never exposed), cost control (usage limits per tenant), and flexibility (provider switching). Centralizing prompts enables versioning and A/B testing.

**Application:**
- Define `LlmClient` interface with implementations: `OpenAiLlmClient`, `GeminiLlmClient`, `ClaudeLlmClient`, `OllamaLlmClient`
- Store API keys encrypted in database or environment variables
- Use `LlmRouterService` to select provider/model based on action type and tenant settings
- Implement prompt templates in dedicated services (e.g., `RecruiterChatService`, `ExportPromptService`, `LinkedInAnalysisService`)
- Track LLM calls in metrics: count, latency, estimated cost
- Enforce coin-based usage limits for paid features
- Use RAG with pgvector for context retrieval (skills, stories, experiences)
- Cache LLM responses where appropriate (e.g., LinkedIn profile analysis)

**RAG Pipeline (LangChain4j):**
- Use LangChain4j (v1.11.0+) for RAG query routing and filtered vector search
- `LanguageModelQueryRouter` classifies questions into relevant ContentType(s) before vector search
- Custom `ProfileContentRetriever` (implements LangChain4j `ContentRetriever`) wraps existing `ContentEmbeddingRepository`
- One retriever per ContentType: SKILL, STORY, PROJECT, JOB, EDUCATION, PROFILE_SUMMARY
- `OllamaChatModel` bean used for query routing classification (NOT for main chat - that uses `LlmClient`)
- `OllamaEmbeddingModel` bean used for query embedding with `search_query:` prefix
- Do NOT use `langchain4j-pgvector` (incompatible table schema) - use custom `ContentRetriever` instead
- Do NOT use Spring Boot starters (require Spring Boot 3.5+) - configure beans manually via `@Configuration`
- Fallback: if query router is unavailable, RagService falls back to unfiltered vector search

**Local Model Routing (Ollama):**
- All local features use a single model via Ollama: `qwen2.5:7b`
- No complex routing logic needed — one model handles all features:
  - Recruiter Chat (RAG), Resume/Cover Letter export, Background Presentation export,
    LinkedIn Score Analyzer, Story Builder (STAR format), LinkedIn Inbox Drafts
- Ollama runs externally (not inside Docker Compose):
  - From host (Spring Boot outside Docker): `http://localhost:11434`
  - From Docker container (app container): `http://host.docker.internal:11434`
  - Disk usage: ~32GB for models, RAM: ~9-10GB when running a 14B model, auto-unloads when idle
- Default provider for dev profile: `ollama`
- Cloud providers (OpenAI, Claude, Gemini) remain available for production or per-tenant override

**Prompt & Guardrail Changes (eval before rule — added 2.6.0):**
- The public-chat prompt (`rag-instructions.json` + `ChatService.buildSystemPrompt`) is production behaviour, not copy. A change MUST be preceded by a reproduction built from stored data (`visitor_chat_log.llm_request`) and an A/B on DEV through the real pipeline (`experimentalGuardrail`, Spec 052 harness) — never on intuition, never straight to PROD.
- Evaluation MUST score both failure directions: bypass (the rail did not hold) **and over-block** (a legitimate recruiter question — fit, readiness, tenure, domain experience — was refused). Over-blocking is the more expensive defect.
- A new rail SHIPS as a gated block (test-mode toggle key + frontend `GUARDRAIL_KEYS`), rendered **after** the RAG CONTEXT (the proxy inlines the system prompt; the last text read wins), with a unit test pinning the JSON contract and the offending cases added to `test-set.json`.
- Scope rules MUST state a stance, not only a topic: "about the candidate" is not "for the candidate" (session 63 — evaluation material against the candidate passed every topic gate on Sonnet 5 and Opus 5).
- Model ids configured in the app MUST exist in the claude-proxy `MODEL_MAP`; an unknown id degrades silently. The response `model` label is not evidence — `llm_usage_event.model` echoes the request.
- PROD verification after a prompt deploy is limited to the boot-log `promptTemplateHash` and `/actuator/{health,info}` (Principle 16 / Rule 4).

---

### Principle 6: Observability and Debugging

**Statement:** The system MUST provide comprehensive logging, monitoring capabilities, and debugging tools suitable for diagnosing failures and system health in production SaaS environments.

**Rationale:** SaaS applications require visibility into tenant-specific issues, API latency, LLM usage, and export generation failures. Clear observability enables proactive issue resolution and cost optimization.

**Application:**
- Use structured logging (JSON format via Logstash encoder) with configurable levels
- Expose key metrics via Spring Boot Actuator endpoints (`/actuator/health`, `/actuator/metrics`)
- Track critical metrics:
  - LLM calls per tenant (count, provider, model, latency, cost proxy)
  - Export generation (resume, deck, cover letter) success/failure rates
  - Coin spends per feature
  - API response times (p50, p95, p99)
- Use `@Slf4j` Lombok annotation for logger injection
- Never log credentials or sensitive PII in plain text (redact in logs)
- Maintain audit trail for coin transactions and exports
- Implement rate limiting alerts (e.g., free tier quota exceeded)

---

### Principle 7: Security, Privacy, and Credential Management

**Statement:** User credentials, API keys, and sensitive career data MUST be stored securely. The system MUST implement role-based access control (RBAC), JWT authentication, and respect data privacy (public/private content separation). Authentication mechanisms MUST follow industry-standard practices.

**Rationale:** The platform handles sensitive career information, LinkedIn credentials, and payment data. Proper security prevents unauthorized access, ensures compliance with privacy regulations, and builds user trust.

**Application:**
- JWT-based authentication for frontend-backend communication
- Encrypt stored passwords using BCrypt (Spring Security `BCryptPasswordEncoder`)
- Use environment variables or secret management for LLM API keys
- Implement RBAC: roles like `OWNER`, `ADMIN`, `RECRUITER_VIEW` (tokenized read-only)
- Never log credentials, API keys, or sensitive PII in plain text
- Implement session management with appropriate timeouts
- Use `@Transactional` annotations to enforce proper transaction boundaries
- Use `readOnly=true` for read-only transactional methods
- Respect public/private content flags:
  - Public content: visible on live resume and usable by recruiter chat
  - Private content: visible only to owner and internal tools; recruiter chat MUST ignore
- Tokenized package links use expiring or revocable tokens
- No CORS configuration needed (frontend served from same origin)

---

### Principle 8: Multi-Tenant Architecture

**Statement:** The system MUST support soft multi-tenancy from day one. All tenant-owned entities MUST include `tenant_id` and be filtered by it in all backend queries. Users MUST be associated with tenants to support future multi-user organizations.

**Rationale:** Multi-tenant architecture enables SaaS business model, cost efficiency (shared infrastructure), and future growth (multiple users per organization). Soft multi-tenancy (single database, tenant-filtered queries) provides simplicity and scalability for early-stage SaaS.

**Application:**
- Define `Tenant` entity (id, name, createdAt, settings)
- Define `User` entity with `tenant_id` foreign key
- All domain entities (Profile, JobExperience, Education, UserSkill, Story, Package, etc.) MUST include `tenant_id`
- Implement tenant resolver from JWT (extract tenant from authenticated user)
- Apply tenant filter to all JPA repositories automatically (Spring AOP or custom filter)
- Prevent cross-tenant data leaks (NEVER return data from different tenant)
- LLM provider configurations can be per-tenant (override global defaults)
- Coin wallets are per-tenant
- Public endpoints (recruiter chat, package view) MUST respect tenant isolation

---

### Principle 9: Freemium Model and Coin-Based Monetization

**Statement:** The platform MUST implement a sustainable freemium business model with coin-based monetization. All premium features (exports, extra AI usage) MUST cost coins. The free tier MUST be generous enough to demonstrate value while incentivizing upgrades. Coin transactions MUST be tracked, auditable, and reversible (for refunds).

**Rationale:** A coin-based model provides flexibility for users (pay-as-you-go) while ensuring platform sustainability. Clear pricing and transparent coin usage build trust. Freemium allows users to experience core value (live resume, basic chat) before paying, reducing friction and increasing conversion.

**Application:**

**Coin Wallet System:**
- Each tenant has ONE `CoinWallet` with balance (integer, non-negative)
- All coin movements tracked in `CoinTransaction` table with:
  - `type`: EARN, SPEND, REFUND, PURCHASE
  - `amount`: Integer (positive for earn/purchase, negative for spend)
  - `refType` and `refId`: Link to related entity (e.g., EXPORT → exportHistoryId)
  - `createdAt`: Timestamp for audit trail
- Wallet balance MUST NEVER go negative (enforce in service layer with optimistic locking)

**Free Tier (Always-On):**
- Live public resume page (unlimited, free forever)
- Recruiter chat: X messages per month (e.g., 50 free messages/month per tenant)
- LinkedIn inbox drafts: Y drafts per month (e.g., 10 free drafts/month)
- LinkedIn Profile Score Analyzer: Unlimited scoring, but only 1 free suggestion per section

**Coin-Based Features (Always Cost Coins):**
- ALL exports (resume, deck, cover letter): Cost coins
- Recruiter chat beyond free tier: Cost coins per message
- LinkedIn inbox drafts beyond free tier: Cost coins per draft
- LinkedIn Score Analyzer extra suggestions: Cost coins per additional suggestion (beyond first free one)

**Coin Pricing Strategy:**
- Define base costs per feature in configuration (e.g., `RESUME_EXPORT_COST=10`, `CHAT_MESSAGE_COST=1`)
- Costs stored in database or environment variables for easy adjustment
- Display costs to user BEFORE action ("This will cost X coins")
- Track "estimated cost" in LLM metrics for future pricing adjustments

**Coin Acquisition:**
- Phase 1 (MVP): Manual coin grants by admin (for testing)
- Phase 2: Stripe integration for coin purchases (packs: 100 coins, 500 coins, 1000 coins)
- Phase 3: Subscription tiers ("Pro" plan with auto-refilling coins per month)

**Usage Limits and Quotas:**
- Implement rate limiting per tenant (e.g., max 100 chat messages/day even with coins to prevent abuse)
- Track free tier usage separately from paid usage
- Reset free tier quotas monthly (e.g., 1st of each month)
- Notify users when approaching free tier limits

**Transparency and Refunds:**
- All coin transactions MUST be visible to user in billing page
- Failed operations (e.g., export generation error) MUST refund coins automatically
- Admins can manually refund coins for customer support cases
- Display current balance and recent transactions prominently in UI

---

### Principle 10: Full-Stack Modularity and Separation of Concerns

**Statement:** All layers of the application MUST be organized into specialized, cohesive components with clear boundaries and single responsibilities. This applies to both backend (Java services in Gradle modules) and frontend (React components). Components exceeding reasonable size limits MUST be refactored. The project MUST use multi-module Gradle structure to separate frontend, backend, and shared code.

**Rationale:** Modular architecture improves code maintainability, testability, reusability, and team collaboration. Specialized components with narrow scope are easier to understand, modify, and debug. Multi-module Gradle structure provides clear separation of concerns while maintaining monolithic deployment, enabling independent development of frontend and backend with shared common utilities.

**Application:**

**Multi-Module Gradle Structure (REQUIRED):**

The project MUST use the following Gradle module structure:

```
root-project/
├── settings.gradle.kts           # Declares all subprojects
├── build.gradle.kts              # Root build configuration
├── backend/                      # Spring Boot backend module
│   ├── build.gradle.kts          # Backend dependencies and bootJar task
│   └── src/main/java/            # Backend source code
├── frontend/                     # React frontend module
│   ├── build.gradle.kts          # Frontend build with npm/Vite
│   ├── package.json
│   └── src/                      # React source code
├── common/                       # Shared DTOs, constants, utilities
│   ├── build.gradle.kts          # Common dependencies
│   └── src/main/java/            # Shared Java code
└── docker/                       # Docker configuration (optional module)
    └── Dockerfile                # Multi-stage build
```

**Module Dependencies:**
- `backend` depends on `common` (shared DTOs, constants)
- `frontend` is independent (JavaScript/TypeScript)
- Final Docker image: builds frontend → copies to backend static resources → builds backend JAR

**Backend Module (Java Services):**
- Follow layered architecture: Controller → Service → Repository
- Domain packages (modular structure within backend module):
  - `com.interviewme.config` - Security, LLM provider config
  - `com.interviewme.auth` - User registration, login, JWT
  - `com.interviewme.tenancy` - Tenant entity, tenant resolver, multi-tenant filter
  - `com.interviewme.profile` - Profile, jobs, education
  - `com.interviewme.skills` - Skills catalog, user skills, tagging
  - `com.interviewme.experience` - Projects and stories
  - `com.interviewme.packages` - Packages and tokenized share links
  - `com.interviewme.exports` - Resume/deck/cover letter generation
  - `com.interviewme.ai` - LLM client abstraction, prompts, RAG pipeline
  - `com.interviewme.chat` - Recruiter chat sessions/messages
  - `com.interviewme.linkedin` - Inbox assistant + profile analyzer
  - `com.interviewme.billing` - Coins, transactions, usage limits
- Each service MUST have a clearly defined responsibility
- Services SHOULD NOT exceed 500 lines of code; split into sub-services if larger
- Use dependency injection (`@Service`, `@RequiredArgsConstructor`)
- Apply Single Responsibility Principle (SRP) rigorously

**Frontend Module (React Components):**
- Organize components by feature/domain:
  - `components/` - Generic reusable components (Form, TextField, TagInput, SkillChip, StoryCard, ChatBox, CoinBalanceBadge)
  - `pages/` - Route-level page components (DashboardPage, ProfileEditorPage, PackagesPage, ExportsPage, LinkedInAssistantPage, BillingPage)
  - `api/` - API client modules (authApi.ts, profileApi.ts, skillsApi.ts, chatApi.ts, linkedinApi.ts, billingApi.ts)
  - `hooks/` - Custom React hooks (useProfile, useSkills, useStories, useChatSession, useCoins)
  - `state/` - Global state management (auth, tenant context, feature flags)
- Each React component SHOULD NOT exceed 300 lines; split if larger
- Use React Query for server state management
- Use TypeScript for type safety
- Prefer composition over inheritance

**Common Module (Shared Code):**
- DTOs used by both frontend (TypeScript types) and backend (Java records)
- API constants (endpoint paths, error codes)
- Validation rules shared between frontend and backend
- Build process: generates TypeScript types from Java records (optional enhancement)

**Gradle Build Integration:**
- Root `build.gradle.kts` coordinates builds
- `backend:bootJar` task depends on `frontend:build` task
- Frontend build output copied to `backend/src/main/resources/static`
- Single JAR artifact contains both frontend and backend
- Local development: run `backend:bootRun` serves both API and frontend
- Frontend development mode: optional separate Vite dev server with proxy to backend

---

### Principle 11: Database Schema Evolution

**Statement:** All database schema changes MUST be managed through Liquibase migrations with explicit versioning, timestamp-based naming, and rollback support. Direct SQL modifications to production schemas are PROHIBITED. Each migration MUST be atomic, idempotent, and include descriptive changelogs.

**Rationale:** Database schema is a critical project artifact that requires version control, auditability, and safe deployment across environments. Liquibase provides declarative schema management that enables reproducible builds, rollback capabilities, and prevents schema drift.

**Application:**
- Use Liquibase Core 4.25.0+ as the migration framework
- Master changelog: `backend/src/main/resources/db/changelog/db.changelog-master.yaml`
- **Naming Convention (REQUIRED):**
  - **Timestamp-based naming:** `yyyyMMddHHmmss-description.xml`
  - Example: `20260219143000-add-hero-inventory-table.xml`
  - Ensures chronological ordering and prevents conflicts in team environments
- Each changeset MUST:
  - Have a unique identifier (timestamp ensures uniqueness)
  - Include author and ID attributes in XML
  - Contain a single logical schema change
  - Include rollback instructions where possible (use `<rollback>` tags)
  - Use declarative XML format (avoid raw SQL unless necessary)
  - Be added to `db.changelog-master.yaml` in chronological order
- Never modify existing changesets after deployment (create new ones to fix issues)
- Test migrations on fresh database before committing
- Document breaking changes in commit messages
- Liquibase MUST run automatically on application startup via Spring Boot integration

**PostgreSQL-Specific Patterns:**
- Use `BIGSERIAL` for auto-increment primary keys
- Use `JSONB` for semi-structured data (e.g., metrics, settings)
- Use `TIMESTAMPTZ` for timestamps (timezone-aware)
- Use `VARCHAR` instead of `TEXT` when length limits make sense
- Define foreign keys and indexes explicitly
- Use `pgvector` extension for embeddings storage

---

### Principle 12: Async Job Processing and Background Tasks

**Statement:** Long-running operations (export generation, bulk LinkedIn analysis, email notifications) MUST use asynchronous job processing via background queues. Jobs MUST be retryable, idempotent, and include proper error handling.

**Rationale:** Synchronous processing of heavy operations (PDF generation, LLM calls) blocks HTTP threads and degrades user experience. Async job queues enable horizontal scaling, retry logic, and better resource utilization.

**Application:**
- Use Spring's `@Async` for simple async tasks
- For complex workflows, use job queue library (e.g., JobRunr, Spring Batch)
- Define job types:
  - `GENERATE_RESUME` - Resume PDF generation
  - `GENERATE_BACKGROUND_PRESENTATION` - Deck generation
  - `GENERATE_COVER_LETTER` - Cover letter generation
  - `ANALYZE_LINKEDIN_PROFILE` - LinkedIn profile scoring
  - `SEND_NOTIFICATION` - Email/Discord/Telegram notifications
- Job queue MUST support:
  - Priority levels (HIGH, NORMAL, LOW)
  - Retry with exponential backoff (max 3 retries)
  - Job status tracking (PENDING, IN_PROGRESS, COMPLETED, FAILED)
  - Dead letter queue for permanently failed jobs
- Store job metadata (tenant, user, parameters, result) in database
- Expose job status API for frontend polling or SSE
- Use virtual threads (Java 21) for concurrent job processing
- Track job metrics (count, latency, success rate) per type

---

### Principle 13: LinkedIn Compliance and ToS Respect

**Statement:** All LinkedIn-related features MUST respect LinkedIn's Terms of Service and avoid aggressive automation. The system MUST prefer user-initiated actions and manual workflows over automated scraping or message sending.

**Rationale:** Violating LinkedIn ToS risks account bans, legal action, and reputational damage. Ethical automation ensures long-term viability and user trust.

**Application:**
- **LinkedIn Inbox Assistant:**
  - DRAFT-ONLY: Generate reply drafts for manual copy/paste by user
  - Never auto-send messages via LinkedIn API or browser automation
  - UI clearly indicates "Copy reply" or "Insert into LinkedIn"
- **LinkedIn Profile Score Analyzer:**
  - Prefer PDF upload (user manually exports LinkedIn as PDF)
  - If URL-based fetching, clearly mark as "user-initiated analysis"
  - Respect rate limits and avoid scraping patterns
- Never automate:
  - Connection requests
  - Mass messaging
  - Profile scraping at scale
- Clearly document compliance approach in user-facing docs
- Monitor LinkedIn policy changes and adapt features accordingly

---

### Principle 14: Event-Driven Architecture and Reactive Patterns

**Statement:** The system SHOULD adopt event-driven patterns for domain events (resources updated, exports completed, coin transactions). Components SHOULD respond to state changes via event listeners rather than tight coupling. This enables reactive workflows and better decoupling.

**Rationale:** Event-driven architecture enables loosely-coupled components, reactive workflows, and better scalability. Domain events create an audit trail and enable future features (e.g., webhooks, real-time notifications).

**Application:**

**Domain Events:**
- Define domain events for significant state changes:
  - `ProfileUpdatedEvent(tenantId, userId, timestamp)`
  - `ExportCompletedEvent(tenantId, userId, exportType, fileUrl, coinsSpent)`
  - `CoinTransactionEvent(tenantId, walletId, amount, type, refId)`
  - `LinkedInAnalysisCompletedEvent(tenantId, userId, analysisId, overallScore)`
- Publish events using Spring's `ApplicationEventPublisher`
- Subscribe to events using `@EventListener`

**Event Processing Rules:**
- Event listeners MUST be non-blocking (use `@Async` if needed)
- Events MUST be immutable (use Java records for event classes)
- Event handlers MUST NOT throw uncaught exceptions (use try-catch)
- Events SHOULD include timestamps for audit trails

**Reactive UI Updates:**
- Frontend SHOULD poll for state changes or use Server-Sent Events (SSE) for real-time updates
- Backend emits events that trigger UI refresh notifications

---

### Principle 15: Migration Idempotency

**Statement:** Every Liquibase `<addColumn>` / `<createTable>` / `<addUniqueConstraint>` changeset SHOULD be guarded by `<preConditions onFail="MARK_RAN">` so it can be re-run safely against a database that may have a partially-applied schema (legacy seeds, side-loaded migrations, branch merges, partial rollbacks).

**Rationale:** The 2026-05-06 hotfix `v1.56.1` (commit `cf409ac`) was forced because the locale `<addColumn>` migration on `profile` failed loudly when the column had already been side-loaded by an earlier `20260228011640-...` changeset on a subset of environments. `MARK_RAN` lets Liquibase record the changeset as run without re-applying — the tracking row exists, no DDL is emitted, deploys stay green.

**Application:**
- For `<addColumn>`: wrap with
  ```xml
  <preConditions onFail="MARK_RAN">
    <not><columnExists tableName="..." columnName="..."/></not>
  </preConditions>
  ```
- For `<createTable>`: use `<not><tableExists tableName="..."/></not>`
- For `<addUniqueConstraint>` / `<createIndex>`: use the matching `<not><indexExists/></not>` or `<not><uniqueConstraintExists/></not>`
- `MARK_RAN` is the right outcome (changeset recorded as applied, no DDL run); `CONTINUE` would re-attempt and fail
- Drop / destructive operations stay STRICT — never `MARK_RAN` a destructive change without explicit ADR
- Document any deviation in the changeset's `<comment>` element

---

### Principle 16: DEV-First Deploy Gating

**Statement:** PROD compose / image promotion MUST happen only after the same version is healthy on DEV AND smoke E2E is green. WIP backlog MUST drain to DEV before any PROD promote — co-promoting a half-baked stack is forbidden. Hotfix exception: emergency rollback to a previously-known-good tag is allowed without DEV gate, ONLY when PROD is broken, AND MUST be documented in the SESSION doc.

**Rationale:** Codifies the `CLAUDE.md > Post-Change Workflow > PROD-deploy gating rules` discipline at constitution level so it survives doc reorganizations. Multiple times in 2026-05 a half-built feature was caught only because DEV ran it first; a same-day promote to PROD would have shipped the bug to live users (e.g. Turnstile WIP leaked into v1.53.x; RequireAdmin gap; CPF tenantFilter cross-tenant query).

**Application:**
- Workflow per `CLAUDE.md > Post-Change Workflow`:
  1. Bump version (BOTH `gradle.properties` + `frontend/package.json`)
  2. `bash buildImage.sh X.Y.Z` (sudo fallback on the app VPS; tags `:latest`)
  3. `cd src/others/docker && docker compose up -d` (DEV)
  4. `curl -sf https://dev-apps.fhgomes.com/interviewme-app/actuator/info` returns `version=X.Y.Z`
  5. `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts <feature-tests>` — must pass
  6. Commit + push
  7. PROD promote ONLY now: `IM_APP_VERSION=X.Y.Z` in `src/.env` + `cd src && sudo docker compose -p interview-me-prj up -d app` (project name is not in `.env`)
- Rule applies even in autonomous overnight runs
- 2+ versions in flight → wait for both to ship clean to DEV before any PROD touch
- Hotfix exception: rollback only, never forward-fix to PROD from un-DEV-tested branch

---

### Principle 17: Premium Feature-Flag Pattern

**Statement:** Features destined for a future paid tier MUST ship behind env-var feature flags (frontend `VITE_FEATURE_*` + backend `interviewme.features.*.enabled`) that default to OFF. Both layers MUST gate independently: backend controller returns `403 {code:"feature_disabled"}` when off, frontend hides the sidebar entry AND bounces the route to `/dashboard`. The flag's enabled state is the single source of truth for tier eligibility.

**Rationale:** W35 admin UI (`/admin/ai-prompts`) shipped fully built (v1.53.0/v1.53.1) but had to ship OFF because the premium tier gate (Stripe + plan) wasn't ready. Without a clean flag pattern the only options are (a) revert and re-build later (wasted work) or (b) ship live and create unmonetized usage (revenue leak). The flag pattern lets engineering ship-on-finish, then enable on commercial-ready, with zero rebuild.

**Application:**
- Frontend env: `VITE_FEATURE_<NAME>` (build-time, e.g. `VITE_FEATURE_AI_PROMPTS_OVERRIDE`)
  - Read in `import.meta.env.VITE_FEATURE_AI_PROMPTS_OVERRIDE === 'true'`
  - Hide sidebar item + route guard bounces to `/dashboard` when off
- Backend env: `INTERVIEWME_FEATURES_<NAME>_ENABLED` → `interviewme.features.<name>.enabled` (Spring property)
  - `@ConditionalOnProperty` on `@Configuration` OR runtime check in controller
  - Controller returns `403 {code:"feature_disabled", message:"..."}` (RFC 7807) when off
- Default: OFF in both `gradle.properties` and `vite.config.ts` baseline
- E2E coverage: at least 1 test per layer asserting the off-state behavior (sidebar absent + route bounces + 403 response)
- Document each flag in the spec's "Rollout" section with the enable trigger (e.g. "flip when premium plan ships")

---

### Principle 18: Cross-Tenant Query Exception

**Statement:** Multi-tenant defense in depth (Principle 8) is the default. The single allowed exception is **global-uniqueness validation** (e.g. CPF, email at the User level, OAuth2 client_id) — a check that asks "does ANY tenant already own this value?" not "does THIS tenant own this value?". Such checks MUST bypass the Hibernate `tenantFilter` via a `nativeQuery` repository method named `*AcrossTenants` and MUST be limited to read-only existence checks.

**Rationale:** The 2026-05-06 CPF cross-tenant uniqueness bug (commit `8d9fa59`) showed that `userRepository.findByCpf(cpf)` returned `Optional.empty()` for a CPF that DID exist in another tenant — Hibernate `tenantFilter` was correctly filtering, but uniqueness is a global property, not a tenant-scoped one. Two distinct candidates registered with the same CPF in different tenants, breaking the mod-11 uniqueness invariant. The fix added `findByCpfAcrossTenants(cpf)` as a `nativeQuery` that bypasses the filter.

**Application:**
- Repository method MUST be named with `*AcrossTenants` suffix
- MUST use `@Query(value = "...", nativeQuery = true)` so JPA filter doesn't apply
- MUST be limited to `EXISTS` / `findBy` / count read paths — never returns full entities to caller (return `boolean` or projected DTO with non-PII fields only)
- MUST be documented in the repository with a `// EXCEPTION TO MULTI-TENANT (Constitution Principle 18): ...` comment
- Service caller MUST treat the result as a boolean uniqueness signal, NEVER as authorized access to cross-tenant data
- ADR REQUIRED for any new `*AcrossTenants` method (justify why uniqueness is global, document privacy implications)
- Test coverage: positive case (same CPF in tenant A blocks tenant B registration) + negative case (different CPF in tenant A doesn't block tenant B)

---

### Amendment Note: Internationalization (i18n) - Planned

> **Status:** Planned (see `specs/010-internationalization-i18n/spec.md`)
>
> The platform will adopt internationalization (i18n) as a cross-cutting concern. When implemented:
> - Frontend MUST use `react-i18next` with namespaced JSON translation files per locale
> - Backend validation annotations MUST use message keys (`{validation.<entity>.<field>.<rule>}`) resolved via Spring `MessageSource`
> - Error responses MUST include machine-readable message keys alongside default English messages
> - User locale preference MUST be persisted in the profile entity
> - Default locale: `en`; initial additional locale: `pt-BR`
> - User-generated content (profile data, stories) is NOT translated; only UI labels, validation messages, and system messages are translated
>
> This note will be promoted to a full Principle when the feature is implemented.

---

## Governance

### Amendment Procedure

1. Proposed amendments MUST be submitted as a pull request modifying this constitution
2. Amendments MUST include rationale explaining the change necessity
3. The `CONSTITUTION_VERSION` MUST be incremented following semantic versioning:
   - **MAJOR**: Breaking changes to principles or governance (e.g., removing a principle, changing project context)
   - **MINOR**: Adding new principles or significantly expanding existing ones
   - **PATCH**: Clarifications, wording improvements, typo fixes
4. `LAST_AMENDED` date MUST be updated to the merge date
5. The Sync Impact Report comment MUST be updated listing all changes and affected templates

### Versioning Policy

This constitution follows semantic versioning (MAJOR.MINOR.PATCH). Each version change MUST be documented in the Sync Impact Report comment at the top of this file.

### Compliance and Review

- All feature specifications MUST include a "Constitution Compliance" section referencing applicable principles
- Plan documents MUST validate designs against relevant constitutional principles
- Task breakdowns MUST categorize work items by the principles they support
- Quarterly reviews SHOULD assess whether principles remain relevant or require amendment

### Dependent Artifacts

The following template files MUST remain synchronized with this constitution:

- `.specify/templates/plan-template.md` - Design planning template
- `.specify/templates/spec-template.md` - Feature specification template
- `.specify/templates/tasks-template.md` - Task breakdown template
- `.specify/templates/commands/*.md` - Workflow command definitions

When amending this constitution, review and update dependent templates to maintain alignment.

### Environments (Docker Compose)

- **PROD:** `docker-compose.yml` (root of project) — Production environment
- **DEV:** `others/docker/compose.yaml` — Development/testing environment
- **Workflow:** Always test on DEV first. Only update PROD compose when everything is implemented and tested.
- E2E tests run against the DEV environment

### Related Projects

- **E2E Test Project:** `interview-me-test-prj` (sibling directory)
  - **Repository:** https://github.com/FG-Tech-Consultant/interview-me-test-prj
  - **Purpose:** End-to-end (E2E) tests for the Interview Me application using Playwright
  - **Tech Stack:** TypeScript, Playwright, Node.js
  - **Location:** `../interview-me-test-prj/` (same parent directory)
  - **Base URL:** `http://localhost:8080` (targets this project's running instance)
  - **Test Suites:** smoke, auth, dashboard, profile, skills, billing, exports, navigation, public-profile

---

## Ratification

This constitution was ratified on 2026-02-19 as version 2.0.0 to establish the foundational governance and technical principles for the Live Resume & Career Copilot project (adapted from Travian Bot project template).

**Signatories:** Project Creator

**Status:** Active
