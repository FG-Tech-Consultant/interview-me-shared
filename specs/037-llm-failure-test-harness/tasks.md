# Tasks: LLM Failure Test Harness (Spec 037)

**Feature ID:** 037-llm-failure-test-harness
**Wave target:** 39 — platform reliability / dev-experience
**Status:** Not Started
**Created:** 2026-05-08
**Last Updated:** 2026-05-08
**Spec:** [spec.md](./spec.md)
**Plan:** [plan.md](./plan.md)
**ADR:** `docs/adr/ADR-006-llm-failure-test-harness.md` (authored alongside as T-001)

---

## Task Status Legend

- `[ ]` Not Started
- `[P]` In Progress
- `[X]` Completed
- `[B]` Blocked
- `[S]` Skipped

## Task Priority Tags

- **[ADR]** — Architecture Decision Record
- **[BUILD]** — Gradle / source-set wiring
- **[CONFIG]** — Boot config / profile / properties
- **[GUARD]** — Defense-in-depth boot gate (Risk R1)
- **[FAKE]** — `FakeLlmClient` and behavior plumbing
- **[FILTER]** — Servlet filter / thread-local (Risk R2)
- **[ACTUATOR]** — `/actuator/info` contributor
- **[TEST-UNIT]** — JUnit unit tests
- **[TEST-INT]** — `@SpringBootTest` integration tests
- **[REGRESSION]** — Explicit regression catch (v1.61.1 `REQUIRES_NEW` path, Risk R6)
- **[E2E]** — Playwright spec
- **[DEPLOY]** — Compose / DEV / PROD wiring
- **[VERIFY]** — Compile + test gate at end of phase
- **[P]** — Parallelizable with prior task in same phase (no inter-dep)

---

## Phase 1 — Test-Support Source Set + `FakeLlmClient` + Unit Tests (Estimated: 3h)

Goal: produce the fake client and its thread-local plumbing in a dedicated `test-support` source set, fully unit-tested, with zero changes to `main` source set yet (no boot wiring).

### ADR + source-set scaffolding (sequential)

- [ ] **T-001** [ADR] Author `docs/adr/ADR-006-llm-failure-test-harness.md`
  - Files: `docs/adr/ADR-006-llm-failure-test-harness.md` (NEW).
  - Use the one-paragraph summary in plan §10 as the seed; expand sections: Context, Decision (Combination B+C), Alternatives Rejected (WireMock standalone, chaos proxy-kill, pure Mockito), Consequences (5 defense layers, HTTP-only scope, MCP/async deferred), References to spec.md + plan.md.
  - Acceptance: file exists, ≤ 250 lines, links from spec.md and plan.md resolve.
  - **Owner-area:** docs · **Estimate:** 25min

- [ ] **T-002** [BUILD] Declare `test-support` source set in `sboot/build.gradle.kts`
  - Files: `src/sboot/build.gradle.kts`.
  - Add `sourceSets { create("testSupport") { ... } }`, `testSupportImplementation` configuration extending `implementation`, `testImplementation(sourceSets["testSupport"].output)`, and dependency on `project(":ai-chat")`.
  - Add Gradle task `testWithFakeLlm` running JUnit with `-Dspring.profiles.active=test,e2e-fake-llm`.
  - Depends on: T-001 (none technical, but ADR ratifies the source-set choice).
  - Acceptance: `cd src && ./gradlew :sboot:compileTestSupportJava` succeeds (no sources yet → no-op success).
  - **Owner-area:** sboot · **Estimate:** 25min

### FakeLlmClient + thread-local context (parallel after T-002)

- [ ] **T-003** [FAKE] [P] Create `FakeLlmBehaviorContext`
  - Files: `src/sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmBehaviorContext.java` (NEW).
  - `ThreadLocal<Behavior>` holder with `record Behavior(String name, long slowMs)`, `DEFAULT = new Behavior("ok", 0L)`, static `set/current/clear`. `current()` returns DEFAULT when unset.
  - Acceptance: `./gradlew :sboot:compileTestSupportJava` succeeds.
  - **Owner-area:** sboot/test-support · **Estimate:** 15min

- [ ] **T-004** [FAKE] [P] Create `FakeLlmTestHelper`
  - Files: `src/sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmTestHelper.java` (NEW).
  - Public API: `withBehavior(String, Runnable)` and `<T> withBehavior(String, long, Supplier<T>)`. Both wrap in `try/finally` calling `FakeLlmBehaviorContext.clear()`.
  - Depends on: T-003.
  - Acceptance: `./gradlew :sboot:compileTestSupportJava` succeeds.
  - **Owner-area:** sboot/test-support · **Estimate:** 15min

