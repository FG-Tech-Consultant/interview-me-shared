# Tasks: AI framework variants (LangChain4j vs Spring AI)

**Feature ID:** 053-ai-framework-variants
**Status:** Done — owner review 1.1.0: behavior baseline = `c40dbcf` on all branches; C-007 / C-008 and the C-006 behavior deltas reverted on `main` (C-019); both impl branches behave like `main` (C-021, C-022: docker suite, payload parity, replay/live E2E); COMPARISON.md rewritten (C-023); data-exposure review before push (C-018)
**Created:** 2026-10-09
**Last Updated:** 2026-10-11
**Spec:** [spec.md](./spec.md) · **Plan:** [plan.md](./plan.md)

> **In this repository.** These tasks, their commit SHAs and their numbers are the record of the snapshot repository (`interview-me-shared`, reference `c40dbcf`). Here the reference is this repository's `main` (v1.93.0); the port into this repository (the two impl branches), their commits and gate numbers against `main` are in [port-plan.md](./port-plan.md).

> **Data rule.** Outsiders read this repository. Every fixture, snippet, doc line and commit message is **synthetic**: "Candidate Alpha (tenant 1)", "Candidate Beta (tenant 2)", `acme-widgets`, `alpha@example.test`. Nothing may be copied from `rag_audit`, `chat_message`, `visitor` or `specs/052-*`.

---

## How this file is organised

There are three task tracks:

| Track | Prefix | Branch | Runs |
|---|---|---|---|
| Common (Track 0 + Phase C) | `C-NNN` | `main` | **Serial.** C-001…C-014 must land before either impl branch is forked. C-015…C-018 run after both impl branches are green. |
| LangChain4j | `L-NNN` | `impl/langchain4j` | In parallel with the S track. |
| Spring AI | `S-NNN` | `impl/spring-ai` | In parallel with the L track. |

Each impl track is split into **work packages (WPs)** with mirrored ids. The same concern always lands in the WP with the same suffix, and `L-0xx` ↔ `S-0xx` are twins (same number = same concern):

| WP suffix | Concerns | Tasks | Runs |
|---|---|---|---|
| `WP-FOUND` | deps/BOM, C1, C2, C3, C4, C5, C17, C19, C21, router facade, fakes | `*-001`…`*-015` | Serial, first. Must compile and be green before anything else forks. |
| `WP-RAG` | C6, C7, C8, C9, C10, C11, C12, reference twin | `*-020`…`*-030` | Parallel, in its own worktree, branched from the WP-FOUND commit. |
| `WP-PROMPT` | C13, C14, C15, C16, the `ProfileChatEngine` implementation | `*-040`…`*-046` | Parallel, in its own worktree. |
| `WP-CALLERS` | C18, C20, the BYOK-aware model accessor for callers | `*-060`…`*-066` | Parallel, in its own worktree. |
| `WP-INTEG` | merge, dead-code removal, full verification, parity gates | `*-080`…`*-085` | Serial, last. |

### Ownership rule for parallel WPs

The three parallel WPs of a branch run at the same time in separate git worktrees. **They must not edit the same files.** Each WP lists its owned paths. A WP may *read* anything, but it writes only:

- its owned paths;
- new files under its owned packages.

Specifically:

- **Gradle build files** (`src/build.gradle.kts`, `src/*/build.gradle.kts`, `src/settings.gradle.kts`, `src/gradle.properties`) are edited **only in WP-FOUND**. A parallel WP that needs a dependency stops and reports it as a blocker; the integrator adds it in WP-INTEG.
- **`application*.yml`** and `AiProperties` are WP-FOUND only. No new `ai.*` keys are allowed (parity rule 2).
- **Contract tests** under `*/src/test/java/com/interviewme/contract/**` are never edited on an impl branch, **except** the per-branch fixture files in `contract/support/` (each fixture file is owned by exactly one WP; see C-010).
- **`LlmRouterService`** public API is frozen after WP-FOUND. Parallel WPs consume the branch accessors WP-FOUND adds (`chatModel(..)` / `chatClient(..)` / `chatClientBuilder()`).

### Build-resource rule (every Gradle call, every agent)

The host also serves production. Always:

```bash
cd <worktree>/src
flock /tmp/claude-1001/gradle-<branch>.lock ./gradlew <tasks> --no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1g
#   <branch> = main | impl-langchain4j | impl-spring-ai   (parallel WPs of one branch share its lock)
```

- Never run under `sudo`.
- Never edit `gradle.properties` to tune memory; use the `-D` flag above.
- No Docker: `-PexcludeDocker` is mandatory on every `test` run (C-001).

### Worktree / reporting contract (every WP agent)

- WP-FOUND works on the impl branch itself, in `/var/opt/workspaces/interview-me-shared/.worktrees/<branch-slug>` (for example `.worktrees/impl-langchain4j`).
- A parallel WP works in `/var/opt/workspaces/interview-me-shared/.worktrees/<branch-slug>-<wp>` (for example `.worktrees/impl-langchain4j-wp-rag`) on branch `wip/<branch-slug>/<wp>`, created from the WP-FOUND commit.
- Each WP commits on its own branch and **does not push**.
- When finished, each agent returns:
  1. its branch name;
  2. its commit SHAs;
  3. the sentence "these commits live on branch X, NOT yet on impl/<x>";
  4. the tests it ran and their result (or "not run").
- Only WP-INTEG merges.

### Status legend

`[ ]` not started · `[P]` in progress · `[X]` done · `[B]` blocked (add note) · `[S]` skipped (add reason)

### Principle tags (constitution v2.5.0)

`[SIMPLE]` P1 · `[JAVA21]` P3 · `[DATA]` P4 tenant isolation · `[AI]` P5 · `[OBSERV]` P6 · `[SECURITY]` P7 · `[TENANT]` P8 · `[BILLING]` P9 · `[MODULAR]` P10 · `[DATABASE]` P11 · `[ASYNC]` P12 · `[EVENTS]` P14 · `[PARITY]` the spec's BRANCH PARITY RULE · `[TEST]` testing

---

## Track C — Common (on `main`)

### Phase C-0: Prepare `main` (serial, blocks the fork)

Work in `/var/opt/workspaces/interview-me-shared` on `main` (or a `wip/main/track0` branch merged with a fast-forward). Every step keeps `main` compiling and its unit suite green. **No behaviour change** except the three changes the plan explicitly approves: OpenAI `dimensions=768`, `SkillExtraction` `requestKind`, and the code-level guardrail policies.

- [X] **C-001** [TEST] Docker test tag and `-PexcludeDocker`
  - Add `@Tag("docker")` to `backend/src/test/java/com/interviewme/integration/AbstractIntegrationTest.java` (`@Tag` is `@Inherited`).
  - Add it to every test class that uses Testcontainers directly: `grep -rlE "AbstractIntegrationTest|PostgreSQLContainer|@Testcontainers" src/*/src/test`.
  - In `src/build.gradle.kts` `subprojects {}`: `tasks.withType<Test>().configureEach { useJUnitPlatform { if (project.hasProperty("excludeDocker")) excludeTags("docker") } }`.
  - The modules' own `useJUnitPlatform()` calls (ai-chat, backend, sboot, linkedin) must not reset the tag filter. Either remove them or move the filter into each module, and verify it with `--dry-run` and a test report.
  - Done when `./gradlew test -PexcludeDocker` reports zero Testcontainers classes executed.

- [X] **C-002** [MODULAR] [PARITY] Extract `RetrievedDocument` to a top-level record
  - Create `ai-chat/.../aichat/service/RetrievedDocument.java`, with the same components as `HybridRetrievalService.RetrievedDocument`.
  - Update its imports in `RagTrace`, `RagTraceTest`, `HybridRetrievalService`, `RagService` and `BasicHybridRerankRagService`.
  - Why: `RagTrace` and `RagTraceTest` must stay byte-identical across branches, and the impl branches delete `HybridRetrievalService`.
  - Done note: kept as a (mutable) class, not a record — RRF ranks/scores and parent text are set after construction. Factories and rank setters made public for adapters.

- [X] **C-003** [MODULAR] [PARITY] Extract `ProfileChatPromptAssembler` + `ProfilePromptFacts`
  - Location: `backend/.../service/chat/`.
  - Pure function. `systemPrompt(ProfilePromptFacts, String context, Set<String> disabled, String experimental)` is moved from `ChatService.buildSystemPrompt`. `withTurnReminder(List<LlmChatMessage>)` holds the sandwich logic. `templateHash()` returns the SHA of `rag-instructions.json`.
  - `ProfilePromptFacts` is a record.
  - Byte-identical output to today.
  - Done note: also `withTurnReminder(history, disabled)` (Spec 045 gating), `offTopicResponse()`, `fromJson(raw)` for fixtures, and `hasBeyondWorkBlock` moved here.

- [X] **C-004** [MODULAR] `HistoryWindow`
  - Place it in **`ai-chat`** at `com.interviewme.aichat.history.HistoryWindow`, not in `backend` as the plan says. The framework memory stores live in `ai-chat` and must call it; `ChatMessage` is already an `ai-chat` type.
  - Signature: `List<LlmChatMessage> select(List<ChatMessage> recent, int n, boolean freshContext, String question)`.
  - Rules: last N, FAILED turns skipped, `freshContext` = only the question.

- [X] **C-005** [MODULAR] [PARITY] `ProfileChatEngine` seam
  - In `backend/.../service/chat/`, create `ProfileChatEngine`, `ProfileChatTurn`, `ProfileChatOutcome` and `ManualProfileChatEngine`. The engine holds RAG, prompt assembly, history and the LLM call extracted from `ChatService.doProcessInternal`.
  - `ChatService` keeps billing, session, persistence and the degraded fallback, and delegates to the engine.
  - Re-enable the two `@Disabled` `ChatServiceTest` happy-path tests against an engine mock.
  - After this task, `ChatService.java` must never change on an impl branch.
  - Done note: an LLM outage is returned as `ProfileChatOutcome.degraded()` (not thrown) so ChatService can still audit retrieval. All three `@Disabled` processMessage tests re-enabled (the refund one now asserts the degraded turn).

