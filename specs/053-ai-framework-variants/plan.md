# Implementation Plan: AI framework variants (LangChain4j vs Spring AI)

**Feature ID:** 053-ai-framework-variants
**Status:** Design Complete
**Created:** 2026-10-09
**Last Updated:** 2026-10-09
**Version:** 1.0.0
**Spec:** [spec.md](./spec.md)

> Data rule: this repository is read by invited outsiders. Every example, fixture and snippet that this plan, the tasks or COMPARISON.md produce is **synthetic**: for instance "Candidate Alpha (tenant 1)", "Candidate Beta (tenant 2)", or `acme-widgets`. Nothing may be derived from `rag_audit`, `chat_message`, `visitor` or `specs/052-*`.

---

## Executive Summary

> **Revision 1.1.0 (2026-10-10, owner review).** The behavior baseline for all three branches is commit `c40dbcf`. Track 0 changed `main`'s behavior with only unit tests as evidence; that is reverted. Concretely: the shared guardrail policies (C-007 / old REQ-014) are removed from every runtime path and deleted — guardrails are prompt text only, the model validates, and the framework guardrail APIs are documented in COMPARISON.md but not wired; `ByokAwareLlmRouter.mapErrorCode` keeps the original message-text rule (a 400 stays `PROVIDER_UNREACHABLE`); BYOK client construction still fails before the provider call without marking the config FAILED; `SkillExtractionService` usage rows keep the original (unspecified) request kind; `testConnection` keeps the same caught exceptions, codes and latency measurement; the OpenAI embeddings request carries no `dimensions` parameter. Behavior-neutral seams stay (`ProfileChatEngine`, `ProfileChatPromptAssembler`, `HistoryWindow`, `RetrievedDocument`, `ByokModelSpec`, the docker tag / `-PexcludeDocker`, the contract tests). Where a framework default would change behavior, the branch bypasses it; any residual delta is listed with its reason. Verification is now: full docker suite + LLM payload parity + local E2E + Spec 052 eval, each vs `c40dbcf` (see "Verification strategy" below). Sections below that still describe the 1.0.0 design are superseded where they conflict with this note.

The work runs in three tracks. Track 0 lands on `main` before anything is forked: a few small refactors that create seams, the framework-agnostic contract tests, and a Docker-test tag (REQ-006). Guardrails stay prompt-only (REQ-014, reversed in 1.1.0). Both impl branches then fork from that commit. Tracks A (`impl/langchain4j`) and B (`impl/spring-ai`) run in parallel. Each replaces the hand-rolled plumbing behind the **same stable ports**, so `ChatService`, the controllers, the DTOs and the Liquibase changelog stay byte-identical.

The central design decision is to **keep the existing tables (`content_embedding`, `document_chunk`) and write custom store adapters**: `EmbeddingStore<TextSegment>` for LangChain4j and `VectorStore` for Spring AI. We do not adopt the stock `PgVectorEmbeddingStore` / `PgVectorStore` tables. There are four reasons:

- REQ-012 requires zero schema change.
- The BM25 lanes need the `search_vector` tsvector columns and triggers that only these tables have.
- Parent-child chunks have rows with a NULL embedding, which the stock stores cannot hold.
- The unique `(tenant_id, content_type, content_id)` upsert key is kept.

The adapters **refuse to search without a `tenant_id` equality filter**. That turns a missing filter into a test failure rather than a silent cross-tenant leak.

The second decision is to **keep the public facades as the seam and change only their internals**: `LlmRouterService` and `ByokAwareLlmRouter` keep their public methods, and `RagService` keeps its public methods. Callers keep compiling, and `LlmResilienceContractValidator` (which matches the simple names `LlmRouterService` / `ByokAwareLlmRouter`) keeps detecting LLM-reaching endpoints. Idiomatic framework code lives behind those facades, in `com.interviewme.aichat.lc4j.*` / `com.interviewme.aichat.springai.*`.

**Key Deliverables:**
- Track 0 on `main`:
  - extracted prompt-assembly and chat-engine seams;
  - shared contract tests under `com.interviewme.contract`;
  - `@Tag("docker")` exclusion;
  - the "Branch model & replication" section in `CLAUDE.md` / `AGENTS.md`.
- `impl/langchain4j`: LangChain4j 1.22.0 plumbing for C1–C21. It compiles and its unit suite is green.
- `impl/spring-ai`: Spring AI 1.1.8 plumbing for C1–C21. It compiles and its unit suite is green.
- `docs/ai-frameworks/COMPARISON.md`, identical on all three branches.

**Timeline:** about 4–6 agent-days. Track 0 takes about 1 day and is serial. Tracks A and B take about 2–3 days each and run in parallel. The comparison doc and the sync take about 1 day.
**Complexity:** High. There are 21 concerns, two frameworks, and parity constraints.

---

## Constitution Check

The constitution is `.specify/memory/constitution.md` v2.5.0. The principle numbering below follows the spec.

| # | Principle | Alignment / evidence | Gate |
|---|---|---|---|
| 1 | Simplicity First | Each branch uses one framework. The custom code that remains is listed in §"Stays custom". No new runtime components. | PASSED |
| 2 | Containerization | No Dockerfile or compose change. Nothing is deployed. | N/A |
| 3 | Modern Java | Java 21 records for `ProfilePromptFacts`, `ProfileChatOutcome`, `ProfileChatTurn`. Boot stays at 3.5.16. | PASSED |
| 4 | Data Sovereignty / Multi-Tenant Isolation | The store adapters require `tenant_id ==` in the filter (they throw otherwise). There are two-tenant tests on every branch (REQ-007). | PASSED |
| 5 | AI Integration / LLM Management | The gate, failover, BYOK, usage and pricing are kept behind the unchanged facades. Framework retries are disabled. | PASSED |
| 6 | Observability | `RagTrace` / `StageEvent` keep their names. Usage goes through `LlmUsageTrackingService.track`. `promptTemplateHash` is still the SHA of `rag-instructions.json`. | PASSED |
| 7 | Security / Credentials | `logRequests(false)` / `logResponses(false)` (LC4j). No `SimpleLoggerAdvisor` (Spring AI). The BYOK cache is keyed by SHA-256 of the config. There is a test that `toString` contains no key. | PASSED |
| 8 | Multi-Tenant Architecture | The Hibernate `tenantFilter` / `TenantFilterAspect` is untouched. The RAG metadata filter is documented next to it, not merged with it. | PASSED |
| 9 | Freemium / Coins | The billing, spend and refund code in `ChatService` stays byte-identical. Framework exceptions are mapped to `LlmUnavailableException`. | PASSED |
| 10 | Full-Stack Modularity | New code goes under `ai-chat` `aichat.lc4j.*` / `aichat.springai.*`. Backend changes are limited to injection points. | PASSED |
| 11 | Schema Evolution | No changeset. The changelog directory is byte-identical across branches. | PASSED |
| 12 | Async Jobs | `@Async` ingestion, reindex and RAGAS keep their executors. The adapters are called inside the same `REQUIRES_NEW` methods. | PASSED |
| 14 | Event-Driven | `LlmProviderFailureEvent` is published by the routing decorator / model, and is suppressed while the fake harness is active. | PASSED |
| 15 | Migration Idempotency | Not triggered. | N/A |
| 16 | DEV-first deploy | Nothing is deployed. | N/A |
| 18 | Cross-tenant exception | `purgeAll` is kept as an explicit admin method on the adapters (`removeAll()` / `delete(ALL)`), and is never reached from retrieval. | PASSED |

**Overall: PASSED.** No waivers.

---

## Verified Dependency Coordinates

The versions below were verified on 2026-10-09 against repo1.maven.org. Boot 3.5.16 remains the platform (`src/build.gradle.kts:3`). Modules import the Boot BOM through `io.spring.dependency-management`.

### `main` (unchanged)
```kotlin
// src/ai-chat/build.gradle.kts:45-46 — only the existing QueryRoutingConfig uses these
implementation("dev.langchain4j:langchain4j:1.11.0")
implementation("dev.langchain4j:langchain4j-ollama:1.11.0")
```

### `impl/langchain4j`
In `src/ai-chat/build.gradle.kts` and `src/backend/build.gradle.kts`, the `dependencyManagement { imports { … } }` block gets a second BOM:
```kotlin
dependencyManagement {
    imports {
        mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES)
        mavenBom("dev.langchain4j:langchain4j-bom:1.22.0")   // stable=1.22.0, beta=1.22.0-beta32
    }
}
dependencies {
    implementation("dev.langchain4j:langchain4j")                  // AiServices, guardrail annotations, memory
    implementation("dev.langchain4j:langchain4j-core")             // RAG, InputGuardrail/OutputGuardrail, PromptTemplate
    implementation("dev.langchain4j:langchain4j-open-ai")          // OpenAiChatModel/EmbeddingModel (claude-proxy)
    implementation("dev.langchain4j:langchain4j-anthropic")
    implementation("dev.langchain4j:langchain4j-google-ai-gemini")
    implementation("dev.langchain4j:langchain4j-ollama")
    // NOT used: langchain4j-pgvector (beta, own table), any *-spring-boot-starter (beta autoconfig)
}
```
Only `backend` needs `langchain4j`, `-core`, `-open-ai`, `-anthropic` and `-google-ai-gemini`, for BYOK and the structured callers. `sboot` needs nothing new.

### `impl/spring-ai`
The plan uses the **non-starter** modules only. No autoconfigure jar on the classpath means no conflicting `ChatModel` / `EmbeddingModel` / `VectorStore` beans and no `spring.ai.retry` auto-wiring. This is the symmetric counterpart of "no LC4j starters".
```kotlin
dependencyManagement {
    imports {
        mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES)
        mavenBom("org.springframework.ai:spring-ai-bom:1.1.8")      // 1.x line; 2.x needs Boot 4 / SF 7
    }
}
dependencies {
    implementation("org.springframework.ai:spring-ai-model")         // ChatModel, EmbeddingModel, PromptTemplate, Usage, ChatMemory
    implementation("org.springframework.ai:spring-ai-client-chat")   // ChatClient, advisors, SafeGuardAdvisor, MessageChatMemoryAdvisor
    implementation("org.springframework.ai:spring-ai-rag")           // RetrievalAugmentationAdvisor, MultiQueryExpander, DocumentRetriever...
    implementation("org.springframework.ai:spring-ai-vector-store")  // VectorStore, SearchRequest, Filter.Expression, SimpleVectorStore
    implementation("org.springframework.ai:spring-ai-openai")
    implementation("org.springframework.ai:spring-ai-anthropic")
    implementation("org.springframework.ai:spring-ai-ollama")
    implementation("org.springframework.ai:spring-ai-google-genai")  // Gemini by API key (com.google.genai:google-genai:1.37.0)
}
```
Defence in depth: `application.yml` also sets `spring.ai.model.chat=none`, `spring.ai.model.embedding=none` and `spring.ai.retry.max-attempts=1`. These are inert without autoconfig, but they guard against a transitive starter showing up later.