- [ ] **T-005** [FAKE] Create `FakeLlmClient` implementing `com.interviewme.aichat.client.LlmClient`
  - Files: `src/sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmClient.java` (NEW).
  - Switch on `FakeLlmBehaviorContext.current().name()`:
    - `ok` → deterministic `LlmResponse(content="FAKE_OK_RESPONSE", input=42, output=10, total=52, latencyMs=15)`.
    - `unavailable` → `throw new RuntimeException("connection refused (fake)")`.
    - `timeout` → `Thread.sleep(timeoutMs + 100)` (fall back to 30100ms when `AiProperties` does not define a per-provider timeout).
    - `garbage` → `LlmResponse(content="{\"unexpected_key\":\"definitely not what the parser wants\"}", 100, 0, 100, 12)`.
    - `slow` → `Thread.sleep(slowMs)` then return same shape as `ok`.
    - default / unknown → log WARN, return `ok`.
  - Reports `getProvider() = "fake"`, `getModel() = "fake-model-v1"`.
  - SLF4J `log.info("FAKE_LLM behavior={} slowMs={} threadId={}", ...)` on every invocation.
  - Depends on: T-003.
  - Acceptance: `./gradlew :sboot:compileTestSupportJava` succeeds; class implements all 3 `LlmClient` methods.
  - **Owner-area:** sboot/test-support · **Estimate:** 30min

### JUnit extension (sequential after T-003)

- [ ] **T-006** [FAKE] Create `FakeLlmHarnessExtension` (JUnit 5 `AfterEachCallback`)
  - Files: `src/sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmHarnessExtension.java` (NEW).
  - Single responsibility: invoke `FakeLlmBehaviorContext.clear()` in `afterEach`. Defends against test cross-talk on paths that bypass the filter.
  - Depends on: T-003.
  - Acceptance: `./gradlew :sboot:compileTestSupportJava` succeeds.
  - **Owner-area:** sboot/test-support · **Estimate:** 10min

### Unit tests (parallel after T-005)

- [ ] **T-007** [TEST-UNIT] [P] Write `FakeLlmClientTest`
  - Files: `src/sboot/src/test/java/com/interviewme/testharness/llm/FakeLlmClientTest.java` (NEW).
  - 5 tests, one per behavior. Arrange via `FakeLlmBehaviorContext.set(...)`. For `slow`, use `Awaitility.atLeast(1400ms)` + ceiling `2500ms`. For `unavailable`, assert exception type + message.
  - Depends on: T-005.
  - Acceptance: `./gradlew :sboot:test --tests FakeLlmClientTest` green.
  - **Owner-area:** sboot/test · **Estimate:** 30min

- [ ] **T-008** [TEST-UNIT] [P] Write `FakeLlmBehaviorContextTest`
  - Files: `src/sboot/src/test/java/com/interviewme/testharness/llm/FakeLlmBehaviorContextTest.java` (NEW).
  - Verifies thread-local isolation (2 threads, different behaviors), default returns OK, `clear()` removes the entry (no leak after `clear`).
  - Depends on: T-003.
  - Acceptance: `./gradlew :sboot:test --tests FakeLlmBehaviorContextTest` green.
  - **Owner-area:** sboot/test · **Estimate:** 20min

- [ ] **T-009** [TEST-UNIT] [P] Write `FakeLlmTestHelperTest`
  - Files: `src/sboot/src/test/java/com/interviewme/testharness/llm/FakeLlmTestHelperTest.java` (NEW).
  - Asserts `withBehavior` clears the thread-local even when the lambda throws.
  - Depends on: T-004.
  - Acceptance: `./gradlew :sboot:test --tests FakeLlmTestHelperTest` green.
  - **Owner-area:** sboot/test · **Estimate:** 15min

### Phase 1 verify (sync point)

- [ ] **T-010** [VERIFY] Phase-1 compile + test gate
  - Run `cd src && ./gradlew :sboot:compileTestSupportJava :sboot:test --tests "com.interviewme.testharness.llm.*"`.
  - Acceptance: all Phase-1 unit tests green; no `main` source set changes yet (verify with `git diff --stat src/sboot/src/main/`).
  - **Owner-area:** sboot · **Estimate:** 10min

---

## Phase 2 — Filter + Guardrail + `EnvironmentPostProcessor` (Estimated: 2h)