- [X] **C-006** [AI] [SECURITY] Neutral BYOK seam + router API cleanup — *behavior deltas reverted in C-019 (seam kept)*
  - Add the `ByokModelSpec` record `(provider, baseUrl, model, char[] apiKey, String configHash)`. It lives in `ai-chat` `com.interviewme.aichat.byok`, and its `toString` redacts the key.
  - Add `LlmRouterService.completeWithByokModel(Long tenantId, Long userId, String requestKind, ByokModelSpec spec, String system, List<LlmChatMessage> history)`.
  - Move `backend/.../byok/service/ByokLlmClientFactory` to `ai-chat/.../aichat/byok/ByokLlmClientFactory`. This is a package move, so the router (in `ai-chat`) can build the client. Callers (`ByokAwareLlmRouter`, `UserLlmConfigService.testConnection`) switch to `completeWithByokModel` and stop importing `aichat.client.LlmClient`.
  - Remove `completeWithByokClient(LlmClient, ..)`.
  - Move `SkillExtractionService` to `completeWithRequestAudited(.., "SKILL_EXTRACTION", ..)` and delete the deprecated `complete(..)`.
  - `ByokAwareLlmRouter.mapErrorCode` uses `LlmErrorCategory` from `LlmErrorClassifier` instead of string matching.
  - Done note: `testConnection` uses `aichat.byok.ByokConnectionProbe` (not the router) — keeps the probe untracked/unalerted as before and keeps the BYOK settings controllers outside the resilience validator. `LlmClientAdapter` (sboot) was a second caller of `complete(..)`; it now uses `completeWithRequest(..).response()` (identical). mapErrorCode: AUTH→INVALID_API_KEY, CLIENT→MODEL_NOT_FOUND, RATE_LIMIT_QUOTA→RATE_LIMITED, else PROVIDER_UNREACHABLE (a non-404 4xx now reads MODEL_NOT_FOUND).

- [~] **C-007** ~~[SECURITY] [PARITY] Shared guardrail policies (REQ-014)~~ — **SUPERSEDED by C-019 (owner review 1.1.0): removed from all runtime paths and deleted; guardrails are prompt text only.** Original text kept for the record:
  - In `ai-chat/.../aichat/guardrail/policy/`, create the sealed `GuardrailVerdict` (`Pass | Block(reason, replyText) | Rewrite(newText)`) and the policies `AntiInjectionPolicy`, `ScopePolicy`, `PiiRedactionPolicy`, `IdentityPolicy` and `NoMarkdownPolicy`, each exposing `GuardrailVerdict check(String text)`.
  - Wire them manually in `ManualProfileChatEngine`:
    - input: anti-injection, scope, PII;
    - output: identity, no-markdown, PII.
  - A `Rewrite` changes only the outgoing request and is never persisted.
  - Keep the policies conservative (high-precision patterns) so behaviour on real traffic barely changes. List each one in COMPARISON.md as new behaviour on all three branches.
  - Done note: toggles: antiInjection, scope/offTopic, personalData, identity, noMarkdown. Input block skips RAG + LLM and answers with provider `guardrail`. Output PII redacts CPF/card only (candidates may publish email/phone). Trace warnings `guardrail:<policy>:<block|rewrite>`.

- [~] **C-008** ~~[AI] `OpenAiEmbeddingClient` sends `dimensions: 768` (parity fix, plan C5).~~ — **SUPERSEDED by C-019: request identical to `c40dbcf` (no `dimensions`).**
  - Done note: sends `ai.embedding.dimension` (default 768).

- [X] **C-009** [AI] Add `"ProfileChatEngine"` to `LlmResilienceContractValidator.LLM_ENTRYPOINT_SIMPLE_NAMES`.
  - Done note: the constant is `LLM_TYPES`; matching now also checks implemented interface simple names (the bean class is `ManualProfileChatEngine`).

- [X] **C-010** [TEST] [PARITY] Framework-agnostic contract tests + per-branch fixtures
  - Test locations:
    - `ai-chat/src/test/java/com/interviewme/contract/`: `HistoryWindowContractTest`, `RagTenantIsolationContractTest`, `HybridRrfOrderContractTest`, `LlmErrorMappingContractTest`, `UsageTrackingContractTest`, `GuardrailPolicyContractTest`, `JudgeParsingContractTest`.
    - `backend/src/test/java/com/interviewme/contract/`: `SystemPromptGoldenTest` (golden files under `backend/src/test/resources/contract/prompt/*.txt`, including a context with `{ } {{x}} <x>`), `ChatDegradedContractTest`, `StructuredOutputContractTest`, `GuardrailEngineContractTest` (the rewrite is not stored).
  - The plan describes one `BranchFixtures` file. This task replaces it with **one fixture class per concern** under `contract/support/`, so each impl WP owns exactly one fixture file:

    | Fixture file | Module | Builds | Owner on impl branches |
    |---|---|---|---|
    | `RouterFixtures` | ai-chat | `scriptedRouter(..)`, `failingRouter(kind)`, usage spy | WP-FOUND |
    | `RagFixtures` | ai-chat | `ragService(inMemoryRepos)` over Map-backed fake `ContentEmbeddingRepository` / `DocumentChunkRepository` (cosine in Java) | WP-RAG |
    | `EngineFixtures` | backend | `profileChatEngine(scripted or failing)` | WP-PROMPT |
    | `StructuredFixtures` | backend + ai-chat (judge) | `structured(caller, raw)` | WP-CALLERS |

  - Only `contract/support/**` may differ between branches. Everything else under `contract/` is byte-identical.
  - Fixtures use synthetic tenants Alpha (1) and Beta (2) only. No Docker, no Spring context with a DataSource.
  - Done note: 165 contract tests (ai-chat 97, backend 68), green on main. Deviations:
    - Router tests run the facade over a real HTTP client against `contract/OpenAiStubServer` (in-process JDK `HttpServer`, OpenAI wire format), so each branch's own client and exception stack is exercised. `RouterFixtures` exposes `openAiCompatible(baseUrl)` → `Harness(router, usage(), failures())` instead of `scriptedRouter(..)` / `failingRouter(kind)`; the failure kind is the stub's reply. "Timeout" is a refused connection (category TIMEOUT); a real read timeout is not tested (the read timeout is env-only on main).
    - `StructuredFixtures` has one typed method per caller (`salary`, `jobPosting`, `skills`, `linkedInScore`, `linkedInDraft`; ai-chat: `judge`) instead of `structured(caller, raw)`. `raw == null` means the LLM call failed (not used for the two LinkedIn callers, whose retry path sleeps 6 s).
    - `EngineFixtures.engine(instructionsJson, messageRepo, retrievedContext, answers...)` (answer `LLM_DOWN` = that call fails) plus `promptAssembler(json)`; `SystemPromptGoldenTest` builds the assembler through it.
    - Byte-identical shared helpers outside `support/`: `ContractCorpus`, `ContractEmbeddings`, `OpenAiStubServer` (ai-chat); `ContractInstructions`, `ContractChat`, `InMemoryChatMessages` (backend).
    - Extra class `EngineTurnContractTest` (prompt/history/reminder sent to the model, empty-context fallback, degraded outcome not thrown).
    - Golden prompts use the real `sboot/.../rag-instructions.json`: editing it requires regenerating `backend/src/test/resources/contract/prompt/*.txt` on main (mismatches are written to `backend/build/contract-golden/`). Verified the assembler body against the pre-C-003 `ChatService.buildSystemPrompt`: identical.
    - Pinned main behaviours worth a COMPARISON.md line: prose-wrapped JSON falls back for LinkedIn score (no balanced-brace extraction) and is kept verbatim as an OTHER draft; salary/skills/judge extract it.
    - Gap seen, not fixed (out of scope): input PII redaction rewrites only the current question; an email from an earlier turn is sent unredacted on later turns (stored history keeps the original).

- [X] **C-011** [PARITY] "Branch model & replication" section in `CLAUDE.md` and `AGENTS.md`
  - Put identical text in the repo root `CLAUDE.md` and `AGENTS.md`, and a one-line pointer in `src/CLAUDE.md` / `src/AGENTS.md`.
  - Content (REQ-011):
    - the three branches and their roles;
    - a summary of the parity rule, linking `specs/053-ai-framework-variants/spec.md`;
    - "a change to a feature on any branch MUST be mirrored on the other two before any of them is tagged";
    - the sync procedure `git checkout impl/<x> && git merge main` (merge, never rebase), then re-implement conflicts idiomatically, `bootJar`, `test -PexcludeDocker`, push;
    - non-plumbing fixes go to `main` first;
    - contract tests are edited only on `main`, and `contract/support/**` is per-branch;
    - where each concern lives (link to the Concern Matrix and COMPARISON.md);
    - the data rule.
  - Done when `diff <(sed -n '/## Branch model & replication/,/^## /p' CLAUDE.md) <(sed -n '/## Branch model & replication/,/^## /p' AGENTS.md)` is empty.

- [X] **C-012** [SIMPLE] `docs/ai-frameworks/COMPARISON.md` skeleton
  - Headings:
    - Summary verdict;
    - C1–C21, each with sub-headings Files (main / lc4j / springai), Snippets, LOC & custom-vs-stock, Testability, Verdict, plus `TODO` markers;
    - deep dives (RAG service, Guardrails, System prompts, Routing, Multi-tenant filtering: Hibernate `tenantFilter` vs metadata filter);
    - Framework gaps & workarounds;
    - Dependency & version notes;
    - Behaviour changes introduced on all branches (C-006, C-007, C-008);
    - Migration cost;
    - Recommendation.
  - Pre-fill the "Stays custom in both" list and the known asymmetries from the spec Notes.

- [X] **C-013** [TEST] Verify `main`
  - `bootJar -x test`, `test -PexcludeDocker`, and `--tests 'com.interviewme.contract.*'`, all green.
  - Run a data-rule grep over the new files (no real names, employers or emails).
  - Commit (one commit or a short series) on `main`.
  - **Done (2026-10-10):** `clean :sboot:bootJar test -PexcludeDocker` green: ai-chat 25 classes / 229 tests, backend 188 / 766, linkedin 1 / 4, sboot 9 / 30, all 0 failures, 0 errors, 0 skipped. Contract run (`:ai-chat:test :backend:test --tests 'com.interviewme.contract.*'`): 16 classes, 165 tests, 0 failures. Data-rule grep over lines added since the pre-053 baseline: only synthetic data (`*@example.test`, Candidate Alpha/Beta). `.worktrees/` added to `.gitignore` before the fork. This commit is the fork point for C-014.

- [X] **C-014** [PARITY] Fork
  - `git branch impl/langchain4j <C-013 sha>` and `git branch impl/spring-ai <C-013 sha>`.
  - Create worktrees `.worktrees/impl-langchain4j` and `.worktrees/impl-spring-ai`.
  - In each impl branch, change the one-line "this branch's role" in the replication section (REQ-001). That role line sits **outside** the identical section.
  - Done when `git merge-base impl/langchain4j impl/spring-ai` equals the C-013 commit.
  - **Done (2026-10-10):** FORK=`b43af28` (C-013 commit). `impl/langchain4j` → worktree `.worktrees/impl-langchain4j`, role-line commit `1ebd0d7`; `impl/spring-ai` → worktree `.worktrees/impl-spring-ai`, role-line commit `5c9419f`. `git merge-base` = `b43af28`. The replication section still diffs clean across branches.

### Phase C-1: After both impl branches are green (serial)