**Fallback for Gemini.** If `spring-ai-google-genai` pulls conflicting Guava/Jackson, use `OpenAiChatModel` against Gemini's OpenAI-compatible endpoint (`https://generativelanguage.googleapis.com/v1beta/openai/`) and record the swap in COMPARISON.md.

### Alignment checks (task T0-dep, run first on each branch)
```bash
cd src
flock /tmp/claude-1001/gradle-<branch>.lock ./gradlew :ai-chat:dependencyInsight --dependency jackson-databind --configuration runtimeClasspath
flock /tmp/claude-1001/gradle-<branch>.lock ./gradlew :ai-chat:dependencyInsight --dependency postgresql --configuration runtimeClasspath
```
- The Boot BOM pins Jackson to 2.21.4. LangChain4j 1.22.0 wants 2.22.1.
- **Default:** accept the Boot pin.
- **Fallback (LC4j branch only):** if tests hit `NoSuchMethodError` / `NoClassDefFoundError` in `com.fasterxml.jackson`, set `extra["jackson-bom.version"] = "2.22.1"` in `src/build.gradle.kts` `subprojects {}` on that branch, and document it.
- pgjdbc stays at 42.7.11, because `langchain4j-pgvector` is not used.

---

## Build-Resource Rule (MANDATORY for every agent)

The host also serves production (8 CPU / about 8 GB free). **Every Gradle invocation must take the branch lock:**

```bash
cd /var/opt/workspaces/interview-me-shared/<worktree>/src
flock /tmp/claude-1001/gradle-<branch>.lock ./gradlew <tasks> --no-daemon --max-workers=2
#   <branch> = main | impl-langchain4j | impl-spring-ai
```

- One lock per branch, which allows at most 3 concurrent builds. Agents working in parallel on the same branch queue behind each other.
- `--max-workers=2` and `org.gradle.jvmargs=-Xmx1g` in each worktree's `gradle.properties` (local only, not committed). Add `--no-daemon` so no daemons stay resident.
- Never run under `sudo`. Never run the full `bootJar` and `test` concurrently on the same branch.
- Each branch is worked in its own git worktree, e.g. `/var/opt/workspaces/interview-me-shared/.worktrees/impl-langchain4j`. Two branches never share one checkout.

Standard verification commands per branch:
```bash
flock … ./gradlew :sboot:bootJar -x test
sudo -n -u unando -g docker env HOME=/home/unando PATH="$PATH" \
  flock … ./gradlew test                       # FULL suite incl. Testcontainers (the gate)
flock … ./gradlew test -PexcludeDocker        # fast inner loop only, not a gate
flock … ./gradlew :ai-chat:test :backend:test --tests 'com.interviewme.contract.*'
```

---

## Seam Strategy

### Stable ports (identical public signatures on all three branches)

| Port | Location | Kept public surface | Why it is the seam |
|---|---|---|---|
| `LlmRouterService` (facade) | `ai-chat/.../aichat/service/LlmRouterService.java` | `completeWithRequest(..)` x2, `completeWithRequestAudited(..)`, `providerLabel`, `defaultProviderLabel`, `hasProvider`, `getAvailableProviders`, `getDefaultModel`, plus a **new** framework-neutral `completeWithByokModel(..)` replacing `completeWithByokClient(LlmClient, ..)` (see below). The deprecated `complete(..)` is removed; its callers (`SkillExtractionService`, `LlmClientAdapter`) call `completeWithRequest(tenantId, system, history).response()`, which is exactly what `complete` did — no request kind, so usage rows are unchanged (1.1.0). | All callers, `TenantSettingsService` and `LlmResilienceContractValidator` (simple-name match) keep working. On branches it shrinks to a facade of about 150 lines over the routing model. |
| `ByokAwareLlmRouter` | `backend/.../byok/service/ByokAwareLlmRouter.java` | `completeForUser(..)` x3 and `userHasByok(..)`, returning `LlmCompletionResult` | Keeps the cap, tenant check, test-result recording and the message-text error-code mapping as domain code. Only the client build moves behind `ByokModelSpec`; `ByokLlmClientFactory.preflight(spec)` keeps construction failures before the try (no FAILED record), as before. |
| `LlmRequest` / `LlmChatMessage` / `LlmResponse` / `LlmCompletionResult` / `LlmSource` | `ai-chat/.../aichat/client/` | unchanged records | These are the audit types: `rag_audit` and `chat_message` serialise the exact `LlmRequest`. The branches convert framework messages from and to them in one mapper. |
| `RagService` | `ai-chat/.../aichat/service/RagService.java` | `retrieveContext(..)` x3, `retrieveWithStrategy(..)` x3, `evaluateAsync(..)` | Used by `ChatService` / `ManualProfileChatEngine`, `RagEvalRunner` and test mode. On branches it delegates to the framework augmentor or advisor pipeline. |
| `EmbeddingService` / `ChunkingService` | `ai-chat/.../aichat/service/` | `generateEmbedding`, `deleteEmbedding`, `chunkAndStore`, `deleteChunks`, `floatArrayToString` | `ContentChangedEventListener` and `ReindexWorker` stay byte-identical. The bodies become ingestor or store calls. |
| **NEW (Track 0)** `ProfileChatEngine` | `backend/.../service/chat/ProfileChatEngine.java` | `ProfileChatOutcome answer(ProfileChatTurn turn, RagTrace trace, Consumer<StageEvent> stages)` | Holds RAG, prompt assembly, history and the LLM call extracted from `ChatService.doProcessInternal`. `ChatService` keeps billing, session, persistence and the degraded fallback, and becomes **byte-identical across branches**. Implementations: `ManualProfileChatEngine` (main), `Lc4jProfileChatEngine`, `SpringAiProfileChatEngine`. |
| **NEW (Track 0)** `ProfileChatPromptAssembler` | `backend/.../service/chat/ProfileChatPromptAssembler.java` | `String systemPrompt(ProfilePromptFacts, String context, Set<String> disabled, String experimental)`, `List<LlmChatMessage> withTurnReminder(List<LlmChatMessage>)`, `String templateHash()` | A pure function moved out of `ChatService.buildSystemPrompt` (L553-702) and the sandwich logic (L271-294). The golden-snapshot contract test targets it. Branches re-implement the internals with `PromptTemplate`, and the output must be byte-identical. |
| **NEW (Track 0)** `HistoryWindow` | `backend/.../service/chat/HistoryWindow.java` | `List<LlmChatMessage> select(List<ChatMessage> recent, int n, boolean freshContext, String question)` | The pure history rule: last N, FAILED skipped, `freshContext`. Branch memory stores call it, so the semantics cannot drift. |
| **NEW (Track 0)** `StructuredOutputParsers` | `backend/.../service/ai/StructuredOutputParsers.java` | `SalarySuggestion salary(String raw)`, `AiJobDescriptionResponse jobPosting(String raw)`, `List<ExtractedSkill> skills(String raw)`, `JsonNode linkedInScore(String raw)`, `JsonNode linkedInDraft(String raw)` (judge: `ai-chat/.../eval/JudgeParsers.java`) | Centralises today's fence-strip and regex parsing on main. Contract tests pin raw string → domain object. On branches, the framework structured output must produce the same object for the same raw string (a twin test feeds the raw string through the fake model). |

### `completeWithByokClient` replacement
The method signature mentions the `LlmClient` SPI, which disappears on the branches. In Track 0, `main` gets the neutral `completeWithByokModel(Long tenantId, Long userId, String requestKind, ByokModelSpec spec, String system, List<LlmChatMessage> history)`. Here `ByokModelSpec` is a record of `(provider, baseUrl, model, char[] apiKey, String configHash)`, and its `toString` redacts the key. `ByokAwareLlmRouter` calls it on all branches:
- Main builds the client with `ByokLlmClientFactory`.
- LC4j uses `lc4j.byok.ByokChatModelFactory`.
- Spring AI uses `springai.byok.ByokChatModelFactory`.

### Rules that keep the validator honest (C21)
- Every LLM-reaching backend service keeps a constructor dependency on `LlmRouterService` or `ByokAwareLlmRouter`, including the services that use AiServices or ChatClient internally. They obtain the model through `router.chatModel(provider, model)` (LC4j) or `router.chatClient(...)` (Spring AI). Those accessors exist only on the branch facades and are additive.
- `LlmResilienceContractValidator.LLM_ENTRYPOINT_SIMPLE_NAMES` gets `"ProfileChatEngine"` added in Track 0, identically on all three branches.
- New test `LlmResilienceContractValidatorBranchTest` (per branch): it builds a minimal context containing one controller → service → router chain and asserts the validator flags it as unmarked. A vacuous pass fails the test.

### What gets DELETED vs ADAPTED