Goal: register the request-scoped filter and the boot-time gate. The guardrail lives in `main` source set so it fires even if test-support somehow leaks onto the PROD classpath.

### Filter (sequential — depends on Phase 1)

- [ ] **T-011** [FILTER] Create `FakeLlmBehaviorFilter` (`OncePerRequestFilter`)
  - Files: `src/sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmBehaviorFilter.java` (NEW).
  - `@Component @Profile("e2e-fake-llm") @Order(Ordered.HIGHEST_PRECEDENCE + 100)`.
  - Reads `X-Test-Llm-Behavior` (default `ok`) and `X-Test-Llm-Slow-Ms` (default 1500, clamp `[0, 30000]` with WARN on out-of-range).
  - Sets `FakeLlmBehaviorContext.set(...)` before `chain.doFilter(...)`, `clear()` in `finally`.
  - Unknown behavior values: log WARN, set `OK`, continue (AC-11).
  - **Do NOT log header presence** when filter is absent (AC-10 — covered by `@Profile` not registering it in PROD).
  - Depends on: T-003, T-005.
  - Acceptance: `./gradlew :sboot:compileTestSupportJava` succeeds.
  - **Owner-area:** sboot/test-support · **Estimate:** 25min

### Guardrail (parallel with filter — different file, independent compile unit)

- [ ] **T-012** [GUARD] [P] Create `FakeLlmGuardrail` (`EnvironmentPostProcessor`)
  - Files: `src/sboot/src/main/java/com/interviewme/config/llmfake/FakeLlmGuardrail.java` (NEW).
  - Implements `EnvironmentPostProcessor`. Reads `spring.profiles.active` + `app.test.llm-fake.enabled` from the prepared `Environment`.
  - Throws `IllegalStateException` (Spring Boot turns into hard boot failure, non-zero exit, no HTTP listener) when ANY of:
    - profiles include both `prod` AND `e2e-fake-llm` (AC-2)
    - profile `e2e-fake-llm` active but property is not `true` (AC-3)
    - property is `true` but profile is NOT `e2e-fake-llm` (AC-3 inverse)
  - Error messages MUST contain literal strings `"e2e-fake-llm profile must never coexist with prod"` and `"gate duplo"` so smoke tests can grep stderr.
  - Acceptance: `./gradlew :sboot:compileJava` succeeds.
  - **Owner-area:** sboot/main · **Estimate:** 25min

- [ ] **T-013** [GUARD] Register `FakeLlmGuardrail` via Spring Boot factories
  - Files: `src/sboot/src/main/resources/META-INF/spring/org.springframework.boot.env.EnvironmentPostProcessor.imports` (NEW or extend).
  - Single line: `com.interviewme.config.llmfake.FakeLlmGuardrail`.
  - Depends on: T-012.
  - Acceptance: file present, `./gradlew :sboot:bootJar -x test` succeeds.
  - **Owner-area:** sboot/main · **Estimate:** 5min

### Phase 2 verify (sync point)

- [ ] **T-014** [VERIFY] Phase-2 compile gate
  - Run `cd src && ./gradlew :sboot:compileJava :sboot:compileTestSupportJava`.
  - Acceptance: both source sets compile; guardrail is reachable from `main` (verify with `jar tf` on `bootJar` output containing `FakeLlmGuardrail.class`).
  - **Owner-area:** sboot · **Estimate:** 10min

---

## Phase 3 — Profile Config + Boot Wiring + `@Profile("!e2e-fake-llm")` Defense (Estimated: 2h)

Goal: register `FakeLlmClient` under all four provider names when profile is active, and add belt-and-braces `@Profile("!e2e-fake-llm")` annotations on the four real clients so they never co-register.

### Profile config + bean wiring (sequential — depends on T-005)

- [ ] **T-015** [CONFIG] Create `application-e2e-fake-llm.yml`
  - Files: `src/sboot/src/test-support/resources/application-e2e-fake-llm.yml` (NEW).
  - `app.test.llm-fake.enabled: true`. Clear all real-provider `api-key` properties (`ai.openai.api-key: ""`, `ai.gemini.api-key: ""`, `ai.claude.api-key: ""`, `ai.ollama.api-key: ""`). Set `ai.default-provider: openai` (any value works — fake wins under all four names).
  - Acceptance: file present; `./gradlew :sboot:processTestSupportResources` succeeds.
  - **Owner-area:** sboot/test-support · **Estimate:** 10min