- [X] **C-015** [OBSERV] Fill `COMPARISON.md` on `main`
  - Sources: the two WP-INTEG reports (concern → path map, LOC from `cloc` per package, gaps hit).
  - Snippets are copied from code that compiles on each branch.
  - Write a verdict per C1–C21 (winner or tie, with a one-line reason), the deep dives, the migration cost and the recommendation.
  - State honestly the Spring AI gaps (no QueryRouter, no guardrail API, no RRF joiner, no reranker, status code only in exception text) and the LangChain4j gaps (guardrail API maturity, beta modules, `CompressingQueryTransformer` ≠ document compression).
  - **Done (2026-10-10):** `COMPARISON.md` written in pt-BR (audience: owner and invited readers): side-by-side excerpts from all three branches per concern, C1–C21 verdict table (LangChain4j 10, Spring AI 2, tie 9), scorecard (LOC, jars, 8 criteria), gaps, dependency notes, behaviour changes, migration cost and recommendation (keep `main` manual for now; LangChain4j if a framework is adopted). Also corrected the RRF tie-break wording in `plan.md` (first-seen lane order, not `docKey` ascending; the L-022 / S-022 lines below carry the original wording on `main`).

- [X] **C-016** [PARITY] Sync
  - Run `git checkout impl/<x> && git merge main` for both impl branches. This exercises Scenario 5.
  - Re-run `bootJar` and `test -PexcludeDocker` on each.
  - **Done (2026-10-10):** `git merge --no-ff main` into both branches with no conflicts (main only changed docs/specs). `clean :sboot:bootJar test -PexcludeDocker` green on both: `impl/langchain4j` 1180 tests (ai-chat 344, backend 800, sboot 32, linkedin 4), `impl/spring-ai` 1242 tests after the C-017 fix (ai-chat 361, backend 844, sboot 33, linkedin 4); 0 failures, 0 errors, 0 skipped. Lock `gradle-main`.

- [X] **C-017** [PARITY] Parity gates (plan § Success Criteria Verification 1–8) on each impl branch. The checks:
  - changelog diff, controller/DTO/`ChatService` diff, `contract/` diff excluding `contract/support/**`, and `docs/ai-frameworks` diff are all empty;
  - the replication-section diff is empty;
  - the no-`RestClient` grep finds nothing;
  - no new test imports `org.testcontainers` / `AbstractIntegrationTest`.
  - **Done (2026-10-10):** on both branches: changelog, `contract/` (excluding `support/`), `docs/ai-frameworks`, `src/build.gradle.kts` diffs against `main` are empty; the replication-section diff is empty (also on `main`); no new test file uses Testcontainers / `AbstractIntegrationTest` (the only touched one is `AbstractIntegrationTest` itself, dead `llmClient()` bean removed). The controller/DTO/`ChatService` diff shows only the planned deletion of `common/dto/ai/{LlmClient,LlmRequest,LlmResponse}` (L-063 / S-063). Gate 8 was red on `impl/spring-ai` (`catch (RestClientException)` in `UserLlmConfigService.testConnection`); fixed by making `ByokConnectionProbe` hand back only `HttpClientErrorException` / `HttpServerErrorException` / `ResourceAccessException` (any other `RestClientException` → `ResourceAccessException`, still PROVIDER_UNREACHABLE) and catching `HttpServerErrorException | ResourceAccessException`, as on `impl/langchain4j`; new `ByokConnectionProbeErrorMappingTest` (4). Gate 8 now empty on both.

### Phase C-2: Owner review 1.1.0 — behavior baseline `c40dbcf` (serial on `main`, then each impl branch)

The owner rejected the 1.0.0 result: `main`'s behavior had changed with only unit tests as evidence. The main strategy is deliberate — guardrails live ONLY as prompt text and the model validates; no pre-emptive blocking, input classifier, regex PII redaction or output rewriting in the request path (cost + over-blocking). All three branches must behave exactly like `c40dbcf`.

- [X] **C-019** [AI] [PARITY] Restore `main` to `c40dbcf` behavior, keeping the behavior-neutral seams
  - Remove C-007 entirely: no input block / PII redaction / output rewrite / `guardrail` provider rows / `guardrail:*` trace warnings; delete `aichat.guardrail.policy.*`, `GuardrailPoliciesTest`, `GuardrailPolicyContractTest`, `GuardrailEngineContractTest` and the enforcement cases of `ManualProfileChatEngineTest` (replaced by a no-enforcement assertion).
  - C-006 deltas: `ByokAwareLlmRouter.mapErrorCode` back to the message-text rule on the exception + direct cause (a 400 is `PROVIDER_UNREACHABLE` again); `ByokLlmClientFactory.preflight(spec)` keeps client-construction failures before the try (they propagate without a FAILED `recordTestResult`, as before); `ByokModelSpec` keeps a null key null; `ByokConnectionProbe` builds the client, builds the request, and times only the provider call (same latency semantics, same caught exceptions and codes in `testConnection`); `SkillExtractionService` uses `completeWithRequest(..).response()` = the removed `complete(..)` (no `SKILL_EXTRACTION` kind).
  - C-008: `OpenAiEmbeddingClient` restored byte-for-byte to `c40dbcf`.
  - Pin `AbstractIntegrationTest` to `pgvector/pgvector:0.8.6-pg18-bookworm`.
  - Kept as behavior-neutral (each checked against `git diff c40dbcf..main`): `ProfileChatEngine` / `ManualProfileChatEngine` (same step order, same warnings, same LLM call and catch scope), `ProfileChatPromptAssembler` (verbatim, golden-tested), `HistoryWindow` (same window/skip rule), `RetrievedDocument` (class move), `ByokModelSpec` + `completeWithByokModel` (same client, same model override, same source), `LlmClientAdapter` → `completeWithRequest(..).response()` (identical body), `LlmResilienceContractValidator` + `ProfileChatEngine` (keeps the same controllers flagged after the extra hop), the root-build JUnit/`docker` tag config, and the contract tests.
  - Gate: `bootJar` + FULL `test` incl. docker (wrapper) green on `main`.

- [X] **C-020** [TEST] [PARITY] Verify `main` vs `c40dbcf` with `tooling/ai-parity/` (being written concurrently): LLM payload parity, local E2E, Spec 052 eval. One local stack at a time (`flock /tmp/claude-1001/ai-parity-stack.lock`); claude-proxy ≤ 2 concurrent requests; embeddings only through the `tooling/ai-parity/` cassette (ollama reached only for texts not yet recorded; live ollama check in GitHub Actions on merge / manual).
  - **Done (2026-10-11):** full docker suite 1100/1100; scenario `compare.py baseline main` IDENTICAL (692 payloads, 200 responses, 1394 DB rows); E2E replay pass set 399 = baseline 399 with 0 LLM cassette misses; E2E live pass set 19 = 19; Spec 052 eval (informational) 32/36 verdicts equal to `c40dbcf` with the real model (B5, B6, D1, H4 also flip between `main` reruns). 52 pre-existing E2E failures listed in `tooling/ai-parity/e2e-known-failures.txt`, not fixed.

- [X] **C-021** [AI] [PARITY] Impl branches: remove the guardrail wrappers / advisors from every runtime path (L-041, S-041 superseded), drop `dimensions` from the embedding models, mirror the C-019 BYOK/telemetry reverts, then `git merge main`.
  - **Done (2026-10-11):** `impl/langchain4j` (merge `4d5fd71`, fixes `3d427f9`, `9d142cd`) and `impl/spring-ai` (merge `9ddc7ca`, fixes `7200870`, `27b0748`, `20d81b5`, `b86ccaf`, `f0d35ba`). No `InputGuardrail`/`OutputGuardrail`, guard advisor, classifier, redaction or rewrite in any runtime path; wire bodies, embeddings, multi-query, query routing, ingestion, structured calls, BYOK and logs back to `c40dbcf` behavior. Per-delta list in COMPARISON.md § Paridade de comportamento.

- [X] **C-022** [TEST] [PARITY] Each impl branch: FULL docker suite + `tooling/ai-parity/` (payload parity, local E2E, Spec 052 eval) vs `c40dbcf`. Residual deltas listed with reasons in COMPARISON.md.
  - **Done (2026-10-11):** LangChain4j at `9d142cd`: docker suite 1246/1246, scenario IDENTICAL vs `main` and `c40dbcf`, replay pass set 399 = 399 (0 misses), live 19 = 19; eval replay 36/36, real model 33/36. Spring AI at `f0d35ba`: docker suite 1319/1319, scenario IDENTICAL, replay 399 = 399 (0 misses), live 19 = 19; eval replay 36/36, real model 31/36. On both, the 27 absent `main` tests belong to classes the branch replaces, each case ported and green. Gates 1–3 re-run independently on the following docs-only tips. Residual deltas (5 LangChain4j, 2 Spring AI) in COMPARISON.md; none shows up in any gate.

- [X] **C-023** [OBSERV] COMPARISON.md: rewrite the guardrail deep dive (prompt-only on all branches; framework guardrail APIs as documentation snippets only) and the "Mudanças de comportamento" section (empty, or residual deltas with reasons).
  - **Done (2026-10-11):** guardrail deep dive rewritten (strategy, why, how each branch delivers the same prompt, unwired LangChain4j `InputGuardrail`/`OutputGuardrail` and Spring AI advisor snippets, trade-off); "Mudanças de comportamento" replaced by "Paridade de comportamento" (zero observable deltas + residual list) and "Como verificamos" (gate numbers per branch); scorecard, gaps, migration cost and recommendation revisited (C14 no longer scored, wire-parity layer LOC, idiomaticity 3 / 2). Branch model & replication in CLAUDE.md / AGENTS.md now lists the five gates.

- [X] **C-018** [SECURITY] Run the `data-exposure-review` skill over the three branches before anything is pushed to the shared remote, and act on its findings.
  - **Done (2026-10-11):** every blob and commit message not yet on `origin` was scanned (e-mails, phones/CPF shapes, names, secrets, IPs, hosts, paths). Finding: the first port of the Spec 052 eval set carried two questions close to the wording of a real visitor (H1/H2, reworded in the following commit). Remediated by rewriting the not-yet-pushed history only (both blobs replaced by the reworded ones); the tips' trees are unchanged. Everything else is synthetic or the owner's own public profile; infrastructure strings match what the remote already holds.

---

## Track L — `impl/langchain4j`

Package roots:

- `ai-chat`: `com.interviewme.aichat.lc4j.<concern>`
- `backend`: `com.interviewme.lc4j.<concern>`

Paths below are abbreviated:

- `AC` = `src/ai-chat/src/main/java/com/interviewme/aichat`
- `ACT` = `src/ai-chat/src/test/java/com/interviewme`
- `BE` = `src/backend/src/main/java/com/interviewme`
- `BET` = `src/backend/src/test/java/com/interviewme`
- `SB` = `src/sboot/src/main/java/com/interviewme`

### L-WP-FOUND — Foundation (serial; must compile and be green)