| Class (main) | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|
| `aichat/client/LlmClient`, `OpenAiLlmClient`, `OpenAiCompatibleLlmClient`, `ClaudeLlmClient`, `GeminiLlmClient`, `OllamaLlmClient`, `LlmHttpTimeouts` | **Deleted.** Replaced by `lc4j.model.ChatModelRegistryConfig` | **Deleted.** Replaced by `springai.model.ChatModelRegistryConfig` |
| `aichat/client/EmbeddingClient`, `OpenAiEmbeddingClient`, `OllamaEmbeddingClient` | **Deleted.** Replaced by `lc4j.embedding.EmbeddingModelConfig` + `NomicPrefixEmbeddingModel` | **Deleted.** Replaced by `springai.embedding.EmbeddingModelConfig` + `NomicPrefix` helper |
| `aichat/client/LlmClientRegistry` | **Adapted** to `lc4j.model.ChatModelRegistry` (`Map<String, ChatModel>` + metadata). The class is moved, not kept in `client` | **Adapted** to `springai.model.ChatModelRegistry` (`Map<String, ChatModel>`) |
| `aichat/client/OpenAiUsage` | **Kept.** New overload `normalise(TokenUsage, ChatRequest)` | **Kept.** New overload `normalise(Usage, Prompt)` |
| `aichat/client/LlmRequest`, `LlmChatMessage`, `LlmResponse`, `LlmCompletionResult`, `LlmSource` | **Kept.** Plus `lc4j.model.LlmMessageMapper` | **Kept.** Plus `springai.model.LlmMessageMapper` |
| `aichat/service/LlmRouterService` | **Adapted** to a facade over `lc4j.routing.RoutingChatModel` | **Adapted** to a facade over `springai.routing.RoutingChatModel` + `ChatClient` advisors |
| `aichat/resilience/LlmErrorClassifier` | **Adapted.** Maps `dev.langchain4j.exception.*` | **Adapted.** Maps `TransientAiException`, `NonTransientAiException`, `ResourceAccessException` |
| `aichat/testharness/FakeLlmClient` | **Adapted** to `lc4j.fake.FakeChatModel` (keeps `synthesize(..)` semantics). `FakeLlmHolder` / `FakeLlmBehavior` are kept | **Adapted** to `springai.fake.FakeChatModel` + `springai.fake.FakeLlmAdvisor`. Holder and behavior are kept |
| `aichat/config/QueryRoutingConfig`, `aichat/service/ProfileContentRetriever` | **Deleted.** Replaced by `lc4j.query.routing.ProfileQueryRouterConfig` | **Deleted.** Replaced by `springai.query.routing.ContentTypeRoutingDocumentRetriever` |
| `aichat/service/HybridRetrievalService` | **Deleted.** Replaced by `lc4j.retrieval.*` + `lc4j.rag.HybridAugmentorFactory` | **Deleted.** Replaced by `springai.retrieval.*` + `springai.rag.HybridAdvisorFactory` |
| `aichat/service/MultiQueryExpander`, `HyDEService` | **Deleted.** Replaced by `lc4j.query.*` | **Deleted.** Replaced by `springai.query.*` |
| `aichat/service/ReRankingService`, `ContextualCompressionService` | **Deleted.** Replaced by `lc4j.rerank.*` | **Deleted.** Replaced by `springai.rerank.*` |
| `aichat/service/RagService`, `EmbeddingService`, `ChunkingService` | **Adapted.** Same public API, framework bodies | **Adapted.** Same public API, framework bodies |
| `aichat/service/GraphRagService`, `RagTrace`, `RagasEvaluator`, `LlmUsageTrackingService`, `LlmPricingService`, `TokenEstimator`, `ChatSessionTokenCapService`, `telemetry/*` | **Kept** (byte-identical) | **Kept** (byte-identical) |
| `aichat/eval/JudgeClient` | **Adapted.** AiServices `JudgeAssistant` returning records | **Adapted.** `ChatClient.entity(..)` |
| `common/dto/ai/LlmClient`, `LlmRequest`, `LlmResponse` + `sboot/config/LlmClientAdapter` | **Deleted.** Callers move to `lc4j.structured.LinkedInAssistant` | **Deleted.** Callers move to `springai.structured.LinkedInChatCalls` |
| `backend/byok/service/ByokLlmClientFactory` | **Deleted.** Replaced by `lc4j.byok.ByokChatModelFactory` (in `ai-chat`, so backend needs no provider modules) | **Deleted.** Replaced by `springai.byok.ByokChatModelFactory` |
| `backend/service/chat/ManualProfileChatEngine` | **Deleted.** Replaced by `lc4j.rag.Lc4jProfileChatEngine` (bean of type `ProfileChatEngine`) | **Deleted.** Replaced by `springai.rag.SpringAiProfileChatEngine` |
| `reference/BasicHybridRerankRagService` | **Kept.** Plus twin `reference/LangChain4jHybridRerankRagService` | **Kept.** Plus twin `reference/SpringAiHybridRerankRagService` |

Note: if `ProfileChatEngine` is defined in `backend`, `Lc4jProfileChatEngine` cannot live in `ai-chat`, because `ai-chat` does not depend on `backend`. The engine implementation classes therefore live in `backend` under `com.interviewme.lc4j.chat` / `com.interviewme.springai.chat`. Everything below the engine (augmentors, guardrail wrappers, memory, models) lives in `ai-chat` under the spec's package roots.

---

## Package Layout

### `impl/langchain4j` — `src/ai-chat/src/main/java/com/interviewme/aichat/lc4j/`
```
model/      ChatModelRegistryConfig, ChatModelRegistry, ProviderModelFactory, LlmMessageMapper
routing/    RoutingChatModel (gate, WRR LB, single-pass failover, fake pick), Lc4jErrorClassifier,
            UsageTrackingChatModelListener, LlmCallContext (thread-local carrier)
byok/       ByokChatModelFactory, ByokModelCache (Caffeine, key = configHash, max 200, 10 min)
embedding/  EmbeddingModelConfig, NomicPrefixEmbeddingModel (decorator: "search_query: " / "search_document: ")
ingestion/  ParentChildDocumentSplitter, TenantMetadataTransformer, ContentIngestor (EmbeddingStoreIngestor x2)
retrieval/  ContentEmbeddingStore (EmbeddingStore<TextSegment> over content_embedding),
            DocumentChunkStore (over document_chunk), FilterTranslator, MissingTenantFilterException,
            TenantFilters (dynamicFilter factory), Bm25ContentRetriever (chunk + ce lanes),
            ParentExpansion (post-step)
query/      HydeQueryTransformer, QueryTransformers (ExpandingQueryTransformer n=3, original kept)
query/routing/ ProfileQueryRouterConfig (LanguageModelQueryRouter over 7 per-ContentType retrievers)
rerank/     LlmScoringModel (ScoringModel), CompressingContentAggregator
rag/        AugmentorRegistry (Map<RagStrategy, RetrievalAugmentor>), FallbackRetrievalAugmentor,
            SystemPromptContentInjector, TracingContentRetriever (RagTrace/StageEvent decorator),
            LangChain4jRagPipeline (backs RagService)
prompt/     RagInstructionsTemplates (PromptTemplate per block), Lc4jPromptAssemblerDelegate
(no guardrail/ package — 1.1.0: guardrails are prompt text in prompt/; the InputGuardrail/OutputGuardrail
            API appears only as a documentation snippet in COMPARISON.md)
memory/     ChatMessageMemoryStore (read-only ChatMemoryStore over chat_message), ProfileChatMemoryProvider
streaming/  TokenStreamShowcase (unwired, REQ-010)
telemetry/  (UsageTrackingChatModelListener lives in routing/; this package holds TokenUsageAdapter)
structured/ LinkedInAssistant, SalaryAssistant, JobPostingAssistant, SkillExtractionAssistant,
            LinkedInPostAssistant, JudgeAssistant (AiServices interfaces + records), StructuredCalls
fake/       FakeChatModel, FakeEmbeddingModel (deterministic hash→768-d vector)
```
In `backend`: `com.interviewme.lc4j.chat.Lc4jProfileChatEngine`, which uses an AiServices `ProfileChatAssistant`.

### `impl/spring-ai` — `src/ai-chat/src/main/java/com/interviewme/aichat/springai/`
```
model/      ChatModelRegistryConfig, ChatModelRegistry, ProviderModelFactory (OpenAiApi/AnthropicApi/
            OllamaApi/google-genai Client), LlmMessageMapper, NoRetry (RetryTemplate maxAttempts=1)
routing/    RoutingChatModel (implements ChatModel: gate, WRR LB, failover), SpringAiErrorClassifier,
            LlmAdvisorContext (keys: tenantId, userId, requestKind, source, ragOptions)
byok/       ByokChatModelFactory, ByokModelCache
embedding/  EmbeddingModelConfig, NomicPrefix
ingestion/  ParentChildTextSplitter (DocumentTransformer), TenantMetadataEnricher, ContentEtlPipeline
retrieval/  ContentEmbeddingVectorStore (VectorStore over content_embedding), DocumentChunkVectorStore,
            FilterExpressionTranslator, MissingTenantFilterException, TenantFilterExpressions,
            Bm25DocumentRetriever, RrfDocumentJoiner, ParentExpansionPostProcessor
query/      HydeQueryTransformer, QueryExpanders (MultiQueryExpander n=3, includeOriginal)
query/routing/ ContentTypeRoutingDocumentRetriever (ChatClient.entity(ContentTypeSelection) → content_type IN)
rerank/     LlmRerankPostProcessor, CompressionPostProcessor
rag/        AdvisorRegistry (Map<RagStrategy, RetrievalAugmentationAdvisor>), FallbackDocumentRetriever,
            SystemPromptQueryAugmenter, TracingDocumentRetriever, SpringAiRagPipeline (backs RagService)
prompt/     RagInstructionsTemplates (PromptTemplate / SystemPromptTemplate), SpringAiPromptAssemblerDelegate
prompt/     (also) TurnReminderAdvisor — appends the sandwich reminder to the OUTGOING last user turn only
(no guardrail advisor / SafeGuardAdvisor in any chain — 1.1.0; documentation snippet only)
memory/     ChatMessageMemoryRepository (read-only ChatMemoryRepository over chat_message)
streaming/  ChatClientStreamShowcase (unwired, REQ-010)
telemetry/  UsageTrackingAdvisor (CallAdvisor → LlmUsageTrackingService)
structured/ LinkedInChatCalls, SalaryChatCalls, JobPostingChatCalls, SkillExtractionChatCalls,
            LinkedInPostChatCalls, JudgeChatCalls (ChatClient...entity(Record.class))
fake/       FakeChatModel, FakeEmbeddingModel, FakeLlmAdvisor (short-circuit)
```
In `backend`: `com.interviewme.springai.chat.SpringAiProfileChatEngine`.