- [ ] **T-016** [CONFIG] Add explicit-default `app.test.llm-fake.enabled: false` to `application.yml`
  - Files: `src/sboot/src/main/resources/application.yml` (modify).
  - Append `app.test.llm-fake.enabled: false` under top-level `app.test`. Explicit-deny posture is required by the guardrail's third forbidden combination (property `true` outside `e2e-fake-llm` profile).
  - Acceptance: `./gradlew :sboot:processResources` succeeds; `grep -A1 'llm-fake' src/sboot/src/main/resources/application.yml` shows `enabled: false`.
  - **Owner-area:** sboot/main · **Estimate:** 5min

- [ ] **T-017** [CONFIG] Create `FakeLlmConfiguration` (4-bean registration)
  - Files: `src/sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmConfiguration.java` (NEW).
  - `@Configuration @Profile("e2e-fake-llm")`. Four `@Bean` methods (`openai`, `gemini`, `claude`, `ollama`) all returning the SAME `FakeLlmClient` singleton instance (cache via field).
  - `@PostConstruct` re-asserts `app.test.llm-fake.enabled == true` (third defense layer per plan §5).
  - Depends on: T-005.
  - Acceptance: `./gradlew :sboot:compileTestSupportJava` succeeds.
  - **Owner-area:** sboot/test-support · **Estimate:** 25min

### Real-client `@Profile("!e2e-fake-llm")` annotations (parallel — 4 independent edits)

- [ ] **T-018** [GUARD] [P] Add `@Profile("!e2e-fake-llm")` to `OpenAiLlmClient`
  - Files: `src/ai-chat/src/main/java/com/interviewme/aichat/client/OpenAiLlmClient.java` (modify).
  - Single annotation on the class.
  - Acceptance: `./gradlew :ai-chat:compileJava` succeeds.
  - **Owner-area:** ai-chat · **Estimate:** 5min

- [ ] **T-019** [GUARD] [P] Add `@Profile("!e2e-fake-llm")` to `ClaudeLlmClient`
  - Files: `src/ai-chat/src/main/java/com/interviewme/aichat/client/ClaudeLlmClient.java` (modify).
  - Acceptance: `./gradlew :ai-chat:compileJava` succeeds.
  - **Owner-area:** ai-chat · **Estimate:** 5min

- [ ] **T-020** [GUARD] [P] Add `@Profile("!e2e-fake-llm")` to `GeminiLlmClient`
  - Files: `src/ai-chat/src/main/java/com/interviewme/aichat/client/GeminiLlmClient.java` (modify).
  - Acceptance: `./gradlew :ai-chat:compileJava` succeeds.
  - **Owner-area:** ai-chat · **Estimate:** 5min

- [ ] **T-021** [GUARD] [P] Add `@Profile("!e2e-fake-llm")` to `OllamaLlmClient`
  - Files: `src/ai-chat/src/main/java/com/interviewme/aichat/client/OllamaLlmClient.java` (modify).
  - Acceptance: `./gradlew :ai-chat:compileJava` succeeds.
  - **Owner-area:** ai-chat · **Estimate:** 5min

### Integration tests for boot wiring + REGRESSION catch (sequential after T-017 + T-018..T-021)

- [ ] **T-022** [TEST-INT] Write `FakeLlmHarnessIntegrationTest` (AC-1, AC-5, AC-9, AC-10, AC-11)
  - Files: `src/sboot/src/test/java/com/interviewme/testharness/llm/FakeLlmHarnessIntegrationTest.java` (NEW).
  - `@SpringBootTest @ActiveProfiles({"test", "e2e-fake-llm"})`. Tests:
    - `bean_isFakeLlmClient` — autowire `LlmClient` bean → `assertThat(client).isInstanceOf(FakeLlmClient.class)` (AC-1).
    - `actuator_info_returnsFake` — hit `/actuator/info` → JSON contains `llmMode=fake` (AC-1).
    - `unavailable_returnsErrorAndDoesNotPersistUsage` — `X-Test-Llm-Behavior: unavailable` against an LLM-routing endpoint → 5xx + 0 rows in `llm_usage_event` (AC-5).
    - `parallel_threadIsolation` — 2 parallel `RestTemplate` calls with different headers → each thread sees its own value (AC-9).
    - `unknownBehavior_treatedAsOkWithWarn` — `X-Test-Llm-Behavior: explode` → ok response + WARN log captured via `LogCaptor` (AC-11).
    - `noProfile_silentlyIgnoresHeader` — separate test class with `@ActiveProfiles("test")` only; send `X-Test-Llm-Behavior: unavailable` → fake bean is NOT in context, header has no effect (AC-10 negative).
  - Depends on: T-017, T-018, T-019, T-020, T-021.
  - Acceptance: `./gradlew :sboot:test --tests FakeLlmHarnessIntegrationTest` green.
  - **Owner-area:** sboot/test · **Estimate:** 45min