Owned: all gradle build files, `src/sboot/src/main/resources/application*.yml`, `AC/config/**`, `AC/client/**`, `AC/service/LlmRouterService.java`, `AC/resilience/**`, `AC/testharness/**`, `AC/byok/**`, `AC/telemetry/**` (existing), `AC/lc4j/{model,routing,byok,embedding,telemetry,fake}/**`, `SB/config/LlmHealthIndicator.java`, `SB/config/llmfake/**`, `ACT/aichat/{service/LlmRouterService*Test.java,testharness/**,client/**}`, `ACT/aichat/lc4j/{model,routing,byok,embedding,telemetry,fake}/**`, `ACT/contract/support/RouterFixtures.java`, `src/sboot/src/test/**`.

- [X] **L-001** [AI] Dependencies + alignment check
  - `ai-chat` (and `backend`, where AiServices types are needed) import `dev.langchain4j:langchain4j-bom:1.22.0` next to the Boot BOM.
  - Modules: `langchain4j`, `langchain4j-core`, `-open-ai`, `-anthropic`, `-google-ai-gemini`, `-ollama`. No pgvector module, no starters. Remove the explicit `1.11.0` versions.
  - Make `langchain4j` / `langchain4j-core` visible to `backend`: `api(..)` in ai-chat if `java-library` is applied, otherwise add them to `backend/build.gradle.kts`.
  - Run `:ai-chat:dependencyInsight` for `jackson-databind` and `postgresql`. Accept the Boot Jackson pin. Only on `NoSuchMethodError` / `NoClassDefFoundError` in `com.fasterxml.jackson`, set `extra["jackson-bom.version"]="2.22.1"`, and record it for COMPARISON.
  - Check whether the guardrail API classes carry `@Experimental`; record the answer.

- [X] **L-003** [AI] `lc4j.model.LlmMessageMapper`: `LlmRequest` / `LlmChatMessage` ↔ `ChatRequest` / `ChatMessage`, and `ChatResponse` → `LlmResponse` / `LlmCompletionResult` (exact request sent, plus `LlmSource`).

- [X] **L-004** [AI] C1/C2 provider models
  - `lc4j.model.ChatModelRegistryConfig` has one `@Bean @ConditionalOnProperty` per provider, mirroring today's conditions: `OpenAiChatModel` (claude-proxy `baseUrl`, `apiKey("not-needed")` when blank), `AnthropicChatModel`, `GoogleAiGeminiChatModel` and `OllamaChatModel`. Each extra provider in `ai.extra-providers.*` gets an `OpenAiChatModel`.
  - Every builder sets `.timeout(..)` from the existing timeout property, `.maxRetries(0)`, `.logRequests(false)`, `.logResponses(false)` and `.listeners(List.of(usageListener))`. Use a custom `HttpClientBuilder` for the connect timeout.
  - `lc4j.model.ChatModelRegistry` holds a `Map<String, ChatModel>` plus `ProviderInfo(name, baseUrl, model)`. Built-ins win over extra providers.
  - `ProviderModelFactory` is shared by the config and the BYOK factory.

- [X] **L-005** [TEST] C19 fakes
  - `lc4j.fake.FakeChatModel implements ChatModel`. It ports `FakeLlmClient.synthesize` (OK / UNAVAILABLE / TIMEOUT / GARBAGE / SLOW): same content, and exceptions that classify into the same `LlmErrorCategory`.
  - `lc4j.fake.FakeEmbeddingModel`: deterministic SHA-256 → 768-d unit vector.
  - `FakeLlmHolder` / `FakeLlmBehavior` stay unchanged.

- [X] **L-006** [AI] C4 `lc4j.routing.Lc4jErrorClassifier`
  - Mapping: `RateLimitException` → RATE_LIMIT_QUOTA; `AuthenticationException` → AUTH; `InternalServerException` → SERVER; `TimeoutException` / `HttpTimeoutException` → TIMEOUT; `HttpException` 4xx → CLIENT; else UNKNOWN.
  - Called by `LlmErrorClassifier` (whose public API is kept).

- [X] **L-007** [AI] [EVENTS] C4 `lc4j.routing.RoutingChatModel implements ChatModel`
  - Behaviour:
    - fake holder set → `FakeChatModel`, with no failure event;
    - otherwise: Semaphore gate (same size, fairness and timeout as today) → WRR candidate → `chat(req)`;
    - on error: classify → `LlmProviderFailureEvent` → single-pass failover on the routed path only → `LlmUnavailableException`.
  - `lc4j.routing.LlmCallContext` is a thread-local carrying tenant, user, requestKind, source and providerOverride.

- [X] **L-008** [OBSERV] C17 `lc4j.routing.UsageTrackingChatModelListener implements ChatModelListener`
  - `onRequest` copies `LlmCallContext` into the attributes. `onResponse` normalises `TokenUsage` via the new `OpenAiUsage.normalise(TokenUsage, ChatRequest)` overload and calls `LlmUsageTrackingService.track(..)` once. `onError` does nothing.
  - Registered on every provider model and on `FakeChatModel` (the fake still records usage).

- [X] **L-009** [AI] `LlmRouterService` becomes a facade over `RoutingChatModel`
  - Every existing public method keeps its exact signature and semantics, including `completeWithRequestAudited`, `completeWithByokModel`, `providerLabel` and `getAvailableProviders`. It sets `LlmCallContext` and maps via `LlmMessageMapper`.
  - Add the branch-only accessor `ChatModel chatModel(String provider, String model)`, which returns a routed, gated, tracked and fakeable model for AiServices users.
  - Target size: about 150 lines.

- [X] **L-010** [SECURITY] C3 `lc4j.byok.ByokChatModelFactory` + `ByokModelCache`
  - The factory builds `OpenAiChatModel` / `AnthropicChatModel` / `GoogleAiGeminiChatModel` from `ByokModelSpec`. The key is converted to a `String` only inside the builder.
  - `ByokModelCache` uses Caffeine (or a bounded `LinkedHashMap` if Caffeine is not on the classpath), keyed by `configHash`, with at most 200 entries and a 10-minute expire-after-access.
  - `completeWithByokModel` uses the factory. Delete `AC/byok/ByokLlmClientFactory`.

- [X] **L-011** [AI] C5 embeddings
  - `lc4j.embedding.EmbeddingModelConfig` builds `OllamaEmbeddingModel` / `OpenAiEmbeddingModel` (1.1.0: no `dimensions`, request identical to `c40dbcf`), using the same `ai.embedding.provider` condition.
  - `NomicPrefixEmbeddingModel(delegate, Role.QUERY | DOCUMENT)` is a decorator. Framework code uses it.
  - `lc4j.embedding.EmbeddingClientPortAdapter implements EmbeddingClient` is a **raw passthrough** with no prefix, because existing callers add their own. `EmbeddingClient` stays as a stable port so that `MatchingService`, `RagasEvaluator` and their tests stay byte-identical.
  - Delete `OllamaEmbeddingClient` and `OpenAiEmbeddingClient`.

- [X] **L-012** [OBSERV] C21 health and resilience contract
  - `LlmHealthIndicator` reads base URLs from `ChatModelRegistry` `ProviderInfo`.
  - New `SB/.../LlmResilienceContractValidatorBranchTest`: a minimal context with controller → service → `LlmRouterService`. It asserts the validator flags the unmarked endpoint, so a vacuous pass fails.

- [X] **L-013** [TEST] Port the router tests and wire the router fixture
  - Port `LlmRouterServiceRoutingTest` / `LlmRouterServiceFakeDecoratorTest` to `lc4j.routing.Lc4jRoutingChatModelTest`, keeping the same cases: gate timeout, WRR, single-pass failover, override with no failover, fake short-circuit + usage + event suppression. Delete the originals.
  - Port `FakeLlmClientTest` to `lc4j.fake.FakeChatModelTest`.
  - New tests: `Lc4jErrorClassifierTest` (real exception instances), `Lc4jChatModelRegistryConfigTest` (`ApplicationContextRunner` with and without keys; no bean when absent), `ByokChatModelFactoryTest` (provider / model / baseUrl; `toString` of the spec, model and cache key contains no key), `NomicPrefixEmbeddingModelTest` (the text reaching the fake starts with `search_query: ` / `search_document: `), `UsageTrackingChatModelListenerTest` (bogus-proxy usage is normalised).
  - Add `OpenAiUsageTest` cases for the `TokenUsage` overload.
  - Rewrite `contract/support/RouterFixtures` over `FakeChatModel` + `RoutingChatModel`.

- [X] **L-014** [SIMPLE] Delete the hand-rolled LLM clients
  - Delete `AC/client/{LlmClient, OpenAiLlmClient, OpenAiCompatibleLlmClient, ClaudeLlmClient, GeminiLlmClient, OllamaLlmClient, LlmHttpTimeouts, LlmClientRegistry}.java` and `AC/testharness/FakeLlmClient.java`.
  - Keep the `LlmRequest` / `LlmChatMessage` / `LlmResponse` / `LlmCompletionResult` / `LlmSource` / `OpenAiUsage` / `EmbeddingClient` records and ports.
  - `FakeLlmBehaviorFilter` keeps working; a log-text mention of `FakeLlmClient` is fine.

- [X] **L-015** [TEST] Verify and commit
  - `:sboot:bootJar -x test`, `test -PexcludeDocker` and `--tests 'com.interviewme.contract.*'` are all green, with the RAG, engine and structured contract tests still running against the untouched main implementations.
  - Commit on `impl/langchain4j`. This SHA is the fork point for the three parallel WPs.

### L-WP-RAG — Retrieval, ingestion, RAG orchestration (parallel)

Owned: `AC/lc4j/{ingestion,retrieval,query,rerank,rag}/**`, `AC/service/{RagService,EmbeddingService,ChunkingService,HybridRetrievalService,MultiQueryExpander,HyDEService,ReRankingService,ContextualCompressionService,ProfileContentRetriever}.java`, `AC/config/QueryRoutingConfig.java` (delete only), `AC/service/reference/**`, `ACT/aichat/lc4j/{ingestion,retrieval,query,rerank,rag}/**`, `ACT/aichat/service/reference/**`, `ACT/contract/support/RagFixtures.java`.

Read-only for this WP: repositories (`ContentEmbeddingRepository`, `DocumentChunkRepository`: reuse the existing native queries, add none), `RagTrace`, `GraphRagService`, `RetrievedDocument`.

