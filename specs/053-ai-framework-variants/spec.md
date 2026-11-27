# Feature Specification: AI framework variants (LangChain4j vs Spring AI)

**Feature ID:** 053-ai-framework-variants
**Status:** Draft
**Created:** 2026-10-09
**Last Updated:** 2026-10-09
**Version:** 1.0.0

---

## Overview

### Problem Statement

The Interview Me AI layer on `main` is almost entirely hand-rolled ("manual"):

- Each provider is reached through its own `RestClient` POST, with the response parsed as a `Map`. `OpenAiLlmClient`, `ClaudeLlmClient`, `GeminiLlmClient` and `OllamaLlmClient` sit behind `LlmClient`, and `ByokLlmClientFactory` holds a second copy of them.
- `LlmRouterService` (424 lines) is the single choke point. It owns the concurrency gate, load balancing and failover, the fake harness, error classification, and usage tracking.
- The RAG pipeline is hand-written over pgvector and Postgres full-text search:
  - `RagService` orchestrates retrieval.
  - `HybridRetrievalService` runs four lanes (BM25 and vector over two tables) fused with RRF.
  - LLM side-calls handle multi-query, HyDE, rerank and compression.
  - Tenant isolation comes only from hand-written `WHERE tenant_id = :tenantId` predicates in native SQL.
- Guardrails exist only as text inside a system prompt assembled with a `StringBuilder` (`ChatService.buildSystemPrompt`, sourced from `rag-instructions.json`). No input or output guardrail runs as code.
- Non-chat callers (LinkedIn analysis, salary, job posting, skill extraction, RAGAS judge) parse JSON out of free text with fence stripping and regexes.
- LangChain4j 1.11.0 is used in one place only: `QueryRoutingConfig` and `ProfileContentRetriever`, on the last-resort fallback path. That path bypasses the router entirely (no gate, no usage tracking, no fake harness). Spring AI is not present.

The owner wants to see how the same product looks when built idiomatically on each of the two mainstream Java AI frameworks. The comparison should cover RAG services, guardrails, system prompts, routing, and multi-tenant filtering, and end in a written verdict on which framework fits which concern better. This repository is read by invited people, including blog subscribers, so the comparison is also teaching material. It must be honest about where each framework falls short, not marketing.

### Feature Summary

Create two long-lived branches next to `main`. Each re-implements every AI concern idiomatically on one framework while keeping the product's functional behavior, public APIs, DTOs, endpoints and DB schema identical:

- `impl/langchain4j` uses LangChain4j.
- `impl/spring-ai` uses Spring AI.

`main` stays the manual reference implementation. The deliverables are:

- the two branches, each compiling and passing its unit test suite;
- a side-by-side comparison document, `docs/ai-frameworks/COMPARISON.md`;
- a replication and maintenance rule documented in `CLAUDE.md` and `AGENTS.md`, so the three branches stay in sync.

### Target Users

- **Owner / maintainer (primary).** Decides which approach to adopt, and maintains the three branches.
- **Repo readers (secondary).** Invited developers and blog subscribers who study the code to learn how a production-shaped RAG and LLM app maps onto each framework.
- **AI coding agents.** They work in the repo and must follow the parity and replication rules.

---

## Constitution Compliance

**Applicable Principles** (`.specify/memory/constitution.md` v2.5.0):

- **Principle 1: Simplicity First.** Each branch uses only one framework for AI plumbing; mixing hand-rolled code with framework code is allowed only where the framework has no equivalent, and every such case must be listed in COMPARISON.md. No microservices and no new runtime components.
- **Principle 2: Containerization.** No change to Dockerfiles or compose. Nothing is deployed.
- **Principle 3: Modern Java Standards.** Java 21 and Spring Boot 3.5.x stay as they are. New code uses records, sealed types and pattern matching where natural.
- **Principle 4: Data Sovereignty and Multi-Tenant Isolation.** **Central.** RAG tenant isolation moves from SQL predicates to framework metadata filters. Every retrieval path must be proven tenant-scoped by unit tests (REQ-007).
- **Principle 5: AI Integration and LLM Management.** **Central.** Backend-controlled LLM access, cost tracking, BYOK and provider routing must survive the port unchanged in behavior.
- **Principle 6: Observability and Debugging.** `llm_usage_event`, `rag_audit`, `RagTrace`/`StageEvent` and `promptTemplateHash` must remain populated with the same semantics.
- **Principle 7: Security, Privacy, and Credential Management.** BYOK keys must never appear in logs or `toString`, so framework request/response logging stays off. Docs use synthetic data only.
- **Principle 8: Multi-Tenant Architecture.** The Hibernate `tenantFilter` is unchanged for JPA entities. The RAG equivalent is documented, not unified.
- **Principle 9: Freemium / Coin Monetization.** Billing, coin spend and refund-on-LLM-failure stay exactly as on `main`.
- **Principle 10: Full-Stack Modularity.** New code lives in `ai-chat` (and `backend` only where callers change) under the dedicated `lc4j` / `springai` packages.
- **Principle 11: Database Schema Evolution.** The default is no schema change. If one is strictly required, it lands identically on all three branches (REQ-012).
- **Principle 12: Async Jobs.** `@Async` ingestion, reindex and RAGAS evaluation keep their executors and transaction boundaries.
- **Principle 13: LinkedIn Compliance.** N/A, behavior unchanged.
- **Principle 14: Event-Driven Architecture.** `ContentChangedEventListener`, `ChatMessageEvent` and `LlmProviderFailureEvent` keep firing as today.
- **Principle 15: Migration Idempotency.** This applies only if REQ-012 forces a migration.
- **Principle 16: DEV-First Deploy Gating.** N/A, nothing is deployed in this feature.
- **Principle 17: Premium Feature-Flag Pattern.** N/A.
- **Principle 18: Cross-Tenant Query Exception.** The cross-tenant `purgeAll` / `deleteAll*` operations remain explicit, admin-only methods in both branches.

---

## The 3-Branch Model