- [ ] **T-023** [TEST-INT] [REGRESSION] Write `FakeLlmHarnessIntegrationTest#ok_persistsUsageEvent_underReadOnlyController`
  - Files: extend `src/sboot/src/test/java/com/interviewme/testharness/llm/FakeLlmHarnessIntegrationTest.java` (modify, add 1 test method).
  - **THIS IS THE v1.61.1 REGRESSION CATCH** (Risk R6 from plan §11): with `FakeLlmClient` set to `ok` mode, hit a controller annotated `@Transactional(readOnly=true)` that calls `LlmRouterService` → assert BOTH:
    1. HTTP response is 200 (not 500 SQLState 25006).
    2. `SELECT count(*) FROM llm_usage_event WHERE created_at > ?` returns ≥ 1 (proves the `REQUIRES_NEW` outer tx in `LlmUsageTrackingService` still fires from inside the fake path).
  - If either assertion fails, the harness has failed its primary motivation — flag prominently in JavaDoc on the test method.
  - Depends on: T-022.
  - Acceptance: test green; deliberate sabotage (revert `REQUIRES_NEW` to default propagation) makes the test fail.
  - **Owner-area:** sboot/test · **Estimate:** 30min

- [ ] **T-024** [TEST-INT] [GUARD] Write `FakeLlmGuardrailBootIntegrationTest` (AC-2, AC-3)
  - Files: `src/sboot/src/test/java/com/interviewme/testharness/llm/FakeLlmGuardrailBootIntegrationTest.java` (NEW).
  - Three sub-`SpringApplication.run(...)` invocations with each forbidden env combination; assert each exits non-zero with the expected error message in stderr (`"prod"`, `"gate duplo"`).
  - Depends on: T-012, T-013.
  - Acceptance: `./gradlew :sboot:test --tests FakeLlmGuardrailBootIntegrationTest` green; covers Risk R1 (PROD bleed) at boot-time.
  - **Owner-area:** sboot/test · **Estimate:** 30min

### Phase 3 verify (sync point)

- [ ] **T-025** [VERIFY] Phase-3 compile + integration-test gate
  - Run `cd src && ./gradlew :sboot:test --tests "com.interviewme.testharness.llm.*"`.
  - Acceptance: all Phase-1/2/3 tests green; `./gradlew :sboot:bootJar -x test` succeeds; `jar tf` confirms `FakeLlmClient.class` is NOT in the bootJar (test-support exclusion working).
  - **Owner-area:** sboot · **Estimate:** 10min

---

## Phase 4 — E2E Spec + Helper (Estimated: 1.5h)

Goal: 5 Playwright tests (one per behavior) running against DEV with `e2e-fake-llm` profile, plus a helper utility.

### Helper (sequential — independent of backend changes)

- [ ] **T-026** [E2E] Create `e2e/src/utils/llmHarness.ts`
  - Files: `e2e/src/utils/llmHarness.ts` (NEW).
  - Export `withLlmBehavior(behavior: 'ok'|'unavailable'|'timeout'|'garbage'|'slow', extra?: { slowMs?: number })` returning a header dict `{ 'X-Test-Llm-Behavior': behavior, ...(extra?.slowMs && { 'X-Test-Llm-Slow-Ms': String(extra.slowMs) }) }`.
  - Add JSDoc explaining: "headers silently ignored in PROD (AC-10); only meaningful when `/actuator/info` reports `llmMode=fake`".
  - Acceptance: `cd e2e && npx tsc --noEmit` clean.
  - **Owner-area:** e2e · **Estimate:** 15min

### E2E spec (sequential after T-026 + T-025)