### Shared on all three branches (Track 0)
```
backend/.../service/chat/{ProfileChatEngine, ProfileChatTurn, ProfileChatOutcome,
                          ProfileChatPromptAssembler, ProfilePromptFacts, HistoryWindow}
backend/.../service/ai/StructuredOutputParsers
ai-chat/.../aichat/eval/JudgeParsers
*/src/test/java/com/interviewme/contract/**      (byte-identical, except contract/support/BranchFixtures.java)
docs/ai-frameworks/COMPARISON.md
```

---

## Concern Mapping (C1–C21)

Each table below is `main` → LangChain4j → Spring AI, followed by notes on gaps.

### C1 Model access: multi-provider
| main | LangChain4j | Spring AI |
|---|---|---|
| `OpenAiLlmClient`, `ClaudeLlmClient`, `GeminiLlmClient`, `OllamaLlmClient` (`@Component` + `@ConditionalOnProperty`), `LlmClientRegistry`, `ai.extra-providers.*` | `lc4j.model.ChatModelRegistryConfig`: one `@Bean @ConditionalOnProperty` per provider building `OpenAiChatModel` / `AnthropicChatModel` / `GoogleAiGeminiChatModel` / `OllamaChatModel` from `AiProperties`. Each model sets `.timeout(Duration)` from `AI_CLIENT_READ_TIMEOUT_MS`, `.maxRetries(0)`, `.logRequests(false)`, `.logResponses(false)` and `.listeners(List.of(usageListener))`. `ChatModelRegistry` holds a `Map<String, ChatModel>` in which built-ins win over `ai.extra-providers`. | `springai.model.ChatModelRegistryConfig`: one conditional `@Bean` per provider, `OpenAiChatModel.builder().openAiApi(OpenAiApi.builder().baseUrl(..).apiKey(..).restClientBuilder(timeoutBuilder).build()).defaultOptions(OpenAiChatOptions.builder().model(..).build()).retryTemplate(NoRetry.TEMPLATE)`. `AnthropicChatModel`, `OllamaChatModel` and `GoogleGenAiChatModel` are built the same way. `ChatModelRegistry` is `Map<String, ChatModel>`. |

Gaps:
- Neither framework has a named multi-provider registry, so the registry stays custom in both.
- Connect timeouts: LC4j needs a custom `HttpClientBuilder` (`JdkHttpClientBuilder.connectTimeout`). Spring AI uses a `RestClient.Builder` with `SimpleClientHttpRequestFactory(connect 5 s, read 120 s)`.

### C2 OpenAI-compatible proxy (claude-proxy :3457/v1)
| main | LangChain4j | Spring AI |
|---|---|---|
| `OpenAiLlmClient` with `ai.openai.base-url`; `OpenAiCompatibleLlmClient` per extra provider | `OpenAiChatModel.builder().baseUrl(ai.openai.base-url).apiKey("not-needed")` (one per extra provider) | `OpenAiApi.builder().baseUrl(..)` (drop the `/v1` suffix, because Spring AI appends `/v1/chat/completions` through `completionsPath`; set `completionsPath("/chat/completions")` when the base already ends in `/v1`) |

Gap: the proxy ignores `max_tokens` / `temperature` / `response_format` and reports bogus usage. `OpenAiUsage` normalisation is applied in the usage listener / advisor, so it is identical on both branches.

### C3 BYOK
| main | LangChain4j | Spring AI |
|---|---|---|
| `ByokAwareLlmRouter` → `ByokLlmClientFactory` (273 lines of RestClient copies) → `router.completeWithByokClient` | `ByokAwareLlmRouter` (orchestration kept) → `router.completeWithByokModel(spec)` → `lc4j.byok.ByokChatModelFactory.create(spec)` builds `OpenAiChatModel` / `AnthropicChatModel` / `GoogleAiGeminiChatModel` `.apiKey(new String(spec.apiKey()))`, cached in `ByokModelCache` by `configHash` | Same orchestration → `springai.byok.ByokChatModelFactory` builds `OpenAiApi` / `AnthropicApi` / genai `Client` + model per spec, cached by `configHash` (heavier per build, so the cache matters more) |

Notes:
- `ByokAwareLlmRouter.mapErrorCode` keeps the original string matching on the exception and its direct cause (1.1.0: the 1.0.0 switch to `LlmErrorCategory` changed codes, e.g. 400 → `MODEL_NOT_FOUND`, and is reverted). Framework branches must therefore surface provider failures with the same message text (`"<status> <reason>"` in the direct cause), or map them so the same code results.
- `UserLlmConfigService.testConnection` calls `router.completeWithByokModel(spec, "ping")`.

### C4 Resilience / routing / failover / gate
| main | LangChain4j | Spring AI |
|---|---|---|
| `LlmRouterService.invoke` / `completeRouted`: Semaphore(8, fair, 45 s), WRR + single-pass failover (routed path only), override → default fallback, `LlmErrorClassifier`, `LlmProviderFailureEvent`, `LlmUnavailableException` | `lc4j.routing.RoutingChatModel implements ChatModel`. `doChat(ChatRequest)`: (1) `FakeLlmHolder.current()` set → delegate to `FakeChatModel`; (2) else acquire the gate → pick a candidate (WRR) → `delegate.chat(req)`; (3) on exception: `Lc4jErrorClassifier.classify(e)` → publish the event (unless fake) → next candidate (once) → else throw `LlmUnavailableException`. Provider and model are selected from `ChatRequest.parameters().modelName()` plus `LlmCallContext.providerOverride`. | `springai.routing.RoutingChatModel implements ChatModel` with the same algorithm in `call(Prompt)`. On top of it one `ChatClient` with `defaultAdvisors(UsageTrackingAdvisor(order 0), FakeLlmAdvisor(order 10))` — no guardrail advisor (1.1.0). Retry is off (`NoRetry`). |

Notes:
- **LC4j classifier:** `RateLimitException` → RATE_LIMIT_QUOTA; `AuthenticationException` → AUTH; `InternalServerException` → SERVER; `TimeoutException` and `java.net.http.HttpTimeoutException` → TIMEOUT; `HttpException.statusCode()` 4xx → CLIENT; other → UNKNOWN.
- **Spring AI classifier:** `NonTransientAiException` with a message starting `"401"`/`"403"` → AUTH, `"429"` → RATE_LIMIT_QUOTA, other 4xx → CLIENT; `TransientAiException` → SERVER; `ResourceAccessException` with a `SocketTimeoutException` cause → TIMEOUT. Spring AI 1.1.x carries the status only in the message text, which is weaker than LC4j's typed exceptions. Record this in the COMPARISON verdict.
- Both branches keep weighted round-robin and failover custom. Spring retry covers retries only.

### C5 Embeddings
| main | LangChain4j | Spring AI |
|---|---|---|
| `EmbeddingClient` + `OllamaEmbeddingClient` / `OpenAiEmbeddingClient` (no `dimensions` sent); callers prepend `search_query: ` / `search_document: ` | `OllamaEmbeddingModel` / `OpenAiEmbeddingModel` (no `dimensions`, request identical to `c40dbcf`; 1.1.0), selected by the same `ai.embedding.provider` condition. `NomicPrefixEmbeddingModel(delegate, Role.QUERY or DOCUMENT)` adds the prefix, so retrievers and ingestors never see raw text. | `OllamaEmbeddingModel` / `OpenAiEmbeddingModel` (no `dimensions`, request identical to `c40dbcf`; 1.1.0). The prefix is applied by `NomicPrefix` inside the `VectorStore` adapter (`add` → document, `similaritySearch` → query), because Spring AI's `VectorStore` embeds internally. |

Gaps:
- 1.1.0: no `dimensions` parameter on any branch. The OpenAI request must be byte-identical to `c40dbcf` (`{model, input}`); the framework models are configured not to send `dimensions`. (With a `text-embedding-3-*` model that returns 1536 dims, the `vector(768)` insert fails — that is pre-existing behavior, kept everywhere; fixing it is a separate spec for all branches.)
- Embedding calls stay untracked on all branches.

### C6 Ingestion / chunking
| main | LangChain4j | Spring AI |
|---|---|---|
| `EmbeddingService.generateEmbedding` (native upsert); `ChunkingService.chunkAndStore` (parent 2000/100 with NULL embedding, children 500/50, insert-then-requery) | `ContentIngestor`: whole unit → `EmbeddingStoreIngestor` (documentTransformer=`TenantMetadataTransformer`, embeddingModel=`NomicPrefixEmbeddingModel(DOCUMENT)`, store=`ContentEmbeddingStore`). Chunks → `ParentChildDocumentSplitter` (reuses `ChunkingService.splitText` so boundaries are identical) → parents go through `DocumentChunkStore.addParent` (no embedding) and children through the ingestor. | `ContentEtlPipeline`: `Document` → `TenantMetadataEnricher` → `ContentEmbeddingVectorStore.add`. Chunks → `ParentChildTextSplitter` (same `splitText`) → parents via `DocumentChunkVectorStore.addParent`, children via `add`. |

Metadata keys on both branches: `tenant_id`, `content_type`, `content_id`, `parent_chunk_id`, `chunk_index`, `source`. Deterministic ids are `ce:{tenant}:{type}:{contentId}` and `chunk:{dbId}`. The upsert keeps the native `ON CONFLICT`. The `splitText` boundaries are kept, and `ChunkingServiceSplitTextTest` stays as it is.

### C7 Vector retrieval with tenant isolation
| main | LangChain4j | Spring AI |
|---|---|---|
| `ContentEmbeddingRepository.findTopKBySimilarity(..)` / `..AndType`, `DocumentChunkRepository.findByVectorSimilarity`: all native SQL with `tenant_id = :t AND content_type <> 'JOB_POSTING'` | `ContentEmbeddingStore.search(EmbeddingSearchRequest)`: `FilterTranslator` requires `IsEqualTo("tenant_id")` (else `MissingTenantFilterException`) and accepts an `And` of `IsNotEqualTo("content_type","JOB_POSTING")`, `IsEqualTo("content_type",x)` and `IsIn("content_type",[..])`. It dispatches to the **existing** repository methods; `IsIn` loops `findTopKBySimilarityAndType` per type and merges by score. Retrievers are `EmbeddingStoreContentRetriever.builder().dynamicFilter(TenantFilters.candidateChat())`, where the tenant is read from `query.metadata().invocationContext().invocationParameters().get("tenant_id")`. That replaces the `chatMemoryId` abuse. | `ContentEmbeddingVectorStore.similaritySearch(SearchRequest)`: `FilterExpressionTranslator` walks `Filter.Expression` (`EQ tenant_id`, `NE content_type`, `EQ`/`IN content_type`, `AND`) under the same mandatory-tenant rule and calls the same repository methods. `VectorStoreDocumentRetriever.builder().vectorStore(..).filterExpression(() -> …)`, with the tenant passed per call as `.advisors(a -> a.param(VectorStoreDocumentRetriever.FILTER_EXPRESSION, TenantFilterExpressions.candidateChat(t)))`. |