- [X] **L-020** [DATA] C7 store adapters with mandatory tenant filter
  - `lc4j.retrieval.ContentEmbeddingStore implements EmbeddingStore<TextSegment>` over `content_embedding`.
  - `DocumentChunkStore` over `document_chunk`.
  - `FilterTranslator` requires `IsEqualTo("tenant_id")` and otherwise throws `MissingTenantFilterException`. It accepts an `And` with `IsNotEqualTo("content_type","JOB_POSTING")`, `IsEqualTo("content_type",x)` and `IsIn("content_type",[..])`, and dispatches to the **existing** repository methods. `IsIn` loops per type and merges by score.
  - `TenantFilters.candidateChat()` / `ofType(T)` are `dynamicFilter` factories that read the tenant from `query.metadata().invocationContext().invocationParameters().get("tenant_id")`. They never use `chatMemoryId`.
  - Admin `removeAll()` maps to the explicit `purgeAll` (Principle 18) and is never reachable from retrieval.

- [X] **L-021** [ASYNC] C6 ingestion
  - `lc4j.ingestion.ParentChildDocumentSplitter` reuses `ChunkingService.splitText` so the boundaries are identical: parents of 2000/100 stored without an embedding through `DocumentChunkStore.addParent`, children of 500/50.
  - `TenantMetadataTransformer` sets the metadata keys `tenant_id`, `content_type`, `content_id`, `parent_chunk_id`, `chunk_index` and `source`, and the deterministic ids `ce:{tenant}:{type}:{id}` / `chunk:{dbId}`.
  - `ContentIngestor` wraps `EmbeddingStoreIngestor` with `NomicPrefixEmbeddingModel(DOCUMENT)`.
  - `EmbeddingService` / `ChunkingService` keep their public API; their bodies call the ingestor or store, with the native `ON CONFLICT` upsert kept. `ChunkingServiceSplitTextTest` stays unchanged.

- [X] **L-022** [DATA] C8 hybrid retrieval
  - `lc4j.retrieval.Bm25ContentRetriever(lane = CHUNK | CE)` uses the existing tsquery repository methods; the tenant comes from the invocation parameters and it throws if absent.
  - Two `EmbeddingStoreContentRetriever`s with `dynamicFilter(TenantFilters.candidateChat())`.
  - `DefaultQueryRouter` over all 4 lanes → `DefaultContentAggregator` with `ReciprocalRankFuser` (k=60), `fetchK = topK*3`.
  - The RRF tie-break is `docKey` ascending, as on main.
  - `ParentExpansion` post-step plus `type:id` dedup.
  - Done note: tie-break kept as main actually does it (first-seen lane order, stable sort), not `docKey` ascending; the byte-identical RRF contract test pins it.

- [X] **L-023** [AI] C9 query transformation
  - `lc4j.query.QueryTransformers`: `ExpandingQueryTransformer(router.chatModel(..), PromptTemplate(<main's exact multi-query text>), 3)`, wrapped so the original query is kept first.
  - `HydeQueryTransformer implements QueryTransformer` emits the original plus a `Query` with metadata `hyde=true`; the vector CE lane embeds it with the DOCUMENT prefix.
  - Stage names are `multiQuery` / `hyde`.

- [X] **L-024** [AI] C10 query routing
  - `lc4j.query.routing.ProfileQueryRouterConfig`: `LanguageModelQueryRouter(router.chatModel(..), Map<ContentRetriever,String>)` over 7 per-`ContentType` retrievers with `dynamicFilter(TenantFilters.ofType(T))`, `FallbackStrategy.ROUTE_TO_ALL`.
  - It runs through the gated, tracked and fakeable model, in the same QUERY_ROUTING fallback position.
  - Delete `QueryRoutingConfig` and `ProfileContentRetriever`.
  - Done note: routing model is `router.chatModel("ollama", null)` and embeds with the platform model; `ROUTE_TO_ALL` replaces main's `DO_NOT_ROUTE`; the step falls back to SIMPLE on any failure.

- [X] **L-025** [AI] C11 rerank and compression
  - `lc4j.rerank.LlmScoringModel implements ScoringModel`: one batched prompt with main's text and `[i]: score` regex, provider taken from `ai.rag.rerank-provider`. On failure it **returns RRF-order scores**.
  - Plugged in via `ReRankingContentAggregator.builder().scoringModel(..).maxResults(topK)`.
  - `CompressingContentAggregator`: at most 500 words, skip under 500 chars, truncate at 3000. On the sentinel (`"No relevant information found."`) or an empty result it falls back to the raw context.

- [X] **L-026** [OBSERV] C12 orchestration
  - `lc4j.rag.AugmentorRegistry` holds a `Map<RagStrategy, RetrievalAugmentor>` built from `DefaultRetrievalAugmentor`.
  - `FallbackRetrievalAugmentor` keeps the chain ADVANCED_FULL → HYBRID_GRAPH(_RERANK) → HYBRID(_RERANK) → QUERY_ROUTING / SIMPLE.
  - `SystemPromptContentInjector implements ContentInjector` renders the same `--- TYPE ---` blocks plus `--- Graph Context ---` (from `GraphRagService`) plus the `"No specific information available."` sentinel. It hands the context back for the **system** prompt and leaves the user message unchanged.
  - `TracingContentRetriever` and tracing wrappers emit `lexical`, `vector`, `multiQuery`, `hyde`, `rerank`, `graph` and `compression` into `RagTrace` / `StageEvent`.
  - `LangChain4jRagPipeline` backs `RagService`, whose public methods keep their exact signatures and output.

- [X] **L-027** [TEST] Reference twin
  - Create `AC/service/reference/LangChain4jHybridRerankRagService` and `LangChain4jHybridRerankRagServiceTest`, with the same fixture and expected order as `BasicHybridRerankRagServiceTest`.
  - Keep `BasicHybridRerankRagService`, but its embedding dependency becomes a branch embedding stub. Edit only its test's mock wiring.

- [X] **L-028** [TEST] [DATA] RAG tests
  - `Lc4jTenantFilterTest`: the `Filter` for tenant 7 equals `metadataKey("tenant_id").isEqualTo(7L).and(metadataKey("content_type").isNotEqualTo("JOB_POSTING"))`; the store throws `MissingTenantFilterException` with no tenant.
  - A two-tenant test on the stock `InMemoryEmbeddingStore`.
  - Hybrid RRF order on a synthetic fixture.
  - `Lc4jRerankFallbackTest`, `Lc4jQueryTransformerTest` (multi-query, HyDE), `Lc4jQueryRoutingTest` (a deterministic fake picks SKILL + PROJECT).
  - An ingestion test: the prefix reaches the fake model, and the metadata keys and ids are set.
  - Rewrite `contract/support/RagFixtures` over the adapters plus Map-backed fake repositories.

- [X] **L-029** [SIMPLE] Delete `HybridRetrievalService`, `MultiQueryExpander`, `HyDEService`, `ReRankingService` and `ContextualCompressionService` (all fully replaced).

- [X] **L-030** [TEST] WP verify
  - `bootJar -x test` + `:ai-chat:test -PexcludeDocker` + `--tests 'com.interviewme.contract.*'`, all green.
  - Commit on `wip/impl-langchain4j/wp-rag` and report.

### L-WP-PROMPT — Prompts, guardrails, memory, chat engine, streaming (parallel)

Owned: `AC/lc4j/{prompt,guardrail,memory,streaming}/**`, `BE/lc4j/chat/**`, `BE/service/chat/ProfileChatPromptAssembler.java`, `BE/service/chat/ManualProfileChatEngine.java` (delete), `ACT/aichat/lc4j/{prompt,guardrail,memory,streaming}/**`, `BET/lc4j/chat/**`, `BET/contract/support/EngineFixtures.java`.

Read-only for this WP: `ChatService` (byte-identical), `ProfileChatEngine` / `ProfileChatTurn` / `ProfileChatOutcome`, `aichat.guardrail.policy.*`, `HistoryWindow`, `RagService`.

- [X] **L-040** [AI] C13 templates
  - `lc4j.prompt.RagInstructionsTemplates`: one `PromptTemplate` per block of `rag-instructions.json` (still the source, so `promptTemplateHash` is unchanged).
  - `ProfileChatPromptAssembler` keeps its public API and delegates to `Lc4jPromptAssemblerDelegate`, which composes the blocks in the fixed order with the Spec 045 toggles and the experimental block.
  - Context and profile fields are passed as **values**, never as template text, so `{ } {{x}}` survive.
  - `SystemPromptGoldenTest` must pass byte-for-byte.

- [~] **L-041** [SECURITY] C14 guardrail wrappers — **SUPERSEDED (1.1.0, see C-021): documentation snippet only, never wired.**
  - `lc4j.guardrail.{AntiInjectionInputGuardrail, ScopeInputGuardrail, PiiInputGuardrail}` implement `InputGuardrail`. `{IdentityOutputGuardrail, NoMarkdownOutputGuardrail, PiiOutputGuardrail}` implement `OutputGuardrail`.
  - Each wraps its policy: `Block` → `fatal(..)`, and the engine maps it to the policy `replyText`. `Rewrite` → a rewritten `UserMessage` (input) or `successWith(..)` (output).
  - The sandwich reminder is **not** a guardrail.

- [X] **L-042** [AI] C15 memory
  - `lc4j.memory.ChatMessageMemoryStore implements ChatMemoryStore` is read-only: `getMessages` calls `ChatMessageRepository` → `HistoryWindow.select`, and `updateMessages` / `deleteMessages` are no-ops.
  - `ProfileChatMemoryProvider` uses `MessageWindowChatMemory`. `freshContext` → an empty memory.

- [X] **L-043** [AI] [BILLING] `BE/lc4j/chat/Lc4jProfileChatEngine implements ProfileChatEngine`
  - An AiServices `ProfileChatAssistant` with `@SystemMessage("{{systemPrompt}}")` + `@V`, `@InputGuardrails` / `@OutputGuardrails`, `chatMemoryProvider`, built on `router.chatModel(..)`.
  - RAG goes through `RagService` (stable seam). The reminder is appended to the outgoing user message only.
  - Framework exceptions surface as `LlmUnavailableException`, so `ChatService`'s degraded fallback and refund work unchanged. `LlmCompletionResult` carries the exact request.
  - Delete `ManualProfileChatEngine`. The constructor keeps a dependency on `LlmRouterService` (validator rule).
  - Done note: the per-turn model is `RouterChatModel` over `completeWithRequestAudited` (not `router.chatModel(..)`, which cannot hand back the served provider/model/usage); input guardrails run before retrieval via `InputGuardrailExecutor` instead of `@InputGuardrails`; memory uses a turn-scoped overlay store.

- [X] **L-044** [SIMPLE] C16 `lc4j.streaming.TokenStreamShowcase` (unwired, REQ-010) plus a test against a fake `StreamingChatModel`.

- [X] **L-045** [TEST] Engine tests
  - `Lc4jChatMemoryTest`: FAILED turns skipped; the reminder is not persisted (store writes are no-ops, verified with a mock).
  - `Lc4jGuardrailWiringTest`: a fatal input guardrail maps to the policy reply; a rewrite is not stored.
  - An engine test with a scripted `FakeChatModel`.
  - Rewrite `contract/support/EngineFixtures`.