- [ ] **T-027** [E2E] Create `e2e/src/tests/llm-failure-modes.spec.ts` (5 scenarios)
  - Files: `e2e/src/tests/llm-failure-modes.spec.ts` (NEW).
  - 5 tests, one per behavior. Auth via existing `loginViaAPI` helper. Endpoint: `POST /api/v1/jobs/ai/generate-description` (already wired in v1.61.x).
  - For `ok`: assert 200 + canned content `FAKE_OK_RESPONSE`.
  - For `unavailable`: assert 5xx + non-empty error body.
  - For `timeout`: assert error response within `Awaitility`-style budget (≤ 35s).
  - For `garbage`: assert 4xx/5xx (spec 038 will pin exact code; for v1.0 of this spec accept any non-2xx).
  - For `slow`: assert 200 + latency between 1400ms and 2500ms; if a `data-testid="ai-spinner"` exists on the relevant page, assert visibility.
  - All paths use relative URLs (no leading `/`) per CLAUDE.md subpath rules.
  - Use `withLlmBehavior(...)` from T-026.
  - Depends on: T-025, T-026, and DEV deploy (T-031) before final verification.
  - Acceptance: `cd e2e && npx tsc --noEmit` clean (test file compiles); execution gated on T-032.
  - **Owner-area:** e2e · **Estimate:** 45min

### Phase 4 verify (sync point)

- [ ] **T-028** [VERIFY] Phase-4 typecheck gate
  - Run `cd e2e && npx tsc --noEmit`.
  - Acceptance: zero TS errors. Runtime execution deferred to Phase 5 verify (T-035).
  - **Owner-area:** e2e · **Estimate:** 5min

---

## Phase 5 — `/actuator/info` `llmMode` Field + Smoke + DEV Deploy (Estimated: 1.5h)

Goal: expose `llmMode` to `/actuator/info`, wire DEV compose, smoke against DEV, gate before PROD promote.

### Actuator contributor + smoke

- [ ] **T-029** [ACTUATOR] Create `LlmModeInfoContributor`
  - Files: `src/sboot/src/main/java/com/interviewme/config/llmfake/LlmModeInfoContributor.java` (NEW).
  - `InfoContributor` adding `llmMode: real|fake` based on `Environment.acceptsProfiles("e2e-fake-llm")`. NO bean dependency on `FakeLlmClient` (works in all profiles, including PROD where test-support is absent).
  - Acceptance: `./gradlew :sboot:compileJava` succeeds; manual local boot of `app dev` profile shows `llmMode=real` in `/actuator/info`.
  - **Owner-area:** sboot/main · **Estimate:** 20min

- [ ] **T-030** [E2E] Extend `e2e/src/tests/smoke.spec.ts` with `llmMode=fake` assertion
  - Files: `e2e/src/tests/smoke.spec.ts` (modify, add 1 expect).
  - Single new assertion: hit `/actuator/info`, assert `body.llmMode === 'fake'` when `TEST_ENV=dev`. Skip the assertion on `TEST_ENV=prod` (PROD MUST report `real`; a separate PROD-specific assertion can pin that — add as `expect(body.llmMode).toBe('real')` guarded by `if (TEST_ENV === 'prod')`).
  - Depends on: T-029.
  - Acceptance: `cd e2e && npx tsc --noEmit` clean.
  - **Owner-area:** e2e · **Estimate:** 15min

### DEV compose + deploy

- [ ] **T-031** [DEPLOY] Update DEV compose to enable harness
  - Files: `src/others/docker/compose.yaml` (modify).
  - Set `SPRING_PROFILES_ACTIVE=dev,e2e-fake-llm` and `APP_TEST_LLM_FAKE_ENABLED=true` in the app service env block.
  - PROD compose (`src/docker-compose.yml`) MUST remain untouched — verify with `git diff src/docker-compose.yml` (no output expected).
  - Depends on: T-029, T-030 (so smoke is ready before DEV restart).
  - Acceptance: `git diff src/others/docker/compose.yaml` shows only the two env vars added; PROD compose unchanged.
  - **Owner-area:** ops · **Estimate:** 10min

- [ ] **T-032** [DEPLOY] Bump version to 1.62.0 + build image
  - Files: `src/gradle.properties` (`appVersion=1.62.0`), `src/frontend/package.json` (`"version": "1.62.0"`).
  - Run `cd src && bash buildImage.sh 1.62.0`. Tag `interview-me:latest`.
  - Pre-build: clear `src/sboot/build/libs/` (per CLAUDE.md anti-stale-jar discipline).
  - Acceptance: `docker images interview-me` shows both `1.62.0` and `latest`.
  - **Owner-area:** ops · **Estimate:** 15min

- [ ] **T-033** [DEPLOY] Deploy to DEV + health check
  - Run `cd src/others/docker && docker compose up -d`.
  - Wait, then `curl -sf https://dev-apps.fhgomes.com/interviewme-app/actuator/info` returns `version=1.62.0` AND `llmMode=fake`.
  - **Risk R1 explicit verification:** if `llmMode=real` on DEV, the wiring regressed silently — STOP, debug, do NOT proceed to T-034.
  - Depends on: T-031, T-032.
  - Acceptance: `/actuator/info` JSON contains both `version=1.62.0` and `llmMode=fake`; container logs contain `FakeLlmGuardrail` ratification line (no `IllegalStateException`).
  - **Owner-area:** ops · **Estimate:** 15min (sleep 30s + health check loop, max 3 retries per CLAUDE.md health-check-pattern memory)