| Branch | Role | AI plumbing |
|---|---|---|
| `main` | **Manual reference implementation.** It is the source of truth for product features. | Hand-rolled HTTP clients, `LlmRouterService`, native-SQL RAG, prompt-string guardrails |
| `impl/langchain4j` | Framework variant A | LangChain4j (BOM `dev.langchain4j:langchain4j-bom:1.22.0`). Stable modules are at `1.22.0` and beta modules at `1.22.0-beta32`. |
| `impl/spring-ai` | Framework variant B | Spring AI (BOM `org.springframework.ai:spring-ai-bom:1.1.8`). This is the newest line compatible with Boot 3.5; 2.x needs Boot 4 and is excluded. |

Both `impl/*` branches fork from the same `main` commit. All three branches are long-lived.

### BRANCH PARITY RULE (normative)

The three branches MUST be **functionally identical**. Only the AI plumbing differs. The behavior baseline is commit `c40dbcf` (the shared snapshot before this spec): every branch, `main` included, must behave exactly like it — same prompts and messages sent to the LLM, same persistence, same error codes, same telemetry rows. Refactors and seams that keep that behavior are fine. Where a framework default would change behavior, the branch bypasses the default (custom template, augmenter, injector, etc.) instead of accepting the difference; any residual delta is listed explicitly with its reason in COMPARISON.md. Concretely:

1. **Same functional behavior.** For the same inputs, with a deterministic fake model, every branch produces:
   - the same HTTP responses;
   - the same persisted rows: `chat_message`, `llm_usage_event`, `rag_audit`, billing ledgers;
   - the same events;
   - the same degraded and fallback behavior.
2. **Same public surface.** Identical REST endpoints, request/response DTOs (e.g. `ChatRequest`, `ChatResponse`, `RagTraceDto`), status codes, error mappings (`@LlmResilience`, 503 + `Retry-After`), configuration keys under `ai.*`, and environment variables.
3. **Same DB schema.** The Liquibase changelog set is byte-identical across branches. A change that is unavoidable lands on all three (REQ-012).
4. **Same framework-agnostic contract tests.** A shared test set lives in identical files on all three branches and must pass on every branch without edits. It exercises the seams callers use (system-prompt assembly, tenant scoping, JOB_POSTING exclusion, usage tracking, error mapping, degraded fallback, structured-output parsing). The existing domain tests are part of it.
5. **Only the AI plumbing differs.** Domain code stays untouched, except where a caller's injection point must change. That domain code includes:
   - billing, coins, free tier, quotas and the token cap;
   - audit persistence (`RagAuditService`, `LlmUsageTrackingService` persistence, `LlmTelemetryService`);
   - consent and forget-me;
   - BYOK key storage and encryption;
   - pricing;
   - entity serializers in `ContentChangedEventListener`;
   - the `GraphRagService` LadybugDB queries.

   Changes to domain code are minimal and listed in COMPARISON.md.
6. **No one-branch features.** A capability that `main` lacks may be added to a branch only if one of two things also happens:
   - it is added to all three branches (with `main` using a manual equivalent); or
   - it is explicitly marked as a **showcase-only, non-default** code path that public callers never reach. Token streaming falls under this rule (see REQ-010).
7. **No one-branch fixes.** Pre-existing quirks are either kept everywhere or fixed everywhere. Examples:
   - `beyond_work.absent_block` is never rendered;
   - test mode is client-decided on the public chat;
   - `LlmClientAdapter` drops `actionType`;
   - profile chat has no token cap.

---

## Concern Matrix

Each concern below MUST have a clearly located implementation on each branch. Package roots:
- LangChain4j: `com.interviewme.aichat.lc4j.<concern>`
- Spring AI: `com.interviewme.aichat.springai.<concern>`