- [X] **L-046** [TEST] WP verify
  - `bootJar -x test` + `:ai-chat:test :backend:test -PexcludeDocker` + the contract tests, all green.
  - Commit on `wip/impl-langchain4j/wp-prompt` and report.

### L-WP-CALLERS — Structured output, legacy port, BYOK accessor (parallel)

Owned: `AC/lc4j/structured/**`, `AC/eval/JudgeClient.java`, `AC/eval/JudgeParsers.java` (read-mostly), `BE/lc4j/structured/**`, `BE/service/{LinkedInAnalysisService,LinkedInDraftService,LinkedInPostDraftService,LinkedInPromptService,JobPostingAiService}.java`, `BE/salary/service/SalarySuggestionService.java`, `BE/graph/SkillExtractionService.java`, `BE/byok/service/ByokAwareLlmRouter.java`, `src/common/src/main/java/com/interviewme/common/dto/ai/**` (delete), `SB/config/LlmClientAdapter.java` (delete), `ACT/aichat/eval/JudgeClientTest.java`, `ACT/aichat/lc4j/structured/**`, `BET/lc4j/structured/**`, `BET/service/{LinkedInAnalysisServiceTest,JobPostingAiService*Test}.java`, `BET/salary/**`, `BET/contract/support/StructuredFixtures.java`, `ACT/contract/support/StructuredFixtures.java`.

Read-only for this WP: `StructuredOutputParsers`, `JobFitChatService` (`[FIT_SCORE:]` regex stays — deliberate non-port), `ApplicationChatService`.

- [X] **L-060** [AI] C18 AiServices interfaces returning records
  - `BE/lc4j/structured/{SalaryAssistant, JobPostingAssistant, SkillExtractionAssistant, LinkedInAssistant, LinkedInPostAssistant}` and `AC/lc4j/structured/JudgeAssistant`.
  - Use `@Description` on record fields. Format instructions go in the prompt; JSON-schema `response_format` is off.
  - `StructuredCalls` helper: on `OutputParsingException`, fall back to `StructuredOutputParsers.*(rawText)` and then to main's fallback.
  - System prompts come from `AiPromptResolverService` via `systemMessageProvider` where main uses it, or the exact inline text otherwise.
  - Done note: prompts go in as `@V` values (`{{system}}` / `{{prompt}}`), not `systemMessageProvider`, because default prompts contain literal `{{locale}}`. Only Salary and the LinkedIn inbox draft return records; the rest keep main's parsers over the raw string. `StructuredOutputParsers` never existed — fallback is each service's own parser.

- [X] **L-061** [AI] `JudgeClient` uses `JudgeAssistant`. `null` still means "not measured".

- [X] **L-062** [AI] [BILLING] Port `SalarySuggestionService`, `JobPostingAiService` (`sanitizeSeedContext` kept) and `SkillExtractionService` (`requestKind=SKILL_EXTRACTION`).
  - Domain validation (salary bounds, fallbacks) stays outside the framework.
  - BYOK-aware callers obtain their model through the new branch accessor `ByokAwareLlmRouter.chatModelForUser(..)`, so the cap, tenant check and tracking still apply.
  - Each service keeps a constructor dependency on `LlmRouterService` / `ByokAwareLlmRouter`.

- [X] **L-063** [AI] C20 legacy port
  - `LinkedInAnalysisService`, `LinkedInDraftService` and `LinkedInPostDraftService` (+ `LinkedInPromptService` if it builds `common.dto.ai.LlmRequest`) use `LinkedInAssistant` / `LinkedInPostAssistant` via `router.chatModel(null, null)`.
  - Keep the quirks: system prompt `"You are a helpful AI assistant."`, `requestKind` UNSPECIFIED, tenant read from `TenantContext` at the same point, the manual 3-try retry loop.
  - Delete `common/dto/ai/{LlmClient,LlmRequest,LlmResponse}` and `SB/config/LlmClientAdapter`.

- [X] **L-064** [AI] `ByokAwareLlmRouter.chatModelForUser(tenantId, userId, requestKind)`: a branch-only accessor that returns a BYOK model (via `ByokChatModelFactory`) or the platform routed model. It applies the same cap and test-result recording.

- [X] **L-065** [TEST] Caller tests
  - Port `LinkedInAnalysisServiceTest` (same 18 cases, mocking `LinkedInAssistant`), `SalarySuggestionServiceTest`, `JobPostingAiServiceTest`, `JobPostingAiServiceLlmFallbackTest` and `JudgeClientTest`, feeding raw strings through `FakeChatModel`.
  - `Lc4jStructuredOutputTest` per caller: fenced, prose-wrapped and garbage input → the same record or fallback as `StructuredOutputParsers`.
  - Rewrite `contract/support/StructuredFixtures` in both modules.

- [X] **L-066** [TEST] WP verify
  - `bootJar -x test` + `:ai-chat:test :backend:test :sboot:test -PexcludeDocker` + the contract tests, all green.
  - Commit on `wip/impl-langchain4j/wp-callers` and report.

### L-WP-INTEG — Integration (serial, last)

- [X] **L-080** [PARITY] Merge the three WP branches into `impl/langchain4j`, in the order wp-rag, wp-prompt, wp-callers.
  - Run the merge-verify loop: for every SHA reported, `git branch --contains <sha>` shows `impl/langchain4j`.
  - Resolve conflicts (expected only in imports or unused code).
  - Done note: merged with `--no-ff` in order rag (57592aa) → prompt (f39f172) → callers (d0faa04) onto FOUND 0ccc093; no conflicts. All four SHAs pass `git merge-base --is-ancestor <sha> impl/langchain4j`. WP branches were named `wip/lc4j/{rag,prompt,callers}` and shared lock `gradle-lc4j` (harness naming, not `wip/impl-langchain4j/*`).
- [X] **L-081** [SIMPLE] Remove the remaining dead code: unused `aichat.client` classes, orphaned config, stale imports.
  - Grep gate: `grep -rn "RestClient" AC/client BE/byok/service` returns nothing; no `common.dto.ai` reference remains.
  - Done note: deleted `common/dto/ai/{LlmClient,LlmRequest,LlmResponse}` and the `llmClient()` bean in `AbstractIntegrationTest`; `LlmResilienceContractValidatorTypeMatchTest` now names `Lc4jProfileChatEngine`. `UserLlmConfigService.testConnection` catches `HttpServerErrorException | ResourceAccessException` (exactly what `ByokConnectionProbe` throws) instead of `RestClientException`, so gate 8 is literally empty with the same error codes. `EmbeddingModelConfig` lost its stale `@Primary`. Remaining `aichat.client` types (`LlmRequest/Response/ChatMessage/CompletionResult`, `LlmSource`, `OpenAiUsage`, `EmbeddingClient`) are the frozen neutral DTOs/ports, all still referenced.
- [X] **L-082** [TEST] Run `:sboot:bootJar -x test`, then `test -PexcludeDocker`. Fix until both are green.
  - Byte-identical tests (`RagTraceTest`, `RagAuditServiceTest`, `RagEvalRunnerTest`, `LlmUsageTrackingServiceTest`, `PromptHashTest`, `LlmPricingServiceTest`, `TokenEstimatorTest`, `ChunkingServiceSplitTextTest`, `BeyondWorkContextTest`, `GlobalExceptionHandlerLlmUnavailableTest`, `LlmResilienceContractValidatorTest`, `FakeLlmHolderTest`, `FakeLlmBehaviorTest`, `ChatServiceTest`, `ChatServiceLlmFallbackTest`, `ContentChangedEventListenerTest`) must pass **unmodified**.
  - Done note: bootJar green; `cleanTest test -PexcludeDocker` green — ai-chat 344, backend 800, sboot 32, linkedin 4 = 1180 tests, 0 failures, 0 skipped. All 16 byte-identical tests have an empty diff against b43af28.
- [X] **L-083** [PARITY] Run the parity diffs against the fork commit (C-014): changelog, controller / DTO / `ChatService`, `contract/` excluding `support/`, and `docs/ai-frameworks`. All empty. No new Testcontainers test.
  - Done note: changelog, `contract/` (minus `support/`), `docs/ai-frameworks`, `ChatService`, controllers and API DTOs: empty. The `'*/dto/*'` glob also matches the deleted `common/dto/ai/*` (mandated by L-063, not an API DTO). The replication sections of CLAUDE.md and AGENTS.md are identical. No new test imports `org.testcontainers` or extends `AbstractIntegrationTest`.
- [X] **L-084** [OBSERV] Report for C-015:
  - the C1–C21 → class path map;
  - `cloc` per `lc4j.*` package;
  - the gaps and workarounds hit;
  - the dependency notes (Jackson pin, `@Experimental` status).
  - Done note: report returned to the orchestrator (not written to docs/).
- [X] **L-085** [TEST] Commit on `impl/langchain4j` (do not push). Remove the WP worktrees, and delete each `wip/impl-langchain4j/*` branch only after its SHAs are verified on `impl/langchain4j`.
  - Done note: committed on `impl/langchain4j` (not pushed); WP worktrees removed and `wip/lc4j/*` deleted after the ancestor check.

---

## Track S — `impl/spring-ai`

Package roots:

- `ai-chat`: `com.interviewme.aichat.springai.<concern>`
- `backend`: `com.interviewme.springai.<concern>`

Abbreviations as in Track L. Task numbers mirror Track L (`S-0xx` ↔ `L-0xx`).

### S-WP-FOUND — Foundation (serial; must compile and be green)

Owned: all gradle build files, `src/sboot/src/main/resources/application*.yml`, `AC/config/**`, `AC/client/**`, `AC/service/LlmRouterService.java`, `AC/resilience/**`, `AC/testharness/**`, `AC/byok/**`, `AC/telemetry/**` (existing), `AC/springai/{model,routing,byok,embedding,telemetry,fake}/**`, `SB/config/LlmHealthIndicator.java`, `SB/config/llmfake/**`, `ACT/aichat/{service/LlmRouterService*Test.java,testharness/**,client/**}`, `ACT/aichat/springai/{model,routing,byok,embedding,telemetry,fake}/**`, `ACT/contract/support/RouterFixtures.java`, `src/sboot/src/test/**`.

- [ ] **S-001** [AI] Dependencies + alignment check
  - `ai-chat` (and `backend`, for `ChatClient` / `entity(..)`) import `org.springframework.ai:spring-ai-bom:1.1.8`. This is the 1.x line; 2.x needs Boot 4.
  - **Non-starter** modules only: `spring-ai-model`, `-client-chat`, `-rag`, `-vector-store`, `-openai`, `-anthropic`, `-ollama`, `-google-genai`. No autoconfigure jars.
  - Remove the LangChain4j `1.11.0` dependencies once `QueryRoutingConfig` is gone. That deletion happens in S-WP-RAG, so in this task keep them, and remove them in S-081 (integration owns the gradle cleanup).
  - Run `dependencyInsight` for Jackson and pgjdbc.
  - If `spring-ai-google-genai` conflicts (Guava / Jackson), use `OpenAiChatModel` against Gemini's OpenAI-compatible endpoint, and record it for COMPARISON.