### Phase 5 verify (sync point + PROD-deploy STOP)

- [ ] **T-034** [VERIFY] Run smoke + harness E2E against DEV
  - Run `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts llm-failure-modes.spec.ts`.
  - Acceptance: all 6 specs (1 smoke + 5 behaviors) green; zero flakes (per AC-13 stability target).
  - **Owner-area:** e2e · **Estimate:** 10min

- [ ] **T-035** [VERIFY] **STOP — Ask Fernando before PROD promote**
  - Per CLAUDE.md PROD-deploy gating Rules 1 & 2: do NOT touch PROD compose until DEV is green AND no other versions are mid-flight.
  - PROD promote checklist (do NOT execute without sign-off):
    1. Update `src/.env` `IM_APP_VERSION=1.62.0`.
    2. `cd src && docker compose up -d`.
    3. Verify PROD `/actuator/info` returns `version=1.62.0` AND **`llmMode=real`**. If `llmMode=fake` in PROD → catastrophic guardrail bypass: `docker compose down`, redeploy `v1.61.1`, escalate.
  - Acceptance: SESSION doc updated with DEV-green status; PR / commit pushed; explicit Fernando approval logged before any PROD command runs.
  - **Owner-area:** ops · **Estimate:** 5min (review only)

---

## Phase Summary

| Phase | Tasks | Total estimate |
|---|---|---|
| 1 — Test-support source set + FakeLlmClient + unit tests | T-001 .. T-010 | 3h |
| 2 — Filter + Guardrail + EnvironmentPostProcessor | T-011 .. T-014 | 2h |
| 3 — Profile config + boot wiring + real-client `@Profile` | T-015 .. T-025 | 2h |
| 4 — E2E spec + helper | T-026 .. T-028 | 1.5h |
| 5 — Actuator `llmMode` + smoke + DEV deploy + PROD STOP | T-029 .. T-035 | 1.5h |

**Total: 35 tasks, ~10h** (matches plan §Executive Summary).

---

## Risk-Mitigation Task Index

| Risk (plan §11) | Mitigation task(s) |
|---|---|
| **R1 — Bleed-to-PROD** | T-012 (guardrail) + T-013 (factory registration) + T-024 (boot-fail integration test) + T-031 (PROD compose untouched, verified) + T-033 (DEV `llmMode=fake` health check) + T-035 (PROD `llmMode=real` post-deploy verify) |
| **R2 — Thread-local leak** | T-011 (`finally`-clear in filter) + T-006 (`AfterEachCallback`) + T-022 (AC-9 parallel-thread test) |
| **R3 — `slow`/`timeout` flakes** | T-005 (clamp to 30s) + T-007 (`Awaitility.atLeast` with 100ms slack) |
| **R5 — Real-client annotation drift** | T-018 .. T-021 (4-line `@Profile("!e2e-fake-llm")` on every existing real client). ArchUnit follow-up deferred per plan §12. |
| **R6 — REQUIRES_NEW path drift (the v1.61.1 regression class)** | **T-023** (explicit regression catch — readonly controller + fake `ok` → 200 AND `llm_usage_event` row inserted). Named explicitly per orchestrator instruction. |

---

## Notes