| # | Concern | `main` (manual reference) | `impl/langchain4j` (idiomatic target) | `impl/spring-ai` (idiomatic target) | Package suffix |
|---|---|---|---|---|---|
| C1 | **Model access: multi-provider** | `LlmClient` + `OpenAi/Claude/Gemini/OllamaLlmClient`, `LlmClientRegistry`, `ai.extra-providers.*` | `ChatModel` beans built manually (`OpenAiChatModel`, `AnthropicChatModel`, `GoogleAiGeminiChatModel`, `OllamaChatModel`), held in a named `Map<String, ChatModel>` registry. No LangChain4j Spring Boot starters. | `ChatModel` beans built manually (`OpenAiChatModel`, `AnthropicChatModel`, `OllamaChatModel`; Gemini through `spring-ai-google-genai` or Gemini's OpenAI-compatible endpoint). Built-in auto-config is disabled (`spring.ai.model.chat=none`, `spring.ai.model.embedding=none`). | `.model` |
| C2 | **OpenAI-compatible proxy** (claude-proxy :3457/v1) | `OpenAiLlmClient` with a custom base URL, `OpenAiCompatibleLlmClient` | `OpenAiChatModel.builder().baseUrl(..)` | `OpenAiApi.builder().baseUrl(..)` → `OpenAiChatModel` | `.model` |
| C3 | **BYOK (per-user key)** | `ByokAwareLlmRouter` + `ByokLlmClientFactory` (a duplicated RestClient copy) | Per-call model builders with `.apiKey(k)`. The factory is replaced; orchestration (cap, tenant check, test-result recording) is kept. | Per-call `OpenAiApi`/`AnthropicApi` + model built per call (optionally cached by user and config hash). Orchestration is kept. | `.byok` |
| C4 | **Resilience / routing / failover / gate** | `LlmRouterService` (Semaphore gate, weighted round-robin, single-pass failover), `LlmErrorClassifier`, `LlmUnavailableException` | A routing **decorator `ChatModel`** carrying the gate, load balancing, failover and fake short-circuit. The classifier maps `dev.langchain4j.exception.*`. `maxRetries(0)`. | A routing `ChatModel`, or a custom `CallAdvisor` chain (gate / fake / usage). The classifier maps `TransientAiException` / `NonTransientAiException`. Retries are disabled (`spring.ai.retry.max-attempts=1`). | `.routing` |
| C5 | **Embeddings** | `EmbeddingClient` (`OllamaEmbeddingClient`, `OpenAiEmbeddingClient`); callers add nomic prefixes themselves. The OpenAI request body is `{model, input}` — no `dimensions` parameter. | `EmbeddingModel` (`OllamaEmbeddingModel` / `OpenAiEmbeddingModel`), prefixes applied explicitly, request identical to `main` (no `dimensions`) | `EmbeddingModel` (`OllamaEmbeddingModel` / `OpenAiEmbeddingModel`), prefixes applied explicitly, request identical to `main` (no `dimensions`) | `.embedding` |
| C6 | **Ingestion / chunking** | `EmbeddingService` + `ChunkingService` (parents of 2000 chars / overlap 100 without embeddings, children of 500 / 50), native upsert | `DocumentSplitter` (custom parent-child) + `EmbeddingStoreIngestor` (a transformer adds tenant metadata and the `search_document:` prefix) | `DocumentTransformer` (custom parent-child `TextSplitter`) + an ETL pipeline into `VectorStore.add` | `.ingestion` |
| C7 | **Vector retrieval with TENANT ISOLATION** | Native SQL `WHERE tenant_id=:t AND content_type <> 'JOB_POSTING'` on `content_embedding` / `document_chunk` | A custom `EmbeddingStore<TextSegment>` adapter over the existing tables, plus `EmbeddingStoreContentRetriever.dynamicFilter(q -> tenant_id == t AND content_type != JOB_POSTING)`. The tenant comes from real query metadata, never by abusing `chatMemoryId`. | A custom `VectorStore` adapter over the existing tables, plus `VectorStoreDocumentRetriever` with a `FilterExpression` (`tenant_id == t && content_type != 'JOB_POSTING'`) passed through the advisor context. | `.retrieval` |
| C8 | **Hybrid lexical (BM25) + RRF** | `HybridRetrievalService` (4 lanes, RRF k=60, parent expansion) | A custom BM25 `ContentRetriever` (native tsquery SQL, kept) + `DefaultQueryRouter` (all lanes) + `ReciprocalRankFuser` in `DefaultContentAggregator`. Parent expansion runs as a post-step. | A custom BM25 `DocumentRetriever` (native SQL, kept) + a custom RRF `DocumentJoiner`. Parent expansion runs as a `DocumentPostProcessor`. | `.retrieval` |
| C9 | **Query transformation** (multi-query, HyDE) | `MultiQueryExpander`, `HyDEService` (LLM side-calls, off by default) | `ExpandingQueryTransformer` (n=3, original kept) + a custom HyDE `QueryTransformer` | `MultiQueryExpander` (`numberOfQueries=3`, `includeOriginal=true`) + a custom HyDE `QueryTransformer` | `.query` |
| C10 | **Query routing** | `QueryRoutingConfig` with `LanguageModelQueryRouter` over 7 per-`ContentType` retrievers (fallback path; bypasses the router) | `LanguageModelQueryRouter`, routed through the registered and tracked `ChatModel` (gate, usage, fake), in the same fallback position | No `QueryRouter` exists: a custom `DocumentRetriever` classifies via `ChatClient...entity(enum list)`, then applies `content_type IN [...]`. The asymmetry is documented. | `.routing` (query router sub-package `.query.routing`) |
| C11 | **Re-ranking / contextual compression** | `ReRankingService` (LLM as cross-encoder, regex scores, RRF fallback, `ai.rag.rerank-provider`), `ContextualCompressionService` | `ReRankingContentAggregator` with a custom LLM-backed `ScoringModel`. Compression is a custom aggregator/injector step (`CompressingQueryTransformer` compresses the query, not the documents, so it is not used for this). | Custom `DocumentPostProcessor`s for rerank and compression (Spring AI core ships no reranker) | `.rerank` |
| C12 | **RAG orchestration + strategies + trace** | `RagService` fallback chain (ADVANCED_FULL → HYBRID_GRAPH(_RERANK) → HYBRID → QUERY_ROUTING → SIMPLE), `RagStrategy`, `RagOptions`, `RagTrace` / `StageEvent` | `DefaultRetrievalAugmentor` per `RagStrategy` (`Map<RagStrategy, RetrievalAugmentor>`), a custom `ContentInjector` keeping CONTEXT in the system prompt, and decorated components feeding `RagTrace` | `RetrievalAugmentationAdvisor` per strategy, a custom `QueryAugmenter` keeping CONTEXT in the system prompt, and components feeding `RagTrace` | `.rag` |
| C13 | **System prompts / templates** | `rag-instructions.json` assembled by `StringBuilder` in fixed order, with Spec 045 toggles, the experimental block and a user-turn sandwich reminder. `AiPromptDefaults` / `AiPromptResolverService` for 3 wired slots. Inline prompts elsewhere. | `PromptTemplate` / `SystemMessageProvider` rendering from `rag-instructions.json` (still the source, so `promptTemplateHash` is unchanged). `@SystemMessage` on AiServices interfaces for the non-chat callers. | `PromptTemplate` / `SystemPromptTemplate` rendering from `rag-instructions.json`, plus `ChatClient.system(..)` for the non-chat callers | `.prompt` |
| C14 | **Input + output guardrails** | Prompt text only (scope, blocked topics, personal data, off-topic, identity, beyond-work, anti-injection, context-only, no-markdown + the sandwich `user_turn_reminder`); the model validates. `JobPostingAiService.sanitizeSeedContext` | Same prompt text, rendered from `rag-instructions.json`. `InputGuardrail` / `OutputGuardrail` are **documented only** in COMPARISON.md, not wired. | Same prompt text, rendered from `rag-instructions.json`. `CallAdvisor` / `SafeGuardAdvisor` are **documented only** in COMPARISON.md, not wired. | `.prompt` (no runtime `.guardrail` package) |
| C15 | **Chat memory / history** | Manual history window (last N, FAILED turns skipped, `freshContext`), loaded from `chat_message` | `ChatMemoryProvider` → `MessageWindowChatMemory` over a custom read-only `ChatMemoryStore` backed by `chat_message` | `MessageChatMemoryAdvisor` over a custom `ChatMemoryRepository` backed by `chat_message` | `.memory` |
| C16 | **Streaming** | None at token level. The SSE endpoint streams `StageEvent`s, then the whole message (test mode). | Same blocking public path. Optional showcase: `StreamingChatModel` / `TokenStream` (REQ-010). | Same blocking public path. Optional showcase: `ChatClient.stream().content()` (REQ-010). | `.streaming` |
| C17 | **Token usage / telemetry / cost** | `LlmUsageTrackingService` (REQUIRES_NEW), `LlmPricingService`, `OpenAiUsage` normalisation, `LlmUsageContext` thread-local, `PromptHash`, `TokenEstimator` | `ChatModelListener` → `LlmUsageTrackingService`, reading `TokenUsage` and keeping the `OpenAiUsage` normalisation | A `CallAdvisor` and/or `ObservationHandler` → `LlmUsageTrackingService`, reading `Usage` and keeping the normalisation | `.telemetry` |
| C18 | **Structured output (non-chat callers)** | Fence-strip and regex JSON parsing in LinkedInAnalysis/Draft, Salary, JobPosting, SkillExtraction, JudgeClient; `[FIT_SCORE:]` tag regex in JobFit | AiServices with typed record returns (format instructions placed in the prompt; the proxy ignores `response_format`) | `ChatClient...call().entity(Record.class)` (`BeanOutputConverter`) | `.structured` |
| C19 | **Fake model for tests / chaos harness** | `FakeLlmClient` / `FakeLlmHolder` / `FakeLlmBehavior` inside the router; `X-Test-Llm-Behavior` header | A `FakeChatModel` + `FakeEmbeddingModel` implementing the framework interfaces. The routing decorator consults `FakeLlmHolder`. | A fake `ChatModel` / `EmbeddingModel`. A short-circuit `CallAdvisor` consults `FakeLlmHolder`. | `.fake` |
| C20 | **Legacy prompt-only port** | common `LlmClient` + sboot `LlmClientAdapter` (used by LinkedInAnalysis/Draft) | Removed. The callers use an AiServices interface. | Removed. The callers use `ChatClient`. | `.structured` |
| C21 | **Health / resilience contract** | `LlmHealthIndicator` (base-URL reachability), `LlmResilienceContractValidator` (detects LLM-reaching controllers by router type) | Kept. The validator learns the new entry-point types so it never passes vacuously. | Kept. The validator learns the new entry-point types. | `.routing` |

**Concerns that stay custom in both branches** (and COMPARISON.md must say so explicitly):
- Postgres full-text (BM25) retrieval;
- parent-child chunk expansion;
- HyDE;
- LLM-based reranking;
- document compression;
- GraphRAG over LadybugDB;
- the multi-provider registry and weighted load balancing / failover;
- pricing;
- `OpenAiUsage` normalisation;
- the RagTrace data model.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: Compare a RAG service side by side

**Actor:** Owner
**Goal:** See how the same hybrid RAG retrieval (vector + BM25 + RRF + rerank, tenant-scoped) is written in each framework.
**Preconditions:** All three branches exist and are green.

**Steps:**
1. The owner opens COMPARISON.md § RAG.
2. The doc links the class on each branch:
   - main: `HybridRetrievalService` / `BasicHybridRerankRagService`;
   - LangChain4j: `aichat.lc4j.rag.*`;
   - Spring AI: `aichat.springai.rag.*`.
3. The doc shows trimmed snippets in three columns and a short verdict (lines of code, custom vs stock pieces, testability).
4. The owner checks out each branch and runs the twin unit test (same synthetic two-tenant fixture) to see identical ranked output.

**Success Criteria:**
- The three implementations are located in under 1 minute from the doc.
- The twin tests assert the same ordered result on the same synthetic fixture.

#### Scenario 2: Compare guardrails

**Actor:** Owner
**Goal:** See how the guardrails are expressed. On all three branches they are prompt text only (the `rag-instructions.json` blocks plus the sandwich reminder) and the model is the validator; COMPARISON.md shows, as documentation, how the same rules *could* be wired with LangChain4j `InputGuardrail`/`OutputGuardrail` or Spring AI `CallAdvisor`/`SafeGuardAdvisor`, and why they are not (cost of an extra classifier per turn, over-blocking).

**Steps:**
1. Open COMPARISON.md § Guardrails.
2. Read the per-guardrail table: which prompt block carries it, and what the framework API would add (block / rewrite / re-prompt) and cost.
3. Run the system-prompt golden contract test on each branch.

**Success Criteria:**
- The system prompt and the outgoing message list are byte-identical on all three branches for the same synthetic inputs (golden test + LLM payload parity).
- No branch blocks, classifies, redacts or rewrites anything in the request path.

#### Scenario 3: Compare system prompts

**Actor:** Owner
**Goal:** See how the profile-chat system prompt is assembled, with its order and toggles, in each framework.

**Steps:**
1. Open COMPARISON.md § System prompts.
2. Run the shared golden-snapshot test, which passes unchanged on all three branches.

**Success Criteria:**
- The assembled prompt for each synthetic fixture and each toggle combination is byte-identical across branches.
- `promptTemplateHash` is identical across branches.

#### Scenario 4: Read the analysis and decide

**Actor:** Owner (and repo readers)
**Goal:** Get a reasoned recommendation of which framework is better overall and per concern.

**Steps:**
1. Read COMPARISON.md § Verdict.

**Success Criteria:**
- Each concern C1–C21 has a winner or a "tie", with a one-line reason.
- Known framework gaps are listed (Spring AI: no QueryRouter, no first-class guardrail API, no RRF joiner; LangChain4j: beta pgvector module, guardrail API maturity).
- There is a migration-cost estimate for adopting each on `main`.

#### Scenario 5: Keep the branches in sync

**Actor:** Owner or an AI agent
**Goal:** Ship a feature on `main` and mirror it on the impl branches.

**Steps:**
1. Follow the replication rule in CLAUDE.md / AGENTS.md (REQ-011).

**Success Criteria:**
- After sync, all three branches pass the shared contract tests.

### Edge Cases

- **Public chat with no `TenantContext`.** The tenant comes from the profile slug. Framework retrievers MUST receive the tenant explicitly, not from the thread-local.
- **Empty retrieval.** The empty-context fallback text and the `"No specific information available."` sentinel MUST be identical. Spring AI's `ContextualQueryAugmenter` empty-context template must be configured to produce the same output, or be replaced.
- **Compression returns empty or `"No relevant information found."`.** Fall back to the raw context, as on main.
- **Provider error types.** LangChain4j and Spring AI exceptions must be classified into the same `LlmErrorCategory` and wrapped in `LlmUnavailableException`. If they are not, refunds, the degraded response and failover alerts break.
- **Bogus usage from claude-proxy.** Normalisation via `OpenAiUsage` / `TokenEstimator` must still apply.
- **Sandwich reminder.** It is appended to the outgoing last user turn only and MUST NOT be stored in chat memory.
- **FAILED assistant turns.** They are excluded from history in every branch.
- **`freshContext=true`.** Only the current question is sent.
- **Fake harness active.** It short-circuits the provider but still records usage, and suppresses failure events.
- **BYOK.** When the user has no config, the call falls back to the platform router. When the monthly cap is exceeded, the same exception is raised.

---

## Functional Requirements

### Core Capabilities

**REQ-001: Branch creation**
- **Description:** Create `impl/langchain4j` and `impl/spring-ai` from the same `main` commit (after the parity-test preparation in REQ-006 lands on `main`).
- **Acceptance Criteria:**
  - `git merge-base impl/langchain4j impl/spring-ai` equals a `main` commit that contains the shared contract tests.
  - Each branch's `CLAUDE.md` / `AGENTS.md` names the branch's role.

**REQ-002: Idiomatic LangChain4j implementation**
- **Description:** Every concern C1–C21 is implemented with LangChain4j abstractions where they exist, under `com.interviewme.aichat.lc4j.*`. The dependency stack is:
  - `langchain4j-bom:1.22.0`;
  - the modules `langchain4j`, `-open-ai`, `-anthropic`, `-google-ai-gemini` and `-ollama`, all at the same version;
  - no Spring Boot starters.

  Hand-rolled HTTP provider clients and `ByokLlmClientFactory`'s RestClient copies are removed.
- **Acceptance Criteria:**
  - No class under `aichat.client` issues raw provider HTTP calls.
  - Every LLM call, including query routing, goes through the tracked and gated path.
  - Every model has `maxRetries` set explicitly, and request/response logging is disabled.

**REQ-003: Idiomatic Spring AI implementation**
- **Description:** Every concern C1–C21 is implemented with Spring AI abstractions where they exist, under `com.interviewme.aichat.springai.*`, on `spring-ai-bom:1.1.8`. Provider and vector-store auto-configuration is disabled or overridden so the named multi-provider registry and the existing tables are used. Hand-rolled provider clients are removed.
- **Acceptance Criteria:**
  - The Spring context does not create auto-configured `ChatModel`, `EmbeddingModel` or `VectorStore` beans that conflict with the registry.
  - Spring AI retry is disabled.
  - Every LLM call goes through the tracked and gated path.

**REQ-004: Branch parity**
- **Description:** Enforce the BRANCH PARITY RULE.
- **Acceptance Criteria:**
  - `git diff main impl/<x> -- src/sboot/src/main/resources/db/changelog` is empty, unless REQ-012 applies.
  - Controller and DTO classes are identical across branches (`git diff` over `**/controller/**` and `**/dto/**` shows no changes except imports, if any are unavoidable, each one justified in COMPARISON.md).
  - The shared contract tests (REQ-006) are byte-identical and green on all three branches.

**REQ-005: Each concern clearly located**
- **Description:** Each concern has a single entry class (or a small, named set of classes) in its package (see the Concern Matrix). COMPARISON.md links them per branch.
- **Acceptance Criteria:**
  - For every row C1–C21, COMPARISON.md lists the file path on each of the three branches.

**REQ-006: Framework-agnostic contract tests (prepared on `main` first)**
- **Description:** Add the missing parity tests to `main` before forking, so both branches inherit them. The tests are:
  - **System-prompt golden snapshot.** It pins the block order (ROLE → PROFILE → INSTRUCTIONS → GUARDRAILS → ADDITIONAL RULES → CONTEXT → FINAL SCOPE CHECK → experimental block), each Spec 045 toggle key, and the sandwich reminder on the last user turn only. It goes through a package-visible or extracted prompt-assembly seam.
  - **RAG tenant isolation.** A two-tenant synthetic fixture; tenant A never sees tenant B's content.
  - **JOB_POSTING exclusion** in candidate chat.
  - **Empty-context fallback text.**
  - **Error classification → `LlmUnavailableException` → degraded response + refund.**
  - **Usage tracking** is invoked once per LLM call, with normalised tokens and the prompt hash.
  - **Structured-output parsing** for each non-chat caller, with synthetic responses.
  - **History window semantics** (N, FAILED skipped, `freshContext`).

  Each branch then supplies its own implementation behind the seam. Framework-specific wiring tests are additional and live in branch-specific test packages.
- **Acceptance Criteria:**
  - The contract tests pass on `main`, `impl/langchain4j` and `impl/spring-ai` without modification.
  - None of them requires Docker.

**REQ-007: Tenant isolation proven per branch**
- **Description:** Every retriever, store adapter and ingestion path applies `tenant_id` and (for candidate chat) `content_type != JOB_POSTING`. Concretely:
  - LangChain4j uses a `Filter` / `dynamicFilter`.
  - Spring AI uses a `FilterExpression`.

  A retriever built without a filter must be impossible, or must fail a test.
- **Acceptance Criteria:**
  - Each branch has a unit test that asserts the filter object produced for a synthetic query equals `tenant_id == X AND content_type != 'JOB_POSTING'`.
  - Each branch has a two-tenant in-memory store test (LangChain4j `InMemoryEmbeddingStore`, Spring AI `SimpleVectorStore`, or the branch's adapter over a fake repository).
  - COMPARISON.md contrasts this with the Hibernate `tenantFilter` (`TenantFilterAspect`), which does not apply to native or vector queries on any branch.

**REQ-008: Observability parity**
- **Description:** `llm_usage_event`, `rag_audit`, `RagTrace` (stage names `multiQuery`, `hyde`, `lexical`, `vector`, `rerank`, `graph`, `compression`, `llmAnswer`), `StageEvent` streaming, `promptTemplateHash` and `LlmCompletionResult` (the exact request sent, plus `LlmSource`) keep the same semantics.
- **Acceptance Criteria:**
  - The existing tests `RagTraceTest`, `RagAuditServiceTest`, `RagEvalRunnerTest`, `LlmUsageTrackingServiceTest` and `PromptHashTest` pass on every branch.

**REQ-009: Structured output parity for non-chat callers**
- **Description:** Both branches use framework structured output for the non-chat callers:
  - LinkedInAnalysis and LinkedInDraft;
  - SalarySuggestion;
  - JobPostingAi;
  - SkillExtraction;
  - the RAGAS JudgeClient.

  The validation rules stay the same (salary bounds, fallback on parse failure, `null` = not measured for the judge). Because the production proxy ignores `response_format`, format instructions are carried in the prompt. Main keeps its manual parsing. The same synthetic responses must produce the same domain objects on all three branches.
- **Acceptance Criteria:**
  - The existing service tests (`SalarySuggestionServiceTest`, `JobPostingAiServiceTest`, `LinkedInAnalysisServiceTest`, `JudgeClientTest`) pass or are ported 1:1.
  - The contract parsing tests pass.

**REQ-010: Streaming stays blocking (showcase optional)**
- **Description:** Public endpoints stay blocking on all branches. Each impl branch MAY include a non-wired showcase class demonstrating token streaming (`TokenStream` / `ChatClient.stream()`), with a unit test against a fake streaming model, provided both branches do it.
- **Acceptance Criteria:**
  - No public endpoint behavior changes.
  - If a showcase exists on one impl branch, it exists on the other.

**REQ-011: Replication / maintenance rule documented**
- **Description:** Add a "Branch model & replication" section to `CLAUDE.md` and `AGENTS.md` (on all three branches, with identical text). It covers:
  - The three branches and their roles.
  - The parity rule, summarized with a link to this spec.
  - **A change to a feature on any branch MUST be mirrored on the other two**, in the same PR batch or a tracked follow-up, before any of them is tagged.
  - **Syncing main into the impl branches.** Use `git checkout impl/<x> && git merge main` (merge, not rebase, because the branches are long-lived and shared). Resolve conflicts in AI plumbing by re-implementing the change idiomatically. Run `./gradlew :sboot:bootJar -x test` and the unit test suite, then push.
  - Changes made on an impl branch that are not plumbing (e.g. a domain bug fix) are made on `main` first, then merged down.
  - Contract tests are edited only on `main`.
  - Where each concern lives (link to the Concern Matrix and COMPARISON.md).
  - The data rule (synthetic examples only).
- **Acceptance Criteria:**
  - The section is present and identical in `CLAUDE.md` and `AGENTS.md` on all three branches.

**REQ-012: Schema changes only if strictly required, and identical**
- **Description:** The default design reuses the existing `content_embedding` / `document_chunk` tables through custom `EmbeddingStore` / `VectorStore` adapters. If a branch truly needs a schema change (e.g. a stock store table), it is added as an idempotent Liquibase changeset (Principle 15) on **all three** branches, and `main` ignores the unused table.
- **Acceptance Criteria:**
  - The changelog directories are identical across branches.
  - Any new changeset has `<preConditions onFail="MARK_RAN">` and `<rollback>`.

**REQ-013: Comparison deliverable**
- **Description:** Write `docs/ai-frameworks/COMPARISON.md` (identical on all three branches). It contains:
  1. A summary verdict.
  2. Per-concern sections C1–C21, each with:
     - file links on each branch;
     - trimmed side-by-side snippets;
     - LOC and custom-vs-stock counts;
     - testability notes;
     - a verdict.
  3. Deep dives: the RAG service, guardrails, system prompts, routing, and multi-tenant filtering (Hibernate filter vs metadata filter).
  4. Framework gaps and the workarounds used.
  5. Dependency and version notes (BOMs, Jackson/pgjdbc alignment, beta modules, Spring AI 1.x vs 2.x / Boot 4).
  6. Migration cost and risk of adopting either framework on `main`.
  7. Recommendation.

  Examples are synthetic only.
- **Acceptance Criteria:**
  - Every concern has a verdict.
  - No real names, employers, emails or transcripts appear in the doc.
  - Every snippet compiles on its branch.

**REQ-014: Prompt-only guardrails on all branches (REVERSED in 1.1.0)**
- **Description:** Guardrails live ONLY as prompt text: the `rag-instructions.json` blocks assembled into the system prompt (with the Spec 045 test-mode toggles) and the sandwich `user_turn_reminder` appended to the outgoing last user turn. The model validates. This is a deliberate product decision (cost + over-blocking), so on every branch there is **no** pre-emptive blocking, input classifier, regex PII redaction or output rewriting in the request path beyond what `main` itself does. (Since v1.98.0 `main` has one: the Spec 059 Jev guard, a TypeSafe HTTP classifier on input and output that runs only in test mode and is inert unless configured. Both impl branches inherit it unchanged; it is not a framework guardrail.)
  - `main`: `ProfileChatPromptAssembler` (moved verbatim from `ChatService`) is the only guardrail surface.
  - LangChain4j / Spring AI: the same text rendered through the framework's template mechanism. The framework guardrail APIs (`InputGuardrail` / `OutputGuardrail`; `CallAdvisor` / `SafeGuardAdvisor`) are **documented** in COMPARISON.md as the alternative, but not wired into any runtime path.
  - The 1.0.0 "shared guardrail policies" (`com.interviewme.aichat.guardrail.policy.*`, C-007) are removed from all branches, together with their tests and the contract tests that asserted enforcement.
- **Acceptance Criteria:**
  - No class under `com.interviewme.aichat.guardrail.policy` (or any framework guardrail/advisor that blocks or rewrites) exists in a runtime path on any branch.
  - The system prompt golden test and the LLM payload parity run show byte-identical prompts and messages vs baseline `c40dbcf`.
  - Trace warnings and `llm_usage_event` rows contain nothing guardrail-specific beyond what `c40dbcf` wrote (`guardrailsDisabled:*`, `experimentalGuardrail`).

---

## Success Criteria

1. **Both branches compile.**
   - Measurement: `cd src && ./gradlew :sboot:bootJar -x test` exits 0 on `impl/langchain4j` and on `impl/spring-ai`.
2. **The FULL test suite is green on all three branches, Docker tests included.**
   - Measurement: `./gradlew test` (no `-PexcludeDocker`) exits 0 on every branch, run through the docker wrapper (`sudo -n -u unando -g docker env HOME=/home/unando PATH="$PATH" ...`). Every test that passes on baseline `c40dbcf` passes; none is deleted or `@Disabled` to go green. `-PexcludeDocker` (tag `docker`) stays available as a fast inner loop only; it is not a gate. Testcontainers use the exact image tag `pgvector/pgvector:0.8.6-pg18-bookworm`.
3. **No new test needs Docker.**
   - Measurement: no new test class extends `AbstractIntegrationTest` or imports `org.testcontainers`. Fakes and in-memory stores carry the verification.
4. **Parity holds.**
   - Measurement: the shared contract tests are byte-identical and green on all three branches.
   - Measurement: the DB changelog, controller and DTO diffs against `main` are empty (or justified).
5. **Each concern is located.**
   - Measurement: every C1–C21 row maps to an existing class under `com.interviewme.aichat.lc4j.*` / `com.interviewme.aichat.springai.*`, as linked in COMPARISON.md.
6. **Comparison delivered.**
   - Measurement: `docs/ai-frameworks/COMPARISON.md` exists on all branches, with a verdict per concern and an overall recommendation.
7. **Replication rule documented.**
   - Measurement: the "Branch model & replication" section is present in `CLAUDE.md` and `AGENTS.md` on all three branches.
8. **Behavior equals baseline `c40dbcf` (verification strategy).** All four are run per branch against the baseline:
   - full docker test suite (criterion 2);
   - **LLM payload parity**: the exact requests sent to the LLM endpoint (system prompt, messages, model, requestKind-driven usage rows) for a fixed synthetic scenario set are captured and diffed against `c40dbcf`;
   - **local E2E**: the Playwright smoke + chat specs against a local stack of the branch (`--workers=1|2`);
   - **Spec 052 eval**: the guardrail eval on the local stack, compared with the `c40dbcf` result (no statistically meaningful regression).
   - The harness lives in `tooling/ai-parity/` (README there); artifacts in `/tmp/claude-1001/ai-parity/<label>/`. Only one local stack runs at a time (`flock /tmp/claude-1001/ai-parity-stack.lock`); the shared claude-proxy gets at most 2 concurrent requests.
   - **Embeddings rule (owner requirement).** The test scenarios are fixed, so the embedding of a given text is always the same vector. Day-to-day runs (scenario/payload parity, local E2E, Spec 052 eval, any Gradle test) do NOT call ollama for a text already seen: embeddings go through the embedding cassette in `tooling/ai-parity/` (the record-proxy embedding layer). Only a new text (new test, new words) reaches ollama, and its vector is then appended to the cassette. The live check against real ollama runs only in GitHub Actions (on merge / manual dispatch). Gradle tests use no embedding endpoint at all (fakes / in-memory stores).
9. **No raw provider HTTP on the impl branches.**
   - Measurement: a grep for `RestClient` in `ai-chat/.../client` and `byok/service/ByokLlmClientFactory` on the impl branches finds no provider calls.

---

## Key Entities

No new persistent entities. Existing ones are reused unchanged:
- `content_embedding` and `document_chunk`, the vector and lexical stores accessed through framework adapters;
- `chat_message`, the backing store for framework chat memory, read-only from the memory abstraction;
- `llm_usage_event` and `rag_audit`;
- `ai_prompt_override`;
- `user_llm_config`.

Metadata keys exposed to the frameworks: `tenant_id` (Long), `content_type` (String), `content_id` (Long), `parent_chunk_id` (Long, nullable), `chunk_index` (Integer), `source` (`content_embedding` | `document_chunk`).

---

## Dependencies

### Internal Dependencies

- Specs 037 (fake LLM harness), 038 (LLM resilience contract), 045 (guardrail toggles), 046 and 047 (HyDE, rerank), 048 (routing and resilience), 049 (telemetry and cost), 050 (eval loop, prompt hash) and 052 (guardrail eval). Their behavior is preserved.
- The `rag-instructions.json` schema and `BeyondWorkContextTest` key checks.

### External Dependencies

- LangChain4j `1.22.0` (BOM), currently `1.11.0` in `ai-chat/build.gradle.kts`. All modules move together.
- Spring AI `1.1.8` (BOM). It is the 1.x maintenance line; Spring AI 2.x needs Spring Boot 4 / Spring Framework 7.
- Version alignment with the Spring Boot 3.5.16 BOM. Jackson is pinned to 2.21.4 and pgjdbc to 42.7.11; the framework artifacts ask for newer versions. This must be checked with `:ai-chat:dependencyInsight`.

---

## Assumptions

1. Docker / Testcontainers is available through the docker wrapper (the build user is not in the `docker` group). New contract tests still prefer fakes and in-memory stores; the existing Testcontainers suite is part of the gate.
2. Reusing the existing tables through custom store adapters is preferred over stock `PgVectorEmbeddingStore` / `PgVectorStore` tables, because it keeps schema parity and the BM25 lanes. COMPARISON.md shows how the stock stores would be configured, as reference.
3. The claude-proxy ignores `response_format`, `max_tokens` and `temperature`, and reports unreliable usage. The branches must not depend on any of them.
4. LangChain4j's guardrail API (present since 1.1.0) is usable in 1.22.0. Any experimental status is noted in COMPARISON.md.
5. Nothing is deployed. Runtime behavior is verified on a local stack only (local E2E, LLM payload parity, Spec 052 eval), using the shared claude-proxy read-only under the concurrency limits above, and ollama only through the embedding cassette (new texts only).

---

## Out of Scope

1. Deploying any branch (DEV or PROD), building Docker images, or bumping the app version for release.
2. Frontend changes of any kind.
3. DB schema changes, unless strictly required (REQ-012), and then identical on all branches.
4. Changing public API contracts, DTOs, error codes or configuration keys.
5. Fixing pre-existing quirks on only one branch. This includes the client-decided test mode on the public chat, `absent_block` never being rendered, the `LlmClientAdapter` `actionType` drop and the missing profile-chat token cap. Such fixes, if wanted, are a separate spec applied to all branches.
6. Token streaming on public endpoints.
7. Replacing GraphRAG / LadybugDB, the RAGAS metric implementation, billing, or BYOK key encryption.
9. Porting the 16 unused `AiPromptDefaults` slots beyond keeping their text. Only JOB_DESCRIPTION, LINKEDIN_POST_DRAFT and LINKEDIN_PROFILE_SCORER plus the profile chat are compared.

---

## Security & Privacy Considerations

### Security Requirements

- BYOK keys never appear in logs, exceptions or `toString`. Framework request/response logging stays disabled (LangChain4j `logRequests/logResponses=false`; Spring AI without `SimpleLoggerAdvisor` on BYOK calls).
- Per-call BYOK model caches (if any) are keyed by a hash, never by the raw key, and are bounded.
- Tenant isolation in RAG is enforced by mandatory filters and proven by tests (REQ-007).

### Privacy Requirements

- **Data rule.** This repository is read by outsiders. COMPARISON.md, test fixtures, snippets and commit messages use **synthetic data only**. No real visitor transcripts, names, employers or emails may appear, and nothing may be derived from `rag_audit`, `chat_message`, `visitor` or the files under `specs/052-*`.
- Run the data-exposure review before publishing the branches to the shared remote.

---

## Error Handling

**ERROR-001: Provider failure (rate limit, auth, 5xx, timeout).**
- **User Experience:** Identical to main. Profile chat returns a degraded `ChatResponse` (no 5xx) and refunds the coin. `BUBBLE_503` endpoints return 503 + `Retry-After`.
- **Recovery Path:** On the routed path, single-pass failover to the next provider. Framework built-in retries are disabled so latency and gate hold time do not multiply.

**ERROR-002: Structured-output parse failure.**
- **User Experience:** The same fallback as main: raw content, `null` = not measured, or graceful fallback for job posting.
- **Recovery Path:** No automatic re-prompt unless added on all branches.

**ERROR-003: Embedding / store failure during ingestion.**
- **User Experience:** None (async). Logged, as today.
- **Recovery Path:** Admin reindex.

---

## Testing Scope

### Test Categories

**Functional Testing (all branches, no Docker):**
- Shared contract tests (REQ-006).
- Per-branch wiring tests, each paired with its twin on the other branch:
  - the provider registry builds the right model per `ai.*` config, and nothing is built when keys are absent;
  - the routing decorator / advisor applies the gate, failover and fake short-circuit;
  - the error classifier maps framework exceptions;
  - the usage listener / advisor records normalised usage;
  - the tenant filter is always present;
  - hybrid RRF ordering on a synthetic fixture;
  - the rerank fallback to RRF order;
  - the multi-query and HyDE transformers;
  - query routing with a deterministic fake;
  - chat memory over a fake `chat_message` repository (FAILED skipped, reminder not stored);
  - prompt-only guardrails (golden prompt + reminder placement; no enforcement in the request path);
  - structured output per caller;
  - the BYOK per-call model build with no key in `toString`.
- Twin tests `LangChain4jHybridRerankRagServiceTest` and `SpringAiHybridRerankRagServiceTest`, mirroring `BasicHybridRerankRagServiceTest`.
- The existing ai-chat, backend and sboot unit tests (router, fake harness, resilience validator, usage, pricing, RAG trace, RAGAS, chat fallback, salary, job posting, LinkedIn).

**User Acceptance Testing:**
- The owner reads COMPARISON.md and follows Scenarios 1–4.
- The owner performs one sync of `main` into both impl branches, following the documented procedure (Scenario 5).

**Edge Case Testing:**
- Two-tenant leak attempt; JOB_POSTING exclusion; empty retrieval sentinel; compression sentinel; bogus proxy usage; FAILED-turn history; `freshContext`; BYOK without config / cap exceeded; fake harness OK/UNAVAILABLE/TIMEOUT/GARBAGE/SLOW.

---

## Clarifications Needed

1. **Guardrails (REQ-014) — RESOLVED (1.1.0).** Prompt-only everywhere. The owner rejected code-level guardrails: the prompt-only design is deliberate (cost + over-blocking), and `main`'s behavior must not change. The impl branches re-host the existing prompt blocks; framework guardrail APIs are documentation only.
2. **`LinkedInAnalysisService` tenant/requestKind on `@Async`.** The legacy adapter drops `actionType` and may lose `TenantContext` on the async thread. Default: preserve current behavior on all branches and record it as a known quirk in COMPARISON.md.

---

## Notes

- **Asymmetries to call out honestly in COMPARISON.md:**
  - Spring AI 1.1.8 has no `QueryRouter`, no first-class guardrail API (only `SafeGuardAdvisor` plus custom advisors), no RRF joiner and no reranker.
  - LangChain4j's pgvector module and Spring starters are beta. LangChain4j's `CompressingQueryTransformer` compresses queries, not documents.
  - Neither framework ships Postgres full-text retrieval, HyDE, or LLM-as-reranker.
- **Prompt placement is load-bearing.** The claude-proxy flattens system + history into one prompt. Default framework context injection (LangChain4j `DefaultContentInjector`, Spring AI `ContextualQueryAugmenter`) puts CONTEXT into the user message. Both branches use a custom injector / augmenter to keep CONTEXT inside the system prompt, before the FINAL SCOPE CHECK.
- **`LlmUsageContext` is a thread-local.** It stays valid because public paths remain blocking. On Spring AI, the advisor context is the cleaner carrier and is used where possible.
- **Didactic template.** `aichat/service/reference/BasicHybridRerankRagService` is the model for the twin reference classes on each branch (same package shape, same test fixture).

---

## Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0   | 2026-10-09 | Initial specification | Speckit spec writer (agent) |
| 1.1.0   | 2026-10-10 | Owner review: behavior baseline = `c40dbcf` on all branches; REQ-014 reversed (prompt-only guardrails, framework guardrail APIs documented only, C-007 policies removed); C-006/C-008 deltas reverted; verification = full docker suite + LLM payload parity + local E2E + Spec 052 eval vs baseline (`tooling/ai-parity/`) | agent |