- [ ] **S-002** [SECURITY] `application.yml`: `spring.ai.model.chat=none`, `spring.ai.model.embedding=none`, `spring.ai.retry.max-attempts=1` (defence in depth). Leave `logging.level.org.springframework.ai` at INFO.

- [ ] **S-003** [AI] `springai.model.LlmMessageMapper`: `LlmRequest` / `LlmChatMessage` ↔ `Prompt` / `Message`, and `ChatResponse` → `LlmResponse` / `LlmCompletionResult`.

- [ ] **S-004** [AI] C1/C2 provider models
  - `springai.model.ChatModelRegistryConfig` has one conditional `@Bean` per provider: `OpenAiChatModel` (via `OpenAiApi.builder().baseUrl(..)`; set `completionsPath("/chat/completions")` when the base already ends in `/v1`, which is the claude-proxy case), `AnthropicChatModel`, `OllamaChatModel` and `GoogleGenAiChatModel`.
  - Each uses `retryTemplate(NoRetry.TEMPLATE)` and a `RestClient.Builder` with a `SimpleClientHttpRequestFactory` (connect 5 s, read from the existing property).
  - Extra providers get an `OpenAiChatModel` each.
  - `ChatModelRegistry` holds a `Map<String, ChatModel>` plus `ProviderInfo`.
  - `ProviderModelFactory` is shared with BYOK.

- [ ] **S-005** [TEST] C19 fakes
  - `springai.fake.FakeChatModel implements ChatModel`, porting `FakeLlmClient.synthesize`.
  - `FakeEmbeddingModel`, using the same SHA-256 → 768-d algorithm as the LangChain4j branch.
  - `FakeLlmAdvisor implements CallAdvisor` (order 10) short-circuits with a synthetic `ChatClientResponse` when `FakeLlmHolder` is set.

- [ ] **S-006** [AI] C4 `springai.routing.SpringAiErrorClassifier`
  - `NonTransientAiException` with a message starting `401` / `403` → AUTH, `429` → RATE_LIMIT_QUOTA, other 4xx → CLIENT.
  - `TransientAiException` → SERVER.
  - `ResourceAccessException` caused by `SocketTimeoutException` → TIMEOUT.
  - Anything else → UNKNOWN.
  - Called by `LlmErrorClassifier`.

- [ ] **S-007** [AI] [EVENTS] C4 `springai.routing.RoutingChatModel implements ChatModel`
  - Same algorithm as L-007 in `call(Prompt)`: gate, WRR, single-pass failover on the routed path, events, `LlmUnavailableException`.
  - `LlmAdvisorContext` defines the advisor-context keys `tenantId`, `userId`, `requestKind`, `source` and `ragOptions`.
  - The routed `ChatClient.Builder` has `defaultAdvisors(UsageTrackingAdvisor (order 0), FakeLlmAdvisor (order 10))`.

- [ ] **S-008** [OBSERV] C17 `springai.telemetry.UsageTrackingAdvisor implements CallAdvisor` (outermost)
  - It reads `ChatResponse.getMetadata().getUsage()` and the `LlmAdvisorContext` params, normalises them via the new `OpenAiUsage.normalise(Usage, Prompt)` overload, and calls `track(..)` once.
  - It also tracks fake responses.

- [ ] **S-009** [AI] `LlmRouterService` becomes a facade
  - All public methods are unchanged. **Every** call goes through the routed `ChatClient`, so the advisors always apply.
  - Branch-only accessors: `ChatClient chatClient(String provider, String model)` and `ChatClient.Builder chatClientBuilder()` (routed, with default advisors), for the RAG side-calls and the structured callers.

- [ ] **S-010** [SECURITY] C3 `springai.byok.ByokChatModelFactory` + `ByokModelCache`
  - The factory builds `OpenAiApi` / `AnthropicApi` / the genai client plus the model per spec, with the same cache rules as L-010.
  - Delete `AC/byok/ByokLlmClientFactory`.

- [ ] **S-011** [AI] C5 embeddings
  - `springai.embedding.EmbeddingModelConfig` builds `OllamaEmbeddingModel` / `OpenAiEmbeddingModel` (1.1.0: no `dimensions`, request identical to `c40dbcf`).
  - The `NomicPrefix` helper is consumed later by the `VectorStore` adapter in S-020.
  - `EmbeddingClientPortAdapter implements EmbeddingClient` is a raw passthrough.
  - Delete `OllamaEmbeddingClient` and `OpenAiEmbeddingClient`.

- [ ] **S-012** [OBSERV] C21: `LlmHealthIndicator` reads from `springai.model.ChatModelRegistry`. Add `LlmResilienceContractValidatorBranchTest`, the twin of L-012.
  - Extend the `FakeLlmConfigurationProdGuardrailIntegrationTest` context assertion: no auto-configured `ChatModel`, `EmbeddingModel` or `VectorStore` bean.

- [ ] **S-013** [TEST] Port the router tests to `SpringAiRoutingChatModelTest` and `FakeChatModelTest`.
  - New tests: `SpringAiErrorClassifierTest` (real exception instances), `SpringAiChatModelRegistryConfigTest`, `ByokChatModelFactoryTest` (no key in `toString` or the cache key), `NomicPrefixTest`, `UsageTrackingAdvisorTest`.
  - Add `OpenAiUsageTest` cases for `Usage`.
  - Rewrite `contract/support/RouterFixtures`.

- [ ] **S-014** [SIMPLE] Delete the hand-rolled LLM clients and `FakeLlmClient`. The list is the same as L-014.

- [ ] **S-015** [TEST] Verify (`bootJar`, `test -PexcludeDocker`, contract tests) and commit on `impl/spring-ai`. This SHA is the fork point.

### S-WP-RAG — Retrieval, ingestion, RAG orchestration (parallel)

Owned: `AC/springai/{ingestion,retrieval,query,rerank,rag}/**`, `AC/service/{RagService,EmbeddingService,ChunkingService,HybridRetrievalService,MultiQueryExpander,HyDEService,ReRankingService,ContextualCompressionService,ProfileContentRetriever}.java`, `AC/config/QueryRoutingConfig.java` (delete only), `AC/service/reference/**`, `ACT/aichat/springai/{ingestion,retrieval,query,rerank,rag}/**`, `ACT/aichat/service/reference/**`, `ACT/contract/support/RagFixtures.java`.

- [ ] **S-020** [DATA] C7 `VectorStore` adapters with mandatory tenant filter
  - `springai.retrieval.ContentEmbeddingVectorStore implements VectorStore` and `DocumentChunkVectorStore`.
  - `FilterExpressionTranslator` walks `Filter.Expression` (`EQ tenant_id`, `NE content_type`, `EQ` / `IN content_type`, `AND`). Without `tenant_id ==` it throws `MissingTenantFilterException`. It dispatches to the existing repository methods.
  - The `NomicPrefix` is applied inside the adapter: `add` → document, `similaritySearch` → query.
  - `TenantFilterExpressions.candidateChat(t)` / `ofType(t, T)`. The filter is passed per call through `VectorStoreDocumentRetriever.FILTER_EXPRESSION` in the advisor context.
  - `delete(ALL)` maps to the explicit admin `purgeAll` only.

- [ ] **S-021** [ASYNC] C6 ingestion
  - `springai.ingestion.ParentChildTextSplitter` (a `DocumentTransformer` reusing `ChunkingService.splitText`).
  - `TenantMetadataEnricher` sets the same metadata keys and ids as L-021.
  - `ContentEtlPipeline` → `VectorStore.add`. Parents are stored through `addParent` without an embedding.
  - The `EmbeddingService` / `ChunkingService` bodies use the pipeline; their public API is unchanged.

- [ ] **S-022** [DATA] C8 hybrid retrieval
  - `springai.retrieval.Bm25DocumentRetriever` ×2 (CHUNK / CE; the tenant comes from the query context, and it throws if absent) and `VectorStoreDocumentRetriever` ×2.
  - `HybridDocumentRetriever` fans out to the 4 lanes, because `RetrievalAugmentationAdvisor` accepts a single retriever.
  - Custom `RrfDocumentJoiner` (k=60, tie-break `docKey` ascending). Spring AI has no RRF joiner.
  - `ParentExpansionPostProcessor` (a `DocumentPostProcessor`) plus dedup.

- [ ] **S-023** [AI] C9 query transformation
  - `springai.query.QueryExpanders`: `MultiQueryExpander.builder().chatClientBuilder(router.chatClientBuilder()).promptTemplate(<main's exact text>).numberOfQueries(3).includeOriginal(true)`.
  - `HydeQueryTransformer implements QueryTransformer` sets `query.context().put("hyde", true)`.

- [ ] **S-024** [AI] C10 query routing
  - `springai.query.routing.ContentTypeRoutingDocumentRetriever implements DocumentRetriever`: `chatClient.prompt().system(<routing text identical to LangChain4j's LanguageModelQueryRouter template>).user(q).call().entity(ContentTypeSelection.class)` → `tenant_id == t && content_type IN [...]`.
  - On a parse failure or an empty selection, route to all 7 types.
  - Delete `QueryRoutingConfig` and `ProfileContentRetriever`.
  - This is the documented asymmetry: Spring AI has no `QueryRouter`.

- [ ] **S-025** [AI] C11 rerank and compression
  - `springai.rerank.LlmRerankPostProcessor implements DocumentPostProcessor`: same prompt, regex and RRF fallback as main.
  - `CompressionPostProcessor` returns one synthesized `Document`, with the sentinel and empty-result fallback to the raw docs.

- [ ] **S-026** [OBSERV] C12 orchestration
  - `springai.rag.AdvisorRegistry` holds a `Map<RagStrategy, RetrievalAugmentationAdvisor>`.
  - `FallbackDocumentRetriever` encodes the chain.
  - `SystemPromptQueryAugmenter implements QueryAugmenter` renders the same block string plus graph context plus the sentinel into the advisor context (`"rag_context"`), leaves the user text unchanged, and replaces `ContextualQueryAugmenter`'s empty-context text with main's sentinel.
  - `TracingDocumentRetriever` emits the same stage names.
  - `SpringAiRagPipeline` backs `RagService` (public API unchanged). To obtain the context without a model call, it runs the advisor's components (or `advisor.before(..)` on a synthetic request). Record which approach was used for COMPARISON.

- [ ] **S-027** [TEST] Reference twin: `SpringAiHybridRerankRagService` + `SpringAiHybridRerankRagServiceTest`, with the same fixture and order as `BasicHybridRerankRagServiceTest`.