**Schema decision: a custom adapter over the existing tables. No migration.** The stock `PgVectorEmbeddingStore` / `PgVectorStore` would need:
- a new table (UUID id, `metadata` json/jsonb);
- a second GIN/tsvector trigger for BM25;
- a separate docstore for parents with a NULL embedding;
- a dual-write or backfill.

Any of those breaks REQ-012 (byte-identical changelog) or forces an unused table onto `main`. The adapters keep:
- the HNSW index on `content_embedding`;
- the `ON CONFLICT` upsert;
- the tsvector lanes;
- `MatchingService`, which uses `ContentEmbeddingRepository` directly and is unchanged.

COMPARISON.md shows the stock-store configuration as a reference snippet only: LC4j `PgVectorEmbeddingStore.builder().dimension(768).metadataStorageConfig(COLUMN_PER_KEY)`, Spring AI `PgVectorStore.builder(jdbc, em).dimensions(768).initializeSchema(false)`.

Hibernate `tenantFilter` vs metadata filter: `TenantFilterAspect` only enables a session filter for JPQL/criteria on `@Filter` entities. It never touches native SQL, and the RAG entities carry no `@Filter`. So on every branch, RAG isolation equals the store filter. This is spelled out in COMPARISON.md § Multi-tenant.

### C8 Hybrid lexical (BM25) + RRF
| main | LangChain4j | Spring AI |
|---|---|---|
| `HybridRetrievalService`: 4 lanes (BM25 chunk / ce, vector chunk / ce), `fetchK = topK*3`, RRF k=60 on `chunk:id` / `ce:id`, parent expansion, dedup `type:id` | `Bm25ContentRetriever(lane=CHUNK or CE)` over `DocumentChunkRepository.findByBm25` / `findContentEmbeddingByBm25` (native SQL kept, tenant from invocation parameters, throws if absent) + 2 `EmbeddingStoreContentRetriever`s → `DefaultQueryRouter(all 4)` → `DefaultContentAggregator` (`ReciprocalRankFuser`, k=60). `ParentExpansion` runs as a post-step inside `SystemPromptContentInjector`. | `Bm25DocumentRetriever` x2 + `VectorStoreDocumentRetriever` x2, composed by `HybridDocumentRetriever` (RetrievalAugmentationAdvisor accepts one retriever; it fans out to the four and returns a lane-tagged list) → `RrfDocumentJoiner` (custom, k=60) → `ParentExpansionPostProcessor`. |

