# AI framework comparison: manual vs LangChain4j vs Spring AI

> **Status:** skeleton (C-012). Filled in by C-015 from the two WP-INTEG reports. Every `TODO` must be resolved before the branches are tagged.
> **Spec:** [`specs/053-ai-framework-variants/spec.md`](../../specs/053-ai-framework-variants/spec.md) · **Plan:** [`plan.md`](../../specs/053-ai-framework-variants/plan.md) · **Tasks:** [`tasks.md`](../../specs/053-ai-framework-variants/tasks.md)
> **Branches:** `main` (manual reference) · `impl/langchain4j` (LangChain4j 1.22.0 / 1.22.0-beta32) · `impl/spring-ai` (Spring AI 1.1.8)
> **Data rule:** every snippet and example here is synthetic (`Candidate Alpha (tenant 1)`, `Candidate Beta (tenant 2)`, `alpha@example.test`). This file is byte-identical on all three branches.

## Contents

- [Summary verdict](#summary-verdict)
- [Concern-by-concern (C1–C21)](#concern-by-concern-c1c21)
- [Deep dives](#deep-dives)
- [Stays custom in both branches](#stays-custom-in-both-branches)
- [Framework gaps & workarounds](#framework-gaps--workarounds)
- [Dependency & version notes](#dependency--version-notes)
- [Behaviour changes introduced on all branches](#behaviour-changes-introduced-on-all-branches)
- [Migration cost](#migration-cost)
- [Recommendation](#recommendation)

---

## Summary verdict

TODO (C-015): one paragraph, then the scoreboard below.

| # | Concern | Winner | One-line reason |
|---|---|---|---|
| C1 | Model access: multi-provider | TODO | TODO |
| C2 | OpenAI-compatible proxy (claude-proxy :3457/v1) | TODO | TODO |
| C3 | BYOK (per-user key) | TODO | TODO |
| C4 | Resilience / routing / failover / gate | TODO | TODO |
| C5 | Embeddings | TODO | TODO |
| C6 | Ingestion / chunking | TODO | TODO |
| C7 | Vector retrieval with tenant isolation | TODO | TODO |
| C8 | Hybrid lexical (BM25) + RRF | TODO | TODO |
| C9 | Query transformation (multi-query, HyDE) | TODO | TODO |
| C10 | Query routing | TODO | TODO |
| C11 | Re-ranking / contextual compression | TODO | TODO |
| C12 | RAG orchestration + strategies + trace | TODO | TODO |
| C13 | System prompts / templates | TODO | TODO |
| C14 | Input + output guardrails | TODO | TODO |
| C15 | Chat memory / history | TODO | TODO |
| C16 | Streaming | TODO | TODO |
| C17 | Token usage / telemetry / cost | TODO | TODO |
| C18 | Structured output (non-chat callers) | TODO | TODO |
| C19 | Fake model / chaos harness | TODO | TODO |
| C20 | Legacy prompt-only port | TODO | TODO |
| C21 | Health / resilience contract | TODO | TODO |

| Totals | `main` | LangChain4j | Spring AI |
|---|---|---|---|
| AI-plumbing LOC (`cloc`, main code) | TODO | TODO | TODO |
| Custom classes over framework SPIs | n/a | TODO | TODO |
| Concerns fully stock / partly custom / fully custom | n/a | TODO | TODO |

---

## Concern-by-concern (C1–C21)

Package roots: LangChain4j `com.interviewme.aichat.lc4j.<suffix>`, Spring AI `com.interviewme.aichat.springai.<suffix>`. The concern definitions are in the spec's Concern Matrix.

### C1 — Model access: multi-provider

Package suffix: `.model`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C2 — OpenAI-compatible proxy (claude-proxy :3457/v1)

Package suffix: `.model`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C3 — BYOK (per-user key)

Package suffix: `.byok`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C4 — Resilience / routing / failover / gate

Package suffix: `.routing`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- Retries are disabled on both (`maxRetries(0)` / `spring.ai.retry.max-attempts=1`): the gate, weighted round-robin and single-pass failover stay custom.

### C5 — Embeddings

Package suffix: `.embedding`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C6 — Ingestion / chunking

Package suffix: `.ingestion`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C7 — Vector retrieval with tenant isolation

Package suffix: `.retrieval`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- The tenant is passed explicitly (real query metadata / filter expression), never derived from `chatMemoryId` or the `TenantContext` thread-local (public chat has none).

### C8 — Hybrid lexical (BM25) + RRF

Package suffix: `.retrieval`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- Known asymmetry: Spring AI ships no RRF `DocumentJoiner` (custom on that branch); LangChain4j has `ReciprocalRankFuser` in `DefaultContentAggregator`. BM25 (Postgres full-text) is custom on both.

### C9 — Query transformation (multi-query, HyDE)

Package suffix: `.query`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- HyDE is custom on both branches.

### C10 — Query routing

Package suffix: `.query.routing`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- Known asymmetry: Spring AI 1.1.8 has no `QueryRouter`; the Spring AI branch uses a custom `DocumentRetriever` that classifies via `ChatClient...entity(..)` and filters `content_type IN [...]`.

### C11 — Re-ranking / contextual compression

Package suffix: `.rerank`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- Known asymmetry: Spring AI core ships no reranker (custom `DocumentPostProcessor`s). LangChain4j's `CompressingQueryTransformer` compresses the *query*, not documents, so document compression is custom on both. The LLM reranker is custom on both (LangChain4j only fills a `ScoringModel` SPI).

### C12 — RAG orchestration + strategies + trace

Package suffix: `.rag`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- Prompt placement is load-bearing: claude-proxy flattens system + history into one prompt. Default context injection (LangChain4j `DefaultContentInjector`, Spring AI `ContextualQueryAugmenter`) puts CONTEXT in the user message; both branches use a custom injector / augmenter that keeps CONTEXT in the system prompt, before the FINAL SCOPE CHECK.

### C13 — System prompts / templates

Package suffix: `.prompt`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C14 — Input + output guardrails

Package suffix: `.guardrail`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- Known asymmetry: Spring AI has no first-class guardrail API (only `SafeGuardAdvisor` + custom `CallAdvisor`s); LangChain4j has `InputGuardrail` / `OutputGuardrail`. Both wrap the shared `aichat.guardrail.policy.*` (REQ-014).

### C15 — Chat memory / history

Package suffix: `.memory`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C16 — Streaming

Package suffix: `.streaming`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- Public path is blocking on all branches; token streaming is a showcase-only, unwired code path on the impl branches (REQ-010).

### C17 — Token usage / telemetry / cost

Package suffix: `.telemetry`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

#### Known notes (pre-filled)

- `LlmUsageContext` is a thread-local and stays valid because public paths remain blocking. On Spring AI the advisor context is the cleaner carrier where possible. `OpenAiUsage` normalisation stays custom on both.

### C18 — Structured output (non-chat callers)

Package suffix: `.structured`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C19 — Fake model / chaos harness

Package suffix: `.fake`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C20 — Legacy prompt-only port

Package suffix: `.structured`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

### C21 — Health / resilience contract

Package suffix: `.routing`

#### Files

- **main:** TODO
- **lc4j:** TODO
- **springai:** TODO

#### Snippets

TODO: the equivalent core lines on each branch, copied from code that compiles on that branch.

#### LOC & custom-vs-stock

| | main | lc4j | springai |
|---|---|---|---|
| LOC | TODO | TODO | TODO |
| Stock framework types used | n/a | TODO | TODO |
| Custom code over framework SPIs | n/a | TODO | TODO |

#### Testability

TODO: how the concern is tested on each branch (fake model, in-memory store, contract test that covers it).

#### Verdict

TODO

---

## Deep dives

### RAG service side by side

TODO: `main` `RagService` fallback chain vs LangChain4j `RetrievalAugmentor` per `RagStrategy` vs Spring AI `RetrievalAugmentationAdvisor` per strategy. Use the reference twins (`aichat/service/reference/BasicHybridRerankRagService` and its counterparts) as the shared example.

### Guardrails

TODO: shared `aichat.guardrail.policy.*` wired manually (main) vs `InputGuardrail` / `OutputGuardrail` (lc4j) vs `CallAdvisor` + `SafeGuardAdvisor` (springai). Show that a `Rewrite` verdict changes only the outgoing request and is never persisted.

### System prompts

TODO: `rag-instructions.json` stays the source on all branches (`promptTemplateHash` unchanged). `StringBuilder` assembly vs `PromptTemplate` / `SystemMessageProvider` vs `PromptTemplate` / `SystemPromptTemplate`. Template escaping of `{ } {{x}} <x>` in context (golden tests).

### Routing

TODO: `LlmRouterService` (semaphore gate, weighted round-robin, single-pass failover, fake short-circuit) vs routing decorator `ChatModel` (lc4j) vs routing `ChatModel` / `CallAdvisor` chain (springai). Error classification into the same `LlmErrorCategory`.

### Multi-tenant filtering: Hibernate `tenantFilter` vs metadata filter

TODO: JPA entities use the Hibernate `tenantFilter`; RAG on `main` uses native SQL `WHERE tenant_id = :t AND content_type <> 'JOB_POSTING'`. The impl branches translate a framework metadata filter (`dynamicFilter` / `FilterExpression`) into the same SQL in a custom store adapter, and fail closed (`MissingTenantFilterException`) when the tenant clause is missing. Cover the public chat path (no `TenantContext`, tenant from profile slug).

---

## Stays custom in both branches

Neither framework removes these; each impl branch keeps (or re-hosts) custom code for them:

- Postgres full-text (BM25) retrieval lanes;
- parent-child chunk expansion;
- HyDE;
- the LLM-based reranker (LangChain4j only provides the `ScoringModel` SPI);
- document compression;
- GraphRAG over LadybugDB (`GraphRagService` queries are domain code);
- the multi-provider registry, weighted round-robin load balancing and failover;
- the concurrency gate;
- pricing (`LlmPricingService`);
- `OpenAiUsage` normalisation (bogus usage from claude-proxy);
- the `RagTrace` / `StageEvent` data model;
- the store adapters over the existing `content_embedding` / `document_chunk` tables;
- the read-only chat memory stores over `chat_message`;
- Spring AI only: the query router, the RRF joiner and the reranker.

---

## Framework gaps & workarounds

### Spring AI 1.1.8

| Gap | Workaround on `impl/spring-ai` |
|---|---|
| No `QueryRouter` | Custom `DocumentRetriever` classifying via `ChatClient...entity(..)` → `content_type IN [...]` (C10) |
| No first-class guardrail API | Custom `GuardrailCallAdvisor` + `SafeGuardAdvisor` for keywords (C14) |
| No RRF `DocumentJoiner` | Custom `RrfDocumentJoiner` (C8) |
| No reranker in core | Custom `LlmRerankPostProcessor` (C11) |
| Provider HTTP status only available in exception text | TODO: classifier detail (C4) |
| `ContextualQueryAugmenter` puts CONTEXT in the user message | Custom `SystemPromptQueryAugmenter` (C12) |
| TODO | TODO (gaps hit during S-WP-*) |

### LangChain4j 1.22.0

| Gap | Workaround on `impl/langchain4j` |
|---|---|
| pgvector module and Spring Boot starters are beta | Not used: custom `EmbeddingStore` adapters over existing tables, models built manually (C1, C7) |
| Guardrail API maturity | TODO (C14) |
| `CompressingQueryTransformer` compresses the query, not documents | Custom compressing aggregator step (C11) |
| `DefaultContentInjector` puts CONTEXT in the user message | Custom `SystemPromptContentInjector` (C12) |
| TODO | TODO (gaps hit during L-WP-*) |

### Neither framework

Postgres full-text retrieval, HyDE, LLM-as-reranker.

---

## Dependency & version notes

| | `main` | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|---|
| Platform | Spring Boot 3.5.16 | same | same |
| AI BOM | none (`langchain4j` 1.11.0 used only by `QueryRoutingConfig`) | `dev.langchain4j:langchain4j-bom:1.22.0` (beta `1.22.0-beta32`) | `org.springframework.ai:spring-ai-bom:1.1.8` (2.x needs Boot 4, excluded) |
| Starters / auto-config | n/a | none | none (non-starter modules; `spring.ai.model.chat=none`, `spring.ai.model.embedding=none`, `spring.ai.retry.max-attempts=1` as defence in depth) |
| Jackson | Boot pin | Boot pin 2.21.4 (LC4j wants 2.22.1) — TODO: was the fallback override needed? | Boot pin |
| Gemini | hand-rolled client | `langchain4j-google-ai-gemini` | `spring-ai-google-genai` — TODO: or OpenAI-compatible fallback endpoint if it conflicted |
| pgjdbc | 42.7.11 | 42.7.11 (no `langchain4j-pgvector`) | 42.7.11 |
| Added jar weight | n/a | TODO | TODO |

---

## Behaviour changes introduced on all branches

Approved changes made on `main` before the fork, so all three branches carry them (Track C-0):

- **C-006 — Neutral BYOK seam.** `ByokModelSpec` (key redacted in `toString`) and `LlmRouterService.completeWithByokModel(..)` replace `completeWithByokClient(LlmClient, ..)`. `ByokAwareLlmRouter.mapErrorCode` now maps from `LlmErrorCategory` (AUTH → `INVALID_API_KEY`, CLIENT → `MODEL_NOT_FOUND`, RATE_LIMIT_QUOTA → `RATE_LIMITED`, else `PROVIDER_UNREACHABLE`); a non-404 4xx now reads `MODEL_NOT_FOUND`. `SkillExtractionService` is now audited with `requestKind = SKILL_EXTRACTION`.
- **C-007 — Shared guardrail policies (REQ-014).** Code-level `AntiInjectionPolicy`, `ScopePolicy`, `PiiRedactionPolicy`, `IdentityPolicy`, `NoMarkdownPolicy` returning `Pass | Block | Rewrite`. Input: anti-injection, scope, PII; an input block skips RAG + LLM and answers with provider `guardrail`. Output: identity, no-markdown, PII (redacts CPF / card numbers only). A `Rewrite` never reaches persistence. Trace warnings `guardrail:<policy>:<block|rewrite>`.
- **C-008 — OpenAI embeddings send `dimensions`** (`ai.embedding.dimension`, default 768), matching the framework embedding models.
- TODO (C-015): any further change that had to land on all three branches, with its commit.

Domain code touched outside injection points (parity rule 5): TODO.

---

## Migration cost

TODO: effort to move `main` to each framework, from the WP reports — files added / deleted / adapted, tests rewritten, risk areas (prompt placement, tenant filter, usage normalisation), ongoing maintenance cost (beta modules, release cadence, merge friction observed in C-016).

| | LangChain4j | Spring AI |
|---|---|---|
| Files added | TODO | TODO |
| Files deleted | TODO | TODO |
| Tests rewritten | TODO | TODO |
| Merge friction on `main` → impl sync | TODO | TODO |

---

## Recommendation

TODO (C-015): which variant (or staying manual) for this codebase, under which conditions, and what would change the answer.