- **No DB migration**, no Liquibase changeset, no i18n keys, no frontend code.
- `LlmClientAdapter.java` and `LlmRouterService.java` are read-only in this spec (audited in plan §2).
- ADR-006 (T-001) is authored alongside, NOT before, per plan §1 decision.
- Header naming locked to `X-Test-Llm-Behavior` + `X-Test-Llm-Slow-Ms` (plan §1, Open Q #5).
- `testFixtures` plugin REJECTED in favor of dedicated `test-support` source set (plan §1, Open Q #1, ratified by ADR-006).
- MCP server in-process LLM calls and `@Async` paths are **out of scope** (plan §1, Open Q #4 + spec §Out of scope).

---

## Amendment 2026-05-08 — Chaos via flag, no new profile

Per plan §Amendment 2026-05-08, the following tasks change. **Read amendment block in `plan.md` BEFORE working any task below.**

### Dropped (do NOT implement)

- ~~T-013~~ — Register `FakeLlmGuardrail` via Spring Boot factories (no `EnvironmentPostProcessor` anymore)
- ~~T-015~~ — Create `application-e2e-fake-llm.yml` (no new profile)
- ~~T-018~~, ~~T-019~~, ~~T-020~~, ~~T-021~~ — `@Profile("!e2e-fake-llm")` on real clients (real clients always register; decorator decides per-request)
- ~~T-024~~ (boot-fail integration test for `EnvironmentPostProcessor` — replaced by simpler `@PostConstruct` smoke)
- ~~T-031 partial~~ — DEV compose env var changes (only flag in yml; no compose change)

### Modified

- **T-012** — `FakeLlmGuardrail` becomes a `@PostConstruct` method inside `FakeLlmConfiguration`, NOT an `EnvironmentPostProcessor`. Asserts: if `prod` profile + `app.test.llm-fake.enabled=true` → throw + abort boot.
- **T-014** — `FakeLlmBehaviorFilter` registered with `@ConditionalOnProperty(name="app.test.llm-fake.enabled", havingValue="true")` instead of `@Profile("e2e-fake-llm")`.
- **T-016** — `FakeLlmConfiguration` is `@ConditionalOnProperty(name="app.test.llm-fake.enabled", havingValue="true")`.
- **T-017** — `LlmModeInfoContributor` reads the flag (not the profile) to decide `llmMode=fake|real`.
- **T-022** — Decorator hook in `LlmRouterService.invoke()`: check `FakeLlmHolder.current()` BEFORE calling `client.complete()`; if non-null, synthesize the response and return.

### Added

- **T-015b** [CONFIG] Add `app.test.llm-fake.enabled: true` to `src/sboot/src/main/resources/application-dev.yml`. Add `app.test.llm-fake.enabled: false` to `application.yml` as default. Acceptance: `grep -r llm-fake src/sboot/src/main/resources/` returns both.
- **T-022b** [CORE] Add the `FakeLlmHolder.current()` check at the top of `LlmRouterService.invoke()`. Acceptance: integration test asserts that with flag false, `LlmRouterService` ALWAYS calls real client even if `FakeLlmHolder` is somehow populated (defense in depth — flag false trumps holder).
- **T-024b** [TEST-INT] Boot-with-`prod`-profile-and-flag-true integration test asserts boot fails with `IllegalStateException`. Replaces ~~T-024~~.

### Net impact

- ~7 tasks dropped, 3 added → net **31 tasks** (was 35), **~7h** (was ~10h).
- Phase boundaries unchanged. Phase 3 simplified (no profile config; just one yml line + one router check).
- ADR-006 (T-001) keeps the original problem statement but documents the simpler solution. Author/reviewer note this is **v2 of the design**.

---

## 5-line digest

1. **Total: 35 tasks across 5 phases (~10h)** — Phase 1 (10) test-support + unit, Phase 2 (4) filter + guardrail, Phase 3 (11) profile config + boot wiring + integration tests incl. v1.61.1 REGRESSION catch, Phase 4 (3) E2E + helper, Phase 5 (7) actuator + DEV deploy + PROD STOP. **NOTE: amendment 2026-05-08 reduces to ~31 tasks / ~7h — see amendment block above.**
2. **Phase boundaries are hard sync points** at T-010, T-014, T-025, T-028, T-034; final PROD-promote is gated by T-035 with explicit Fernando sign-off (per CLAUDE.md PROD-deploy gating Rules 1 & 2).
3. **Parallelism map**: Phase 1: T-003 || T-004 (after T-002), then T-007 || T-008 || T-009 (3-way after T-005). Phase 2: T-011 || T-012 (after T-010). Phase 3: T-018 || T-019 || T-020 || T-021 (4-way after T-017, hits 4 different ai-chat client files). Phase 4: T-026 standalone. Phase 5: sequential by deploy nature.
4. **Risk callouts**: R1 (PROD bleed) → T-012 + T-013 + T-024 + T-031 + T-033 + T-035 (six-touchpoint defense); R6 (REQUIRES_NEW drift) → **T-023 named explicitly** as the v1.61.1 regression catch (200 + `llm_usage_event` row from a `@Transactional(readOnly=true)` controller in fake `ok` mode).
5. **Ship discipline**: MINOR bump 1.61.1 → 1.62.0 (T-032), DEV-first per Principle 16 (T-033 + T-034 green before T-035), PROD STOP enforced; ADR-006 authored as T-001 before any code lands.