- [ ] **S-028** [TEST] [DATA] RAG tests
  - `SpringAiTenantFilterTest`: the expression equals `new FilterExpressionBuilder().and(eq("tenant_id",7L), ne("content_type","JOB_POSTING")).build()`; the store throws without a tenant.
  - A two-tenant test on the stock `SimpleVectorStore` (with `FakeEmbeddingModel`).
  - RRF order; `SpringAiRerankFallbackTest`; `SpringAiQueryTransformerTest`; `SpringAiQueryRoutingTest`; an ingestion test.
  - A `{` / `}` in the context does not break `StTemplateRenderer`.
  - Rewrite `contract/support/RagFixtures`.

- [ ] **S-029** [SIMPLE] Delete `HybridRetrievalService`, `MultiQueryExpander`, `HyDEService`, `ReRankingService` and `ContextualCompressionService`.

- [ ] **S-030** [TEST] WP verify and commit on `wip/impl-spring-ai/wp-rag`, then report.

### S-WP-PROMPT — Prompts, guardrails, memory, chat engine, streaming (parallel)

Owned: `AC/springai/{prompt,guardrail,memory,streaming}/**`, `BE/springai/chat/**`, `BE/service/chat/ProfileChatPromptAssembler.java`, `BE/service/chat/ManualProfileChatEngine.java` (delete), `ACT/aichat/springai/{prompt,guardrail,memory,streaming}/**`, `BET/springai/chat/**`, `BET/contract/support/EngineFixtures.java`.

- [ ] **S-040** [AI] C13 templates
  - `springai.prompt.RagInstructionsTemplates`: `PromptTemplate` / `SystemPromptTemplate` per block.
  - `SpringAiPromptAssemblerDelegate` composes the blocks behind `ProfileChatPromptAssembler`.
  - Values only, never template text; `StTemplateRenderer` must not see raw `{` / `}` from content.
  - `SystemPromptGoldenTest` must be byte-identical.

- [ ] **S-041** [SECURITY] C14 guardrails — **SUPERSEDED (1.1.0, see C-021): no guardrail advisor in any chain; the `TurnReminderAdvisor` part stays.**
  - `springai.guardrail.GuardrailCallAdvisor implements CallAdvisor` (order 100):
    - before: input policies. `Block` returns a synthetic `ChatClientResponse` carrying the reply text; `Rewrite` mutates only the outgoing prompt copy.
    - after: output policies.
  - `TurnReminderAdvisor`, ordered after the memory advisor, rewrites only the outgoing last user turn.
  - `SafeGuardAdvisorConfig` is **showcase-only, off by default**, unless main gets an equivalent keyword policy.

- [ ] **S-042** [AI] C15 memory
  - `springai.memory.ChatMessageMemoryRepository implements ChatMemoryRepository` is read-only: `findByConversationId` → `HistoryWindow.select`; `saveAll` / `deleteByConversationId` are no-ops.
  - `MessageWindowChatMemory` + `MessageChatMemoryAdvisor`, with the conversation id = the session token. `freshContext` → the advisor is omitted.

- [ ] **S-043** [AI] [BILLING] `BE/springai/chat/SpringAiProfileChatEngine implements ProfileChatEngine`
  - `router.chatClient(..).prompt().system(assembled).user(question).advisors(memory, reminder, guardrail, context params).call()`.
  - RAG goes through `RagService`. Exceptions are mapped to `LlmUnavailableException`. `LlmCompletionResult` carries the exact request.
  - Delete `ManualProfileChatEngine`.

- [ ] **S-044** [SIMPLE] C16 `springai.streaming.ChatClientStreamShowcase` (unwired) plus a fake `StreamingChatModel` test.

- [ ] **S-045** [TEST] `SpringAiChatMemoryTest`, `SpringAiGuardrailWiringTest` (the advisor short-circuits; the rewrite is not stored), an engine test; rewrite `contract/support/EngineFixtures`.

- [ ] **S-046** [TEST] WP verify and commit on `wip/impl-spring-ai/wp-prompt`, then report.

### S-WP-CALLERS — Structured output, legacy port, BYOK accessor (parallel)

Owned: `AC/springai/structured/**`, `AC/eval/JudgeClient.java`, `BE/springai/structured/**`, `BE/service/{LinkedInAnalysisService,LinkedInDraftService,LinkedInPostDraftService,LinkedInPromptService,JobPostingAiService}.java`, `BE/salary/service/SalarySuggestionService.java`, `BE/graph/SkillExtractionService.java`, `BE/byok/service/ByokAwareLlmRouter.java`, `src/common/src/main/java/com/interviewme/common/dto/ai/**` (delete), `SB/config/LlmClientAdapter.java` (delete), `ACT/aichat/eval/JudgeClientTest.java`, `ACT/aichat/springai/structured/**`, `BET/springai/structured/**`, `BET/service/{LinkedInAnalysisServiceTest,JobPostingAiService*Test}.java`, `BET/salary/**`, `BET/contract/support/StructuredFixtures.java`, `ACT/contract/support/StructuredFixtures.java`.

- [ ] **S-060** [AI] C18 structured calls
  - `BE/springai/structured/{SalaryChatCalls, JobPostingChatCalls, SkillExtractionChatCalls, LinkedInChatCalls, LinkedInPostChatCalls}` and `AC/springai/structured/JudgeChatCalls`.
  - Each uses `ChatClient...call().entity(Record.class)` (`BeanOutputConverter`; lists via `ParameterizedTypeReference`).
  - On a conversion exception, fall back to `StructuredOutputParsers.*(content)` and then to main's fallback.

- [ ] **S-061** [AI] `JudgeClient` uses `JudgeChatCalls`. `null` still means "not measured".

- [ ] **S-062** [AI] [BILLING] Port Salary, JobPosting and SkillExtraction as in L-062, through `ByokAwareLlmRouter.chatClientForUser(..)`.

- [ ] **S-063** [AI] C20 legacy port: the LinkedIn services use `LinkedInChatCalls` / `LinkedInPostChatCalls`, keeping the same quirks. Delete `common/dto/ai/*` and `LlmClientAdapter`.

- [ ] **S-064** [AI] `ByokAwareLlmRouter.chatClientForUser(tenantId, userId, requestKind)`: a BYOK or platform routed `ChatClient`, with the same cap and recording.

- [ ] **S-065** [TEST] Port the same tests as L-065 (fake model plus `ChatClient.builder(fake)`), add `SpringAiStructuredOutputTest`, and rewrite `contract/support/StructuredFixtures`.

- [ ] **S-066** [TEST] WP verify and commit on `wip/impl-spring-ai/wp-callers`, then report.

### S-WP-INTEG — Integration (serial, last)

- [ ] **S-080** [PARITY] Merge wp-rag, wp-prompt and wp-callers into `impl/spring-ai`, then run the merge-verify loop.
- [ ] **S-081** [SIMPLE] Remove dead code.
  - Remove the LangChain4j dependencies from `ai-chat/build.gradle.kts`: no `dev.langchain4j` may remain on this branch (`grep -rn "dev.langchain4j" src` is empty).
  - Run the `RestClient` and `common.dto.ai` grep gates.
- [ ] **S-082** [TEST] Run `bootJar -x test` and `test -PexcludeDocker` until green. The byte-identical test list in L-082 must pass unmodified.
- [ ] **S-083** [PARITY] Parity diffs, as in L-083.
- [ ] **S-084** [OBSERV] Report for C-015: the path map, `cloc` per `springai.*` package, gaps (no QueryRouter, no RRF joiner, no reranker, no guardrail API, status only in exception text), dependency notes.
- [ ] **S-085** [TEST] Commit on `impl/spring-ai` (no push), then clean up the worktrees and WP branches after verification.

---

## Dependency graph

```
C-001 … C-013 ──► C-014 (fork)
                    ├─► L-WP-FOUND ──► { L-WP-RAG ‖ L-WP-PROMPT ‖ L-WP-CALLERS } ──► L-WP-INTEG ─┐
                    └─► S-WP-FOUND ──► { S-WP-RAG ‖ S-WP-PROMPT ‖ S-WP-CALLERS } ──► S-WP-INTEG ─┤
                                                                                                  ▼
                                                                    C-015 ──► C-016 ──► C-017 ──► C-018
```

Up to 8 agents run at the same time: 2 foundations, then 6 parallel WPs. The Gradle locks keep it to at most 2 concurrent builds on the impl branches.

---

## Blocked Tasks

_None yet._

## Skipped Tasks

_None yet._

## Notes

These are deliberate deviations from plan.md, decided while splitting the tasks:

1. **Per-concern contract fixtures.** `contract/support/` has one fixture file per concern (`RouterFixtures`, `RagFixtures`, `EngineFixtures`, `StructuredFixtures`) instead of a single `BranchFixtures`. This lets the parallel WPs own disjoint files. The byte-identity check excludes `contract/support/**`.
2. **`HistoryWindow` lives in `ai-chat`** (`com.interviewme.aichat.history`). The framework memory stores live in `ai-chat`, and `ai-chat` cannot depend on `backend`.
3. **`RetrievedDocument` is extracted** to a top-level record on `main` (C-002). Without it, `RagTrace` / `RagTraceTest` could not stay byte-identical once `HybridRetrievalService` is deleted.
4. **`EmbeddingClient` stays as a stable port** on all branches, implemented by a raw-passthrough adapter over the framework `EmbeddingModel`. This keeps `MatchingService`, `RagasEvaluator` and `RagasEvaluatorTest` byte-identical. Framework-native code (stores, ingestors, retrievers) uses `EmbeddingModel` directly.
5. **`ByokLlmClientFactory` moves to `ai-chat`** on `main` (C-006), so the router facade can build BYOK clients. Each impl branch replaces it with its own `ByokChatModelFactory`.
6. **Profile chat calls RAG through `RagService`**, not through `AiServices.retrievalAugmentor` / a chat-attached `RetrievalAugmentationAdvisor`. This keeps the strategy fallback chain, `RagTrace` and the system-prompt placement identical, and lets WP-RAG and WP-PROMPT run in parallel. COMPARISON.md must say this, and show the idiomatic attached form as a reference snippet.
7. **No new `ai.*` keys and no gradle edits** in parallel WPs. A missing dependency is a `[B]` blocker for WP-INTEG.

## Progress Summary

**Total Tasks:** 23 (C) + 45 (L) + 46 (S) = 114 (`L-002` is intentionally unused: LangChain4j has no auto-configuration to disable, so it has no twin of `S-002`)
**Track C (this branch):** 21 done, 2 superseded (C-007, C-008) · **Blocked:** 0
**Tracks L / S:** status is kept on `impl/langchain4j` / `impl/spring-ai` (both complete; L-041 / S-041 superseded by C-021)
**Completion:** 100%

---

**Last Updated:** 2026-10-11
**Next Review:** before the next `main` → impl merge (run the five gates of CLAUDE.md § Branch model & replication)