Gaps:
- BM25 is custom in both branches.
- LC4j's `ReciprocalRankFuser` is stock. Spring AI has no RRF joiner (`ConcatenationDocumentJoiner` only dedups), so it is custom there.
- Tie-break parity: RRF ties are broken by **first-seen lane order** on main (lexical before vector, chunks before content rows; main's stable sort), not `docKey` ascending as first written here. Both branches do the same; `HybridRrfOrderContractTest` pins it (corrected in C-015).

### C9 Query transformation (multi-query, HyDE)
| main | LangChain4j | Spring AI |
|---|---|---|
| `MultiQueryExpander` (3 numbered rephrasings, regex, original kept), `HyDEService` (passage → embed with `search_document:` → extra vector lane on `content_embedding`) | `ExpandingQueryTransformer(routingModel, PromptTemplate(same text as main), 3)`, wrapped so the original is prepended. `HydeQueryTransformer implements QueryTransformer`: it emits the original query plus a `Query` whose metadata flags `hyde=true`; the vector retriever uses the DOCUMENT prefix for it and the ce lane only. | `MultiQueryExpander.builder().chatClientBuilder(routedClientBuilder).promptTemplate(sameText).numberOfQueries(3).includeOriginal(true)`. `HydeQueryTransformer implements QueryTransformer` with `query.context().put("hyde", true)`. |

Gap: HyDE is custom in both.

### C10 Query routing
| main | LangChain4j | Spring AI |
|---|---|---|
| `QueryRoutingConfig`: `OllamaChatModel` + `LanguageModelQueryRouter` over 7 `ProfileContentRetriever`s; bypasses the router; QUERY_ROUTING fallback position | `ProfileQueryRouterConfig`: `LanguageModelQueryRouter(routingChatModel, Map<ContentRetriever,String>)` over 7 `EmbeddingStoreContentRetriever`s with `dynamicFilter(TenantFilters.ofType(T))`, `FallbackStrategy.ROUTE_TO_ALL`. It uses the **routed** model, so it is gated, tracked and fakeable. Same fallback position. | `ContentTypeRoutingDocumentRetriever implements DocumentRetriever`: `chatClient.prompt().system(sameRoutingText).user(q).call().entity(ContentTypeSelection.class)` → `FilterExpression tenant_id == t && content_type IN [...]` → `ContentEmbeddingVectorStore`. On a parse failure or an empty selection, route to all 7 (same as `ROUTE_TO_ALL`). |

Gap: Spring AI has no `QueryRouter`. This is the clearest asymmetry, and COMPARISON.md names it. The routing prompt text is copied verbatim from LC4j's `LanguageModelQueryRouter` default template (or the custom one) into Spring AI, so a deterministic fake gives the same routing on both.

### C11 Re-ranking / contextual compression
| main | LangChain4j | Spring AI |
|---|---|---|
| `ReRankingService` (top 10, 500 chars, `[i]: score` regex, `ai.rag.rerank-provider`, RRF fallback); `ContextualCompressionService` (≤500 words, skip <500 chars, truncate 3000, sentinel guard) | `ReRankingContentAggregator.builder().scoringModel(new LlmScoringModel(router, rerankProvider)).maxResults(topK)`. `LlmScoringModel.scoreAll` issues one batched prompt (same text, same regex) and **returns RRF-order scores on failure**. `CompressingContentAggregator` wraps the aggregator, and the sentinel guard sits there. | `LlmRerankPostProcessor implements DocumentPostProcessor` (same prompt, regex and fallback). `CompressionPostProcessor implements DocumentPostProcessor` (returns one synthesized Document; sentinel → raw docs). |

Gaps:
- An LLM-as-reranker is custom in both. LC4j at least has the `ScoringModel` SPI, which makes the custom part smaller.
- Document compression is custom in both. `CompressingQueryTransformer` compresses the query, not the documents, so it is not used here.

### C12 RAG orchestration + strategies + trace
| main | LangChain4j | Spring AI |
|---|---|---|
| `RagService` fallback chain ADVANCED_FULL → HYBRID_GRAPH(_RERANK) → HYBRID(_RERANK) → QUERY_ROUTING / SIMPLE; `RagStrategy`, `RagOptions`, `RagTrace` / `StageEvent`; output = `--- TYPE ---` blocks + `--- Graph Context ---` + sentinel | `AugmentorRegistry` builds one `DefaultRetrievalAugmentor` per `RagStrategy`. `FallbackRetrievalAugmentor` encodes the default chain. `SystemPromptContentInjector implements ContentInjector` renders the same block string, adds `GraphRagService` context and puts it **in the system message slot** (it records it in `RagTrace`; the user message is unchanged). `TracingContentRetriever` / tracing wrappers emit `lexical`, `vector`, `multiQuery`, `hyde`, `rerank`, `graph` and `compression` stages. `LangChain4jRagPipeline.retrieve(..)` → `RagService`. | `AdvisorRegistry` builds one `RetrievalAugmentationAdvisor` per strategy (`queryTransformers`, `queryExpander`, `documentRetriever`, `documentJoiner`, `documentPostProcessors`, `queryAugmenter`). `FallbackDocumentRetriever` encodes the chain. `SystemPromptQueryAugmenter implements QueryAugmenter` writes the context into the advisor context (`"rag_context"`) and leaves the user text unchanged; the engine places it in the system prompt. `allowEmptyContext` → the main sentinel text. `SpringAiRagPipeline` → `RagService`. |

Gaps:
- Both frameworks inject context into the **user** message by default (`DefaultContentInjector`, `ContextualQueryAugmenter`). Both branches replace that, because prompt position is load-bearing behind the claude-proxy.
- `RagTrace` stays custom on both. LC4j needs wrappers; Spring AI can read `RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT` from the response context.

### C13 System prompts / templates
| main | LangChain4j | Spring AI |
|---|---|---|
| `ChatService.buildSystemPrompt` (StringBuilder, fixed order, Spec 045 toggles), experimental block, sandwich `user_turn_reminder`; `AiPromptResolverService` (3 wired slots); inline prompts | `RagInstructionsTemplates`: `PromptTemplate.from(blockText).apply(Map)` per block, composed in the same order inside `ProfileChatPromptAssembler`'s delegate. `ProfileChatAssistant` uses `@SystemMessage("{{systemPrompt}}")` with a `@V("systemPrompt")` param supplied by the assembler, so the toggle logic stays in one place. Non-chat callers use `@SystemMessage` on their AiServices interfaces, sourced from `AiPromptResolverService` via `systemMessageProvider(memoryId -> resolver.resolve(tenant, slot))`. | `SystemPromptTemplate(blockText).render(params)` per block, composed in the same order. `ChatClient.prompt().system(s -> s.text(assembled))`. Non-chat callers use `.system(resolver.resolve(..))`. |

Notes:
- The source stays `sboot/src/main/resources/rag-instructions.json`, so `promptTemplateHash` (SHA of its bytes) is identical across branches.
- **Escaping:** retrieved CONTEXT and profile fields are passed as template *values*, never concatenated into template text. Spring AI's `StTemplateRenderer` would otherwise fail on `{` / `}` in user content, and LC4j's `{{ }}` has the same hazard. A contract test fixture includes `{`, `}`, `{{x}}` and `<x>` in the context.

### C14 Input + output guardrails
| main | LangChain4j | Spring AI |
|---|---|---|
| Prompt text only (`ProfileChatPromptAssembler` + sandwich reminder), plus `JobPostingAiService.sanitizeSeedContext`. No classifier / block / redaction / rewrite in the request path. | Same prompt text. `@InputGuardrails` / `@OutputGuardrails` are **documented only** (COMPARISON.md snippet showing how a rule would be wired and what it would cost), never on the runtime `ProfileChatAssistant`. | Same prompt text. A guardrail `CallAdvisor` / `SafeGuardAdvisor` is **documented only**, never in the runtime advisor chain. |

Notes:
- Sandwich reminder: on LC4j, an `InputGuardrail` rewrite is what gets stored in memory. The reminder is therefore **not** done as a guardrail. `ProfileChatAssistant` receives the history via `ProfileChatMemoryProvider`, whose store is read-only (`updateMessages` is a no-op), and the reminder is appended to the user message passed to the AiServices method. Nothing is persisted by the framework; `ChatService` persists messages exactly as on main. On Spring AI, `TurnReminderAdvisor` (order after `MessageChatMemoryAdvisor`) rewrites only the outgoing prompt, and the memory repository is read-only.
- Spring AI has no first-class guardrail API (only `SafeGuardAdvisor` + custom advisors), and LC4j's guardrail API is young (since 1.1.0). Both facts go into COMPARISON.md, together with the reason they are not wired: the product's design is prompt-only guardrails validated by the model (an extra classifier per turn costs tokens/latency and over-blocks legitimate recruiter questions).

### C15 Chat memory / history
| main | LangChain4j | Spring AI |
|---|---|---|
| `ChatService` history window: last `ai.chat.max-context-messages`, FAILED skipped, `freshContext` = question only | `ChatMessageMemoryStore implements ChatMemoryStore`: `getMessages(memoryId)` loads from `ChatMessageRepository` and calls `HistoryWindow.select`; `updateMessages` / `deleteMessages` are no-ops. `MessageWindowChatMemory.builder().id(sessionId).maxMessages(n).chatMemoryStore(store)`. `freshContext` → a memory provider returning an empty memory. | `ChatMessageMemoryRepository implements ChatMemoryRepository` (`findByConversationId` → `HistoryWindow.select`; `saveAll` / `deleteByConversationId` are no-ops) + `MessageWindowChatMemory` + `MessageChatMemoryAdvisor` (conversation id = session token via `ChatMemory.CONVERSATION_ID`). `freshContext` → the advisor is omitted. |

Note: both frameworks assume they own persistence. Making the store read-only is the honest adaptation, and COMPARISON.md says so.

### C16 Streaming
| main | LangChain4j | Spring AI |
|---|---|---|
| None at token level; SSE streams `StageEvent`s plus the final message | Public path stays blocking. `streaming.TokenStreamShowcase`: an unwired AiServices `TokenStream` demo with a `FakeStreamingChatModel` unit test. | Public path stays blocking. `streaming.ChatClientStreamShowcase`: `ChatClient.stream().content()` Flux demo with a fake `StreamingChatModel` test. |

Both showcases exist or neither does (REQ-010). `LlmUsageContext` thread-locals are not used by the showcases.

### C17 Token usage / telemetry / cost
| main | LangChain4j | Spring AI |
|---|---|---|
| `LlmUsageTrackingService.track` (REQUIRES_NEW) inside `invoke`; `OpenAiUsage` normalisation; `LlmUsageContext` / `PromptHash`; `TokenEstimator` in `fillFinalTrace` | `UsageTrackingChatModelListener implements ChatModelListener` is registered on every provider model and on `FakeChatModel`. `onRequest` copies `LlmCallContext` (thread-local set by the facade: tenant, user, kind, source) into `attributes()`. `onResponse` normalises `TokenUsage` via `OpenAiUsage` and calls `track(..)`. `onError` does nothing (failures are tracked as on main). | `UsageTrackingAdvisor implements CallAdvisor` (outermost) reads `ChatResponse.getMetadata().getUsage()` plus the `LlmAdvisorContext` params (no thread-local needed), normalises it and calls `track(..)`. |

Notes:
- The facade builds the `LlmCompletionResult` from the request it sent (`LlmMessageMapper.toLlmRequest`) and from the response, so audit semantics are unchanged.
- `TokenEstimator` / `fillFinalTrace` stay in `ChatService`.

### C18 Structured output (non-chat callers)
| main | LangChain4j | Spring AI |
|---|---|---|
| Fence strip + regex + `readTree` in LinkedInAnalysis / Draft / Salary / JobPosting / SkillExtraction / JudgeClient (Track 0 centralises these in `StructuredOutputParsers` / `JudgeParsers`) | AiServices interfaces returning records (`SalaryAssistant.suggest(..) → SalarySuggestion` with `@Description` on fields). The format instructions LC4j appends go into the prompt (the proxy ignores `response_format`, so JSON-schema mode is off: `.supportedCapabilities()` without `RESPONSE_FORMAT_JSON_SCHEMA`). On `OutputParsingException`, fall back to `StructuredOutputParsers.*(rawText)` and then to the main fallback. | `chatClient.prompt()...call().entity(SalarySuggestion.class)` (`BeanOutputConverter` strips ```json fences). On a conversion exception, fall back to `StructuredOutputParsers.*(content)` and then to the main fallback. Lists use `ParameterizedTypeReference<List<ExtractedSkill>>`. |

Notes:
- Domain validation (salary bounds, judge `null` = not measured) stays outside the framework.
- BYOK-aware callers get their model through `ByokAwareLlmRouter.chatModelForUser(..)` (branch-only accessor) so the cap and tracking still apply.
- `JobFitChatService`'s `[FIT_SCORE:]` tags stay regex-parsed on all branches. It is a chat, and switching it to JSON would change the visible output. This is noted as a deliberate non-port.

### C19 Fake model / chaos harness
| main | LangChain4j | Spring AI |
|---|---|---|
| `FakeLlmClient.synthesize` inside `LlmRouterService.invoke`; `FakeLlmHolder` (thread-local); `X-Test-Llm-Behavior` | `FakeChatModel implements ChatModel` (OK / UNAVAILABLE / TIMEOUT / GARBAGE / SLOW, same content and same exception types mapped to the same categories). `RoutingChatModel` picks it when the holder is set. The listener still tracks usage, and the failure event is suppressed. `FakeEmbeddingModel` is a deterministic SHA-256 → 768-d vector. | `FakeLlmAdvisor` (order 10) short-circuits with a synthetic `ChatClientResponse` built by `FakeChatModel`. `UsageTrackingAdvisor` (order 0, outer) still tracks. Same `FakeEmbeddingModel` algorithm. |

The sboot `FakeLlmConfiguration`, `FakeLlmBehaviorFilter` and `LlmModeInfoContributor` are unchanged.

### C20 Legacy prompt-only port
| main | LangChain4j | Spring AI |
|---|---|---|
| common `LlmClient` + sboot `LlmClientAdapter` (hard-coded system prompt, `actionType` dropped, deprecated `complete`) | Deleted. `LinkedInAnalysisService` / `LinkedInDraftService` use `lc4j.structured.LinkedInAssistant` via `router.chatModel(null, null)`. | Deleted. They use `springai.structured.LinkedInChatCalls`. |

Notes:
- **Parity:** the system prompt stays `"You are a helpful AI assistant."`. `requestKind` stays `UNSPECIFIED`, and tenant comes from `TenantContext.getTenantId()` read at the same point. Quirks are kept (spec Clarification 2).
- The manual 3-try retry loop in `LinkedInAnalysisService.callLlmWithRetry` stays as is. Framework retries are 0, so the attempt count matches main.
- `LinkedInAnalysisServiceTest` mocks change from common `LlmClient` to the branch assistant/calls type. This is one of the listed test rewrites.

### C21 Health / resilience contract
| main | LangChain4j | Spring AI |
|---|---|---|
| `LlmHealthIndicator` (base-URL reachability via `LlmClientRegistry`); `LlmResilienceContractValidator` (simple names) | `LlmHealthIndicator` reads base URLs from `lc4j.model.ChatModelRegistry` metadata (`ProviderInfo(name, baseUrl, model)`). The validator is unchanged thanks to the facade names plus `ProfileChatEngine`. | Same, reading from `springai.model.ChatModelRegistry`. |

### Stays custom in both branches (to be stated in COMPARISON.md)
- Postgres full-text BM25 lanes
- parent-child expansion
- HyDE
- the LLM reranker (LC4j only fills a `ScoringModel` SPI)
- document compression
- GraphRAG / LadybugDB
- the multi-provider registry, WRR and failover
- the gate
- pricing
- `OpenAiUsage` normalisation
- the `RagTrace` model
- the store adapters over the existing tables
- the read-only memory stores
- the Spring AI query router, RRF joiner and reranker

---

## Implementation Phases

### Phase 0: Prepare `main` (serial, about 1 day). This blocks the fork.
1. Docker tag:
   - add `@Tag("docker")` to `AbstractIntegrationTest` (`@Tag` is `@Inherited`) and to each direct Testcontainers class: `FreeTierServiceTest`, `CoinWalletServiceTest`, `ByokEncryptionIntegrationTest`, `UserLlmConfigTenantIsolationTest`, `ApiRateLimitConfigIntegrationTest`, `Oauth2AuditLogIntegrationTest` and the rest of the 21 files matched by `grep -rl "AbstractIntegrationTest\|PostgreSQLContainer\|@Testcontainers"`;
   - in `src/build.gradle.kts` `subprojects { tasks.withType<Test> { useJUnitPlatform { if (project.hasProperty("excludeDocker")) excludeTags("docker") } } }`. Module-level `useJUnitPlatform()` calls must not reset this, so move the tag logic after them or into each module.
2. Extract the seams:
   - `ProfileChatEngine` + `ManualProfileChatEngine`, `ProfileChatPromptAssembler`, `HistoryWindow`, `StructuredOutputParsers` / `JudgeParsers`;
   - `ChatService` delegates to the engine, with no behavior change;
   - re-enable or fix the two `@Disabled` `ChatServiceTest` happy-path tests against the engine mock.
3. `LlmRouterService`:
   - add `completeWithByokModel(ByokModelSpec, ..)`;
   - move `SkillExtractionService` / `LlmClientAdapter` off the deprecated `complete` to `completeWithRequest(..).response()` (identical call, no request kind) and delete `complete`;
   - `ByokAwareLlmRouter.mapErrorCode` keeps the original message-text rule (1.1.0).
4. ~~Guardrail policies wired in `ManualProfileChatEngine`~~ — removed in 1.1.0 (prompt-only).
5. ~~`OpenAiEmbeddingClient` sends `dimensions: 768`~~ — reverted in 1.1.0 (request identical to `c40dbcf`).
6. Validator simple names += `"ProfileChatEngine"`.
7. Contract tests (see Testing Strategy) + `contract/support/BranchFixtures.java` (main version).
8. The "Branch model & replication" section in `CLAUDE.md` and `AGENTS.md` (REQ-011), identical text. A COMPARISON.md skeleton with headings C1–C21 and TODO markers.
9. Verify on main: `bootJar` + FULL `test` (docker wrapper) green, then the verification strategy below vs `c40dbcf`. Commit, then create both branches from that commit (REQ-001).

**Validation:**
- [ ] `git merge-base impl/langchain4j impl/spring-ai` equals the Track 0 commit.
- [ ] Contract tests are green on main.

### Phase A / Phase B: Framework ports (in parallel, one worktree each, about 2–3 days each)
Order within each branch (each step compiles and keeps the unit suite green before the next):
1. **Deps + T0-dep check** (BOM, modules, dependencyInsight).
2. **C1/C2/C19/C4/C17**: models, registry, fake, routing model, classifier, usage listener / advisor; `LlmRouterService` becomes a facade. Port `LlmRouterServiceRoutingTest` and `LlmRouterServiceFakeDecoratorTest`.
3. **C3** BYOK factory and cache; delete `ByokLlmClientFactory`.
4. **C5/C6/C7** embedding models, prefix, store adapters, filter translator, ingestion; `EmbeddingService` / `ChunkingService` bodies.
5. **C8/C9/C10/C11/C12** retrievers, RRF, transformers, router, rerank / compression, augmentor / advisor registry; `RagService` body. Twin reference class.
6. **C13/C14/C15** prompt delegate (prompt-only guardrails), memory, `*ProfileChatEngine`.
7. **C18/C20** structured callers; delete common `LlmClient` + `LlmClientAdapter`.
8. **C16** showcase; **C21** health indicator source.
9. Delete the dead `main` classes listed in the Deleted/Adapted table. A grep gate checks for raw provider HTTP (`RestClient` in `aichat/client`, `byok/service`) and must find none.
10. Full verification: `bootJar` + FULL docker `test` + contract tests + the verification strategy below.

Parallelism inside a branch: steps 3, 4 and 7 can proceed in parallel after step 2, as separate agents in separate worktrees of the same branch, queuing on the same lock. Steps 5 and 6 depend on 4 and 2. Tasks.md decides the split.

### Phase C: Comparison + sync (about 1 day)
1. Write `docs/ai-frameworks/COMPARISON.md` on main, from both branches' code: LOC via `cloc` per package; per-concern snippets taken from compiling code; a verdict per C1–C21; deep dives; gaps; versions; migration cost; recommendation.
2. `git merge main` into both impl branches (this exercises the replication procedure, Scenario 5). Re-verify.
3. Parity checks (see Success Criteria Verification).

---

## Testing Strategy

### Verification strategy (1.1.0 — the gate for every branch, baseline `c40dbcf`)
1. **Full docker test suite.** `sudo -n -u unando -g docker env HOME=/home/unando PATH="$PATH" flock /tmp/claude-1001/gradle-<b>.lock ./gradlew test --no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1g` (no `-PexcludeDocker`). Every test green on `c40dbcf` is green; none deleted or `@Disabled`. Testcontainers image: `pgvector/pgvector:0.8.6-pg18-bookworm`.
2. **LLM payload parity.** For a fixed synthetic scenario set (public profile chat incl. history, test-mode toggles, experimental block, empty context; the non-chat callers), capture the exact request bodies sent to the OpenAI-compatible endpoint and the resulting `chat_message` / `llm_usage_event` / `rag_audit` rows, and diff them against the same run on `c40dbcf`.
3. **Local E2E.** Playwright smoke + chat specs against a local stack of the branch, `--workers=1` or `2`.
4. **Spec 052 eval** on the local stack vs the `c40dbcf` result.

Harness: `tooling/ai-parity/` (README there). Artifacts: `/tmp/claude-1001/ai-parity/<label>/`. One local stack at a time (`flock /tmp/claude-1001/ai-parity-stack.lock`); claude-proxy (shared with production) at most 2 concurrent requests; embeddings through the `tooling/ai-parity/` embedding cassette (record-proxy layer): a text already seen never reaches ollama, a new text is embedded once and appended to the cassette; the live ollama check runs only in GitHub Actions on merge / manual dispatch. Synthetic data or the owner's public profile fixture only.

New contract tests remain plain JUnit/Mockito tests or minimal Spring slices without a DataSource.

### Shared contract tests (byte-identical on all branches)
Location: `src/ai-chat/src/test/java/com/interviewme/contract/` and `src/backend/src/test/java/com/interviewme/contract/`.

| Test | Asserts | Drives through |
|---|---|---|
| `SystemPromptGoldenTest` | Golden files under `src/backend/src/test/resources/contract/prompt/*.txt` for: default; each Spec 045 toggle key off; experimental block; beyond-work present / absent; context containing `{ } {{x}} <x>`. Also asserts the reminder appears only on the last user turn, and `templateHash()` = SHA of `rag-instructions.json`. | `ProfileChatPromptAssembler` (pure) |
| `HistoryWindowContractTest` | N window, FAILED skipped, `freshContext` | `HistoryWindow` |
| `RagTenantIsolationContractTest` | Two synthetic tenants (Alpha / Beta) with overlapping texts: retrieval for A never returns B; JOB_POSTING never returned in candidate chat; empty → `"No specific information available."` | `BranchFixtures.ragService(fakeRepos)` → `RagService.retrieveWithStrategy` for SIMPLE / HYBRID / HYBRID_RERANK |
| `HybridRrfOrderContractTest` | Same ordered keys for a fixed 4-lane fixture (RRF k=60, tie-break) | `BranchFixtures.ragService` |
| `LlmErrorMappingContractTest` | 429 / 401 / 500 / timeout / garbage → category → `LlmUnavailableException` | `BranchFixtures.failingRouter(kind)` → `LlmRouterService.completeWithRequestAudited` |
| `ChatDegradedContractTest` | LLM failure → degraded `ChatResponse`, coin refunded, FAILED message saved | `ChatService` with `BranchFixtures.profileChatEngine(failing)` |
| `UsageTrackingContractTest` | `track(..)` called once per call, with tokens normalised (bogus-proxy fixture) and the prompt hash | `BranchFixtures.scriptedRouter(..)` |
| `StructuredOutputContractTest` | For each caller: fenced JSON, prose-wrapped JSON and garbage give the same domain object / fallback | `StructuredOutputParsers` + `BranchFixtures.structured(caller, raw)` |

`contract/support/BranchFixtures.java` is the **only** per-branch file in `contract/`, and it is excluded from the byte-identity check. On main it wires `FakeLlmClient` / Mockito repositories; on LC4j, `FakeChatModel` + store adapters over mocked repositories; on Spring AI, the same with its fakes. The fake repositories are in-memory implementations backed by `Map`s that emulate `findTopKBySimilarity*` with cosine in Java. This means the adapters' filter translation is exercised; only the SQL is not.

### Per-branch wiring tests (twins, same name minus prefix)
- `*ChatModelRegistryConfigTest`: `ApplicationContextRunner` with / without `ai.*` keys; no bean and no connection when keys are absent.
- `*RoutingChatModelTest`: gate timeout, WRR, single-pass failover, override with no failover, fake short-circuit + usage + event suppression. This is ported from `LlmRouterServiceRoutingTest` (239) and `LlmRouterServiceFakeDecoratorTest` (159).
- `*ErrorClassifierTest`: framework exception → category.
- `*TenantFilterTest`:
  - **LC4j:** `TenantFilters.candidateChat()` for a synthetic query equals `metadataKey("tenant_id").isEqualTo(7L).and(metadataKey("content_type").isNotEqualTo("JOB_POSTING"))`.
  - **Spring AI:** the expression equals `new FilterExpressionBuilder().and(eq("tenant_id",7L), ne("content_type","JOB_POSTING")).build()`.
  - The store throws `MissingTenantFilterException` without a tenant.
  - Two-tenant tests on `InMemoryEmbeddingStore` (LC4j) and `SimpleVectorStore` (Spring AI), demonstrating stock filtering.
- `*HybridRerankRagServiceTest`: a twin of `BasicHybridRerankRagServiceTest` (same fixture, same expected order).
- `*RerankFallbackTest`, `*QueryTransformerTest` (multi-query, HyDE), `*QueryRoutingTest` (deterministic fake picks SKILL + PROJECT).
- `*ChatMemoryTest`: FAILED skipped; reminder not persisted (store write is a no-op, verified via the mock).
- (1.1.0) no guardrail wiring test: nothing is wired. `EngineTurnContractTest` / `SystemPromptGoldenTest` pin that the outgoing prompt and messages are untouched.
- `*StructuredOutputTest` per caller (raw → record through the fake model).
- `*ByokChatModelFactoryTest`: correct provider / model / baseUrl; `toString()` and the cache key do not contain the key.
- `LlmResilienceContractValidatorBranchTest` (see C21).
- `*StreamingShowcaseTest` (REQ-010).

### Existing tests that must be rewritten (per branch)
| Test | Why | Branch action |
|---|---|---|
| `ai-chat` `LlmRouterServiceRoutingTest`, `LlmRouterServiceFakeDecoratorTest` | Mock `LlmClient` | Re-target to `RoutingChatModel` with framework fakes (twins). |
| `ai-chat` `FakeLlmClientTest` | The class is replaced | Port to `FakeChatModelTest` with the same cases. |
| `ai-chat` `JudgeClientTest` | Mocks the router result | Port to the fake model through `JudgeAssistant` / `JudgeChatCalls`. |
| `ai-chat` `OpenAiUsageTest` | Keep it; add overload cases | Add `TokenUsage` / `Usage` cases. |
| `ai-chat` `BasicHybridRerankRagServiceTest` | It mocks `LlmRouterService` / `EmbeddingClient` | Keep the class on all branches. Swap the `EmbeddingClient` mock for a branch embedding stub; the `reference/` class then takes an `EmbeddingModel`. |
| `backend` `LinkedInAnalysisServiceTest` (351) | Mocks common `LlmClient` (deleted) | Mock `LinkedInAssistant` / `LinkedInChatCalls`; same 18 cases. |
| `backend` `SalarySuggestionServiceTest`, `JobPostingAiServiceTest`, `JobPostingAiServiceLlmFallbackTest` | Mock router / BYOK router results | Feed raw strings through the fake model; same assertions. |
| `backend` `ChatServiceTest`, `ChatServiceLlmFallbackTest` | Mock RAG + router internals | After Track 0 they mock `ProfileChatEngine`, so they are **unchanged** on the branches. |
| `backend` `ContentChangedEventListenerTest` | Mocks `EmbeddingService` / `ChunkingService` | Unchanged (facades kept). |
| `sboot` `FakeLlmConfigurationProdGuardrailIntegrationTest` | Minimal context | Must still boot. Add a context assertion that no `ChatModel` / `VectorStore` bean is auto-created (Spring AI). |
| Tests that must stay byte-identical | `RagTraceTest`, `RagAuditServiceTest`, `RagEvalRunnerTest`, `LlmUsageTrackingServiceTest`, `PromptHashTest`, `LlmPricingServiceTest`, `TokenEstimatorTest`, `ChunkingServiceSplitTextTest`, `BeyondWorkContextTest`, `GlobalExceptionHandlerLlmUnavailableTest`, `LlmResilienceContractValidatorTest`, `FakeLlmHolderTest`, `FakeLlmBehaviorTest` | No edits allowed (REQ-008). |

---

## Security Implementation

- **Logging:** LC4j `.logRequests(false).logResponses(false)` on every builder. Spring AI: no `SimpleLoggerAdvisor` anywhere, and `logging.level.org.springframework.ai=INFO` (never DEBUG on the BYOK path).
- **BYOK:**
  - The decrypted key exists only as a `char[]` in `ByokModelSpec`.
  - It is converted to a `String` only inside the builder call.
  - The cache key is `configHash` (SHA-256 of userId + provider + model + key fingerprint).
  - The cache is bounded (200 entries, 10 min expire-after-access).
  - Tests assert that `toString()` of the spec and of the model contains no key material.
- **Tenant isolation:** mandatory filter in the adapters, plus contract and wiring tests (REQ-007).
- **Test mode stays client-decided** on all branches (a pre-existing quirk, kept for parity).

---

## Risk Assessment

| Risk | P | I | Mitigation |
|---|---|---|---|
| Jackson 2.21.4 (Boot) vs 2.22.1 (LC4j 1.22) produces runtime `NoSuchMethodError` | M | M | Run the T0-dep check first; fallback `extra["jackson-bom.version"]="2.22.1"` on the LC4j branch only; document it. |
| Spring AI autoconfig or `spring.ai.retry` silently appears via a transitive starter | L | H | Use non-starter modules only; add a `FakeLlmConfigurationProdGuardrailIntegrationTest` assertion that there are no auto beans; set the `spring.ai.model.*=none` properties. |
| Error classifier drift (Spring AI encodes the status in the message only) | M | H | `*ErrorClassifierTest` with real exception instances; `LlmErrorMappingContractTest`. |
| Framework default context injection into the user message changes prompt position | H | H | Custom `SystemPromptContentInjector` / `SystemPromptQueryAugmenter`; `SystemPromptGoldenTest`. |
| Template engines choke on `{`/`}` in RAG context (Spring AI `StTemplateRenderer`) | M | M | Context is passed as a value, never as template text; the golden fixture contains braces. |
| Retrieval without a filter leaks across tenants | L | Critical | The adapter throws without `tenant_id ==`; two-tenant tests on every branch. |
| Embedding prefix lost (silent recall drop) | M | M | Prefix lives in the embedding decorator / store adapter, not in callers; a wiring test asserts the text reaching the fake embedding model starts with `search_query: ` / `search_document: `. |
| Framework structured-output parser is stricter than main's regex (prose-wrapped JSON) | M | M | Fallback to `StructuredOutputParsers` on parse exception; contract cases cover fenced, prose and garbage. |
| LC4j `InputGuardrail` rewrite persisted to memory | M | M | Read-only memory store; reminder outside guardrails; `*ChatMemoryTest`. |
| `LlmResilienceContractValidator` passes vacuously | M | H | Keep facade names; add `ProfileChatEngine`; `LlmResilienceContractValidatorBranchTest`. |
| `@Async` `LinkedInAnalysisService` loses `TenantContext` | M | L | Behavior kept identical on all branches (documented quirk); not fixed in one branch. |
| Build contention on a prod host | M | H | `flock` per branch, `--max-workers=2`, `-Xmx1g`, `--no-daemon`; at most 3 concurrent builds. |
| Parallel agents leak work on unmerged worktree branches (the v1.58 incident class) | M | H | Orchestrator merge-verify loop per the workspace CLAUDE.md before Phase C; every agent reports its branch and SHAs. |
| Spring AI 1.1.x is the maintenance line and becomes dated when main moves to Boot 4 | H | L | Stated in COMPARISON.md; the 2.x deltas (openai-java client) are noted. |
| LC4j guardrail API still marked experimental in 1.22 (unverified) | M | L | Check `@Experimental` annotations at T0-dep; note in COMPARISON.md. |
| Data exposure: branches inherit `specs/052-*` real transcripts from main | H | H | Out of scope to rewrite history here. Comparison and fixtures must never cite them; run the `data-exposure-review` skill before pushing branches to the shared remote. |
| Gemini via `spring-ai-google-genai` dependency conflicts | L | M | Fallback to OpenAI-compatible Gemini endpoint; documented. |

---

## Success Criteria Verification

| # | Criterion | Command / check |
|---|---|---|
| 1 | Both branches compile | `flock /tmp/claude-1001/gradle-<b>.lock ./gradlew :sboot:bootJar -x test` → exit 0 on `impl-langchain4j`, `impl-spring-ai` |
| 2 | Full suite green incl. docker | docker wrapper + `flock … ./gradlew test` → exit 0 on all 3; every test green on `c40dbcf` still green |
| 3 | No new Docker test | `git diff main..impl/<x> --name-only -- '*Test.java' \| xargs grep -l 'AbstractIntegrationTest\|org.testcontainers'` → empty |
| 4 | Parity | `git diff main impl/<x> -- src/sboot/src/main/resources/db/changelog` → empty; `git diff main impl/<x> -- '*/controller/*' '*/dto/*' src/backend/src/main/java/com/interviewme/service/ChatService.java` → empty; `git diff main impl/<x> -- '*/contract/*' ':!*/contract/support/BranchFixtures.java'` → empty |
| 5 | Concerns located | Every C1–C21 row in COMPARISON.md links an existing path; `ls src/ai-chat/src/main/java/com/interviewme/aichat/{lc4j,springai}/*` |
| 6 | Comparison delivered | `docs/ai-frameworks/COMPARISON.md` identical on all 3 (`git diff main impl/<x> -- docs/ai-frameworks` → empty), a verdict per concern, and a data-rule grep (no real names / emails) |
| 7 | Replication rule | `diff <(sed -n '/## Branch model & replication/,/^## /p' CLAUDE.md) <(sed -n '/## Branch model & replication/,/^## /p' AGENTS.md)` → empty, on all 3 branches |
| 8 | Behavior = `c40dbcf` | `tooling/ai-parity/` payload diff empty (or each residual delta listed with reason); local E2E green; Spec 052 eval within baseline |
| 9 | No raw provider HTTP | `grep -rn "RestClient" src/ai-chat/src/main/java/com/interviewme/aichat/client src/backend/src/main/java/com/interviewme/byok/service` → empty on impl branches |

---

## Open Questions / Deferred Decisions

**Resolved during planning:**
- [x] Stock pgvector stores vs custom adapters → **custom adapters over the existing tables** (no schema change; BM25 lanes, NULL-embedding parents and the upsert key kept).
- [x] Starters vs manual beans → **manual beans, non-starter modules** in both frameworks.
- [x] Where `ChatService` changes → **once, on main (Track 0)**, by extracting `ProfileChatEngine`; afterwards it is byte-identical everywhere.
- [x] Guardrail policies (spec Clarification 1) → **1.1.0: prompt-only on all three branches**; policy classes deleted; framework guardrail APIs documented only.
- [x] `LinkedInAnalysisService` quirks (spec Clarification 2) → kept on all branches.
- [x] OpenAI embedding `dimensions=768` → **1.1.0: not sent on any branch** (request identical to `c40dbcf`).
- [x] Deprecated `router.complete` → removed; callers use the identical `completeWithRequest(..).response()` (1.1.0: no `SKILL_EXTRACTION` kind, telemetry unchanged).
- [x] JobFit `[FIT_SCORE:]` tags → not ported to structured output, because that would change chat output.

**Deferred:**
- [ ] Token streaming on public endpoints. A future spec, all branches.
- [ ] Migrating to the stock `PgVectorStore` / `PgVectorEmbeddingStore` tables. A future spec, if a branch is adopted.
- [ ] Rewriting history to remove `specs/052-*` artifacts. Data-exposure track, outside this feature.

---

## References
- [Feature Specification](./spec.md)
- [Project Constitution](../../.specify/memory/constitution.md)
- Verified versions: Maven Central metadata as of 2026-10-09 (langchain4j-bom 1.22.0 / beta32; spring-ai-bom 1.1.8)

## Sign-Off
**Planning Complete:** Yes
**Constitution Validated:** All principles satisfied
**Ready for Implementation:** Yes. Phase 0 blocks the fork.
**Recommended Next Command:** `/speckit.tasks`

**Plan Version:** 1.1.0 · **Last Updated:** 2026-10-10
