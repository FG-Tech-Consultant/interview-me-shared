# Implementation Plan: LLM Failure Test Harness

**Feature ID:** 037-llm-failure-test-harness
**Status:** Draft
**Created:** 2026-05-08
**Last Updated:** 2026-05-08
**Version:** 1.0.0
**Spec:** [spec.md](./spec.md)
**ADR follow-up:** ADR-006 (recommended path: `docs/adr/ADR-006-llm-failure-test-harness.md`) — author **alongside** plan.md (see §11).

---

## Reference

- **Spec:** `/var/opt/workspaces/interviewme/specs/037-llm-failure-test-harness/spec.md`
- **Pairs with:** Spec 038 (LLM Resilience Contracts) — the harness's first internal customer.
- **Constitution principles in scope** (`.specify/memory/constitution.md` v2.5.0):
  - **Principle 1 — Simplicity First**: zero new infra, reuse `LlmClient` interface + Spring profile mechanism. Rejection of WireMock standalone container and chaos proxy-killing.
  - **Principle 5 — AI Integration / LLM in backend**: harness substitutes at the `LlmClient` interface, so router/cost-tracking/RAG are exercised exactly as in PROD.
  - **Principle 16 — DEV-First Deploy Gating**: harness is what makes DEV-first gating *meaningful* — DEV smoke deterministically exercises both healthy AND degraded LLM paths.
- **Related code** read for this plan:
  - `src/ai-chat/src/main/java/com/interviewme/aichat/client/LlmClient.java` (3-method interface; safe to fake)
  - `src/ai-chat/src/main/java/com/interviewme/aichat/service/LlmRouterService.java` (entry point; throws `LlmUnavailableException`; injects `Map<String, LlmClient>` keyed by `@Component("name")`)
  - `src/ai-chat/src/main/java/com/interviewme/aichat/service/LlmUsageTrackingService.java` (`@Transactional(REQUIRES_NEW)` — must keep firing in fake mode to catch the v1.61.1 bug class)
  - `src/ai-chat/src/main/java/com/interviewme/aichat/client/OpenAiLlmClient.java` (auto-discovery via `@Component("openai")` + `@ConditionalOnProperty`)
  - `src/sboot/src/main/java/com/interviewme/config/LlmClientAdapter.java` (common-to-aichat bridge — no profile gating today)
  - `src/sboot/src/main/java/com/interviewme/config/AppInfoContributor.java` (where `llmMode` field will be added)

---

## Executive Summary

This plan implements a deterministic, in-process LLM-failure test harness with **zero new infra and zero changes to the existing `LlmClient` interface**. The architecture is **Combination B+C** (per Open Q #2 of the spec):

- **B — profile-substituted bean**: a `FakeLlmClient` is registered ONLY when Spring profile `e2e-fake-llm` is active AND property `app.test.llm-fake.enabled=true` (gate duplo). When active, it shadows the four real clients (`openai`, `gemini`, `claude`, `ollama`) by registering itself under all four bean names.
- **C — per-request behavior header**: a `FakeLlmBehaviorFilter` reads `X-Test-Llm-Behavior` (and optional `X-Test-Llm-Slow-Ms`) into a thread-local cleared in `finally`; `FakeLlmClient.complete(...)` consults that thread-local on every call.

Defense-in-depth is enforced by `FakeLlmGuardrail`, an early-boot `EnvironmentPostProcessor` that **fails the JVM startup** if (a) `prod` and `e2e-fake-llm` coexist, (b) the property/profile pair is half-set, or (c) the property is `true` outside an `e2e-fake-llm` profile. The guardrail lives in `main` source set so it fires even if the test-support source set somehow leaked onto the PROD classpath.

The fakes are produced by a **dedicated `test-support` source set in `sboot/`** (NOT Gradle `testFixtures`) — see §1 for the rationale resolving Open Q #1.

**Key Deliverables:**
- `FakeLlmClient`, `FakeLlmBehaviorFilter`, `FakeLlmBehaviorContext` (thread-local holder), `FakeLlmTestHelper` in `sboot/src/test-support/`
- `FakeLlmGuardrail` (`EnvironmentPostProcessor`) in `sboot/src/main/`
- `LlmModeInfoContributor` extension on `AppInfoContributor` exposing `llmMode: real|fake`
- `application-e2e-fake-llm.yml` profile config
- E2E spec `e2e/src/tests/llm-failure-modes.spec.ts` + helper `e2e/src/utils/llmHarness.ts`
- DEV compose updated to set `SPRING_PROFILES_ACTIVE=dev,e2e-fake-llm` and `APP_TEST_LLM_FAKE_ENABLED=true`
- ADR-006 authored alongside (see §11)

**Timeline:** ~10h focused work (per spec estimate — kept).
**Complexity:** Medium (boot-order subtleties + thread-local discipline; no architecturally hard problems).
**Versioning bump:** **MINOR** — see §8.

---

## 1. Technical Decisions Resolving Spec Open Questions

| # | Spec open question | Decision | Rationale |
|---|---|---|---|
| 1 | `testFixtures` plugin vs dedicated `test-support` source set | **Dedicated `test-support` source set in `sboot/`** | (a) `sboot` is the only module that contains the Spring Boot bootstrap and `application*.yml` — fakes need to be co-located with the boot wiring they activate; (b) `testFixtures` exposes artifacts to other modules' tests as a published variant, which is overkill for a single-consumer setup; (c) explicit source set is more discoverable for new contributors; (d) avoids cross-module test-jar publication discipline that the project does not exercise elsewhere. Open Q resolved. |
| 2 | ADR-006 timing | **Author alongside plan.md** (this iteration), not before | The architectural pattern is already crystallized in this plan (B+C combination, gate-duplo, dedicated source set). Producing the ADR in parallel with this plan + before tasks.md gives the implementer a stable reference. ADR path: `docs/adr/ADR-006-llm-failure-test-harness.md`. See §11. |
| 3 | `slow` default delay | **1500 ms** with **30000 ms hard ceiling** + override via `X-Test-Llm-Slow-Ms` header (parsed `Long`, clamped to `[0, 30000]`) | LLM client timeout in PROD is 30 s (Claude proxy default); 1500 ms keeps CI runtime tight while exercising spinner UX. The 30 s ceiling protects against a runaway test holding a worker for 10 min. The clamp emits a WARN log if the header value is out of range. |
| 4 | MCP server entry point | **Out of scope for v1.0** (consistent with spec §Out of scope) | The MCP server (Node, in `mcp/`) reaches the backend via HTTPS — the filter intercepts those calls transparently *if* the calling agent forwards `X-Test-Llm-Behavior`. We document this in `mcp/README.md` follow-up but do NOT extend the harness into the Node process. |
| 5 | Header naming | **`X-Test-Llm-Behavior`** + companion **`X-Test-Llm-Slow-Ms`** | Short, unambiguous, `Test-` prefix flags intent, future-proof for other test-only headers. Confirmed per spec author preference. |

**Cross-cutting decisions (not in spec open questions):**

- **Bean registration shape**: `FakeLlmClient` is registered as **four beans** under names `"openai"`, `"gemini"`, `"claude"`, `"ollama"` so that `LlmRouterService.clients` (a `Map<String, LlmClient>`) finds the fake regardless of `aiProperties.getDefaultProvider()`. Each bean is the **same singleton instance** (Spring's `@Bean` method returns it). This means tests can flip `ai.default-provider` freely and the harness still wins.
- **Real-client suppression**: when profile `e2e-fake-llm` is active, real client `@ConditionalOnProperty(name = "ai.<provider>.api-key")` annotations are bypassed by *not setting any API keys* in `application-e2e-fake-llm.yml`. We also add `@Profile("!e2e-fake-llm")` on each real client class as a redundant safety net (defense in depth; see §5).
- **Thread-local clearance**: enforced via `try { ... } finally { ctx.clear(); }` inside the filter. Additionally, an `@AfterEach` Junit extension `FakeLlmHarnessExtension` clears the thread-local for unit-test paths that don't go through the filter.
- **Logging**: every fake-mode invocation emits `log.info("FAKE_LLM behavior={} slowMs={} threadId={}")` so tests can assert on the log if they need to. Unknown header values emit `log.warn("FAKE_LLM unknown_behavior received={}, falling back to ok")` (AC-11).

---

## 2. Module Map

### `sboot/` — main source set (production-pathed code)

**New files:**

- `sboot/src/main/java/com/interviewme/config/llmfake/FakeLlmGuardrail.java`
  - `EnvironmentPostProcessor` registered in `META-INF/spring.factories` (or `META-INF/spring/org.springframework.boot.env.EnvironmentPostProcessor.imports`).
  - Reads `spring.profiles.active` + `app.test.llm-fake.enabled` from the prepared `Environment`.
  - Throws `IllegalStateException` (which Spring Boot turns into a hard boot failure, non-zero exit, no HTTP listener) when:
    - Profiles include both `prod` AND `e2e-fake-llm`
    - Profile `e2e-fake-llm` is active but property is not `true`
    - Property is `true` but profile is NOT `e2e-fake-llm`
- `sboot/src/main/java/com/interviewme/config/llmfake/LlmModeInfoContributor.java`
  - `InfoContributor` adding `llmMode: real|fake` to `/actuator/info`.
  - Reads `Environment.acceptsProfiles("e2e-fake-llm")`. No bean dependency on `FakeLlmClient` (so it works in all profiles).

**Modified files:**

- `sboot/src/main/java/com/interviewme/config/LlmClientAdapter.java`
  - No code change required (it delegates to `LlmRouterService` which finds the fake transparently). **Audited in this plan; confirmed safe.**
- `sboot/src/main/resources/application.yml`
  - Add `app.test.llm-fake.enabled: false` as the explicit default (gate duplo: explicit-deny posture).
- `sboot/src/main/resources/META-INF/spring/org.springframework.boot.env.EnvironmentPostProcessor.imports` (NEW or extend)
  - Register `com.interviewme.config.llmfake.FakeLlmGuardrail`.
- `sboot/build.gradle.kts`
  - Declare the new `test-support` source set (see below) and a Gradle task `testWithFakeLlm` that runs JUnit with `-Dspring.profiles.active=test,e2e-fake-llm`.

### `sboot/` — new `test-support` source set

Configured in `sboot/build.gradle.kts`:

```kotlin
sourceSets {
    create("testSupport") {
        java.srcDir("src/test-support/java")
        resources.srcDir("src/test-support/resources")
        compileClasspath += sourceSets["main"].output
        runtimeClasspath += sourceSets["main"].output
    }
}

configurations {
    named("testSupportImplementation") { extendsFrom(configurations["implementation"]) }
}

dependencies {
    "testSupportImplementation"("org.springframework.boot:spring-boot-starter-web")
    "testSupportImplementation"(project(":ai-chat"))
    testImplementation(sourceSets["testSupport"].output)
}
```

**New files:**

- `sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmClient.java`
  - Implements `com.interviewme.aichat.client.LlmClient`.
  - On `complete(LlmRequest)`:
    - Reads `FakeLlmBehaviorContext.current()`.
    - Switches on `behavior` (`ok`, `unavailable`, `timeout`, `garbage`, `slow`, default `ok`).
    - For `ok`: returns deterministic `LlmResponse` with canned content `"FAKE_OK_RESPONSE"`, `inputTokens=42`, `outputTokens=10`, `totalTokens=52`, `latencyMs=15`.
    - For `unavailable`: throws `RuntimeException("connection refused (fake)")` — `LlmRouterService` will wrap into `LlmUnavailableException`. (Real `OpenAiLlmClient` throws `RestClientException` on connect failure; the wrapping behavior is identical.)
    - For `timeout`: `Thread.sleep(timeoutMs + 100)` — relies on caller having a `RestClient` timeout shorter than that. Since fake-mode bypasses `RestClient`, we instead simulate by sleeping `aiProperties.<...>.timeoutMs + 100` using `AiProperties` injected via constructor; if `aiProperties` reports no per-provider timeout, default to 30100 ms. The test assertion side uses `awaitility` with a 35 s budget.
    - For `garbage`: returns `LlmResponse` with content `"{\"unexpected_key\":\"definitely not what the parser wants\"}"` — wrong shape for downstream JSON-mode consumers (e.g. salary suggestion endpoint). Tokens: `100 / 0 / 100`.
    - For `slow`: `Thread.sleep(slowMs)` then return same as `ok`.
  - Reports `getProvider()` = `"fake"` and `getModel()` = `"fake-model-v1"`.
- `sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmBehaviorContext.java`
  - Holds `ThreadLocal<Behavior>` (`record Behavior(String name, long slowMs)`).
  - Static methods: `set(Behavior)`, `current()` (returns `OK` default), `clear()`.
- `sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmBehaviorFilter.java`
  - `OncePerRequestFilter` registered with `@Order(Ordered.HIGHEST_PRECEDENCE + 100)`.
  - `@Component` + `@Profile("e2e-fake-llm")` (so it's auto-registered ONLY in fake-mode).
  - Reads request headers, parses behavior + slowMs, calls `FakeLlmBehaviorContext.set(...)`, calls `chain.doFilter(...)`, clears in `finally`.
  - Unknown behaviors: log WARN, set `OK`, continue (AC-11).
- `sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmConfiguration.java`
  - `@Configuration @Profile("e2e-fake-llm")` class declaring four `@Bean` methods (`openai`, `gemini`, `claude`, `ollama`) all returning the same `FakeLlmClient` singleton.
  - Includes a `@PostConstruct` that asserts `app.test.llm-fake.enabled=true` (third line of defense after guardrail; if a future refactor breaks the guardrail, this still bombs at boot before any controller registers).
- `sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmTestHelper.java`
  - Public API for unit/integration tests:
    - `static void withBehavior(String name, Runnable fn)` — sets, runs, clears in `finally`.
    - `static <T> T withBehavior(String name, long slowMs, Supplier<T> fn)`.
- `sboot/src/test-support/java/com/interviewme/testharness/llm/FakeLlmHarnessExtension.java`
  - JUnit 5 `AfterEachCallback` that calls `FakeLlmBehaviorContext.clear()` to defend against test cross-talk.
- `sboot/src/test-support/resources/application-e2e-fake-llm.yml`
  - Sets `app.test.llm-fake.enabled: true`.
  - Clears all real-provider api-keys (`ai.openai.api-key: ""`, etc.) so `@ConditionalOnProperty` on real clients does not match.
  - Sets `ai.default-provider: openai` (any value works — fake wins under all four names).

### `ai-chat/` — main source set (read-only audit)

- `ai-chat/src/main/java/com/interviewme/aichat/client/OpenAiLlmClient.java`, `ClaudeLlmClient.java`, `GeminiLlmClient.java`, `OllamaLlmClient.java`
  - **Add** `@Profile("!e2e-fake-llm")` to each class (4-line diff total). Belt-and-braces: even if `application-e2e-fake-llm.yml` ever leaked an api-key value, the real client still wouldn't register.
- No interface / signature changes (forbidden by spec §Out of scope).

### `e2e/`

**New files:**

- `e2e/src/tests/llm-failure-modes.spec.ts` (5 tests, one per behavior)
  - Each test calls a real backend endpoint that uses `LlmClient` (e.g. `POST /api/v1/jobs/ai/generate-description` after authenticated job creation, or whichever endpoint Spec 038 designates as the canonical contract).
  - Uses `request.post(..., { headers: { 'X-Test-Llm-Behavior': 'unavailable' } })`.
  - Asserts: HTTP status, response body shape, frontend toast (for behaviors that go through the React UI).
- `e2e/src/utils/llmHarness.ts`
  - Exports `withLlmBehavior(behavior: 'ok'|'unavailable'|'timeout'|'garbage'|'slow', extra?: { slowMs?: number })`.
  - Returns header dict `{ 'X-Test-Llm-Behavior': behavior, ...(extra?.slowMs && { 'X-Test-Llm-Slow-Ms': String(extra.slowMs) }) }`.
- `e2e/src/tests/smoke.spec.ts` — **modify** to add 1 assertion: DEV `/actuator/info` JSON contains `llmMode: 'fake'`. Guards against silent regression of the wiring itself (per AC-1).

### `frontend/`

- **No changes.** Per spec §New frontend, harness is backend-and-test-only. Frontend behavior is exercised through the harness without code change.

### `mcp/`, `billing/`, `common/`, `linkedin/`, `exports/`, `backend/`

- **No changes.** Plan deliberately avoids touching these.

### Operational / compose

- `src/others/docker/compose.yaml` (DEV) — modified:
  - `SPRING_PROFILES_ACTIVE=dev,e2e-fake-llm`
  - `APP_TEST_LLM_FAKE_ENABLED=true`
- `src/docker-compose.yml` (PROD) — **untouched**. Guardrail catches accidental misconfiguration.

---

## 3. Data Model

**Database delta: NONE.** No migration, no Liquibase changeset.

### In-memory state (the only "data model")

```java
// FakeLlmBehaviorContext.java
public final class FakeLlmBehaviorContext {
    public static final Behavior DEFAULT = new Behavior("ok", 0L);
    private static final ThreadLocal<Behavior> HOLDER = new ThreadLocal<>();

    public record Behavior(String name, long slowMs) {}

    public static void set(Behavior b) { HOLDER.set(b); }
    public static Behavior current() { return HOLDER.get() != null ? HOLDER.get() : DEFAULT; }
    public static void clear() { HOLDER.remove(); }
}
```

**Lifecycle invariant:** the thread-local is set in `FakeLlmBehaviorFilter.doFilter(...)` ENTRY and cleared in its `finally` block. Tests that bypass the filter must use `FakeLlmTestHelper.withBehavior(...)` which has the same `finally` discipline. Any code path that sets without clearing is a test-isolation bug.

**Rollback:** N/A — no DB writes. Removing the `e2e-fake-llm` profile from compose + restarting the container restores all real clients on boot.

---

## 4. API Contracts

### Headers (request only — these are read by the harness, never returned)

| Header | Values | Default | Notes |
|---|---|---|---|
| `X-Test-Llm-Behavior` | `ok`, `unavailable`, `timeout`, `garbage`, `slow` | `ok` (when absent or unknown) | Read ONLY when profile `e2e-fake-llm` active AND `app.test.llm-fake.enabled=true`. Silently ignored in PROD (AC-10). |
| `X-Test-Llm-Slow-Ms` | integer 0–30000 | 1500 | Only meaningful when `X-Test-Llm-Behavior: slow`. Out-of-range clamped + WARN log. |

### Response shape per behavior (downstream of the controller — the harness itself does not define HTTP responses; spec 038 will pin these contracts)

| Behavior | What `FakeLlmClient.complete(...)` produces | Likely controller-side outcome |
|---|---|---|
| `ok` | `LlmResponse(content="FAKE_OK_RESPONSE", input=42, output=10, total=52, latencyMs=15)` + canonical persistence side effects (usage event row; coins debited) | 200 + canned body |
| `unavailable` | throws `RuntimeException("connection refused (fake)")` → `LlmRouterService` catches and rethrows `LlmUnavailableException("AI service temporarily unavailable", cause)` | 503 + refund (per spec 038 contract) |
| `timeout` | sleeps `clientTimeoutMs + 100` then would return `ok` (caller's RestClient/Watchdog times out first in PROD; in fake mode no RestClient is involved, so tests must assert via configured `awaitility` budget that a wrapper times out). To reliably trip a timeout in fake mode, controllers calling `LlmClient` directly without a wrapping watchdog will simply observe a slow response. Spec 038 will define the watchdog. **For v1.0 of the harness, `timeout` is implemented as "sleep beyond a reasonable client timeout; tests assert error contract."** | 504 + refund (per spec 038) — assuming a watchdog exists |
| `garbage` | `LlmResponse(content="{\"unexpected_key\":\"...\"}", ...)` — valid JSON, wrong shape | 422 "model returned unusable response" (spec 038 contract) |
| `slow` | sleeps `slowMs` (≤30 s clamp) then returns same as `ok` | 200 with elevated `latencyMs`; UX assertion: spinner / "still working" message visible |

### `/actuator/info` — new field

```json
{
  "llm": { "provider": "openai", "model": "gpt-5" },
  "llmMode": "fake",   // NEW — "real" in PROD, "fake" when e2e-fake-llm profile active
  "os": { ... },
  "java": { ... }
}
```

`llmMode` is added by `LlmModeInfoContributor`. Smoke check (`e2e/src/tests/smoke.spec.ts`) asserts this field equals `"fake"` against DEV.

**Auth/scope:** `/actuator/info` is currently `permitAll` per `application.yml:management.endpoints.web.exposure.include: health,info,metrics`. No change.

---

## 5. Security & Multi-Tenant Gate

### Quoted hard rules (`AGENTS.md`)

> **Multi-tenancy gate (defense in depth)**
> Every authenticated controller path under `/api/v1/**` that touches a tenant-scoped resource must do BOTH:
> 1. `@PreAuthorize("hasRole('...')")` for role enforcement
> 2. Explicit `app.tenantId == user.tenantId` check in the service, throwing `AccessDeniedException` on mismatch (returns 403 to the client)
>
> Role check alone is insufficient — any COMPANY_ADMIN could fish other tenants' lead IDs without the tenant gate.

> **`@Transactional` boundary**
> Don't double-wrap `@Transactional` on a controller method that calls an `@Transactional` service AND catches checked exceptions to map to HTTP codes. The inner service marks the transaction rollback-only on throw; the outer controller `@Transactional` then throws `UnexpectedRollbackException` at commit, masking the intended 422/404 with a 500.

### Tenant isolation analysis

The harness is **bean-scoped, NOT request-or-tenant-scoped**. The single `FakeLlmClient` instance serves all four provider names and all tenants identically. The thread-local holds **only behavior selection (a string + a long)** — no tenant data, no user data, no PII. Behavior bleed across tenants is prevented by the same mechanism as behavior bleed across requests: thread-local + `finally`-clear. AC-9 covers the regression test.

**No new authenticated endpoints. No new tenant-scoped queries. No new role grants.** The `@PreAuthorize` + explicit-tenant-check pattern is therefore **N/A** to this spec — the harness is a piece of plumbing under the existing controllers, not a new endpoint.

### Defense-in-depth gates (defense against bleed-to-PROD — the dominant threat for this spec)

**Five layers, any single one of which prevents the harness from running in PROD:**

1. **Compose** — `src/docker-compose.yml` does not set `SPRING_PROFILES_ACTIVE=...,e2e-fake-llm` and does not set `APP_TEST_LLM_FAKE_ENABLED=true`.
2. **`application.yml` default** — `app.test.llm-fake.enabled: false` is the explicit default.
3. **`FakeLlmGuardrail` (`EnvironmentPostProcessor`)** — bombs at JVM startup, before any HTTP listener opens, if profile/property are inconsistent OR if `prod` + `e2e-fake-llm` coexist (AC-2, AC-3).
4. **`FakeLlmConfiguration.@PostConstruct` re-check** — second runtime assertion that the property is `true` and profile is active (catches mid-boot config trickery).
5. **Test-support source set isolation** — `FakeLlmConfiguration`, `FakeLlmClient`, `FakeLlmBehaviorFilter`, `FakeLlmTestHelper` all live in `sboot/src/test-support/`. The `bootJar` task does NOT include test-support output. If a future build script accidentally includes it, layers 1–4 still catch the bleed.

### Header silent-ignore in PROD (AC-10)

In PROD (no `e2e-fake-llm` profile), `FakeLlmBehaviorFilter` is **NOT registered as a bean** (`@Profile("e2e-fake-llm")`). The header is therefore not read by any application code. We deliberately **do NOT log received headers** (would leak the harness's existence to attackers). PROD nginx layer also does not strip the header — it just passes through to a process that ignores it. **Verified by integration test** in §7.

### `@Transactional` boundary check

`LlmUsageTrackingService.track(...)` (already shipped in v1.61.1 with `@Transactional(REQUIRES_NEW, noRollbackFor = Throwable.class)`) **MUST keep firing in fake mode** for `behavior=ok`. Otherwise tests would not catch the regression class that motivated this spec. The plan preserves this: `FakeLlmClient.complete(...)` returns a normal `LlmResponse` for `ok`, control returns to `LlmRouterService.invoke(...)`, which calls `usageTrackingService.track(...)` — same code path as PROD. **Verified by integration test** AC-4 + a dedicated assertion that an `llm_usage_event` row was inserted after a fake-mode `ok` call.

For `unavailable` / `timeout` / `garbage` / `slow`, behavior is identical to real failures — the router catches and rethrows, `track(...)` is **not** called. Refund logic (spec 038) handles the user-facing side.

---

## 6. Frontend Wiring

**None.**

- No new routes.
- No new i18n keys (existing error messages from the controllers / future spec 038 cover user-facing strings).
- No new React Query keys, no cache invalidation.
- No new `data-testid` attributes — the spec instruction is to verify *existing* error UX (toasts, refund banners, retry buttons) renders correctly under each fake behavior. Those testids already exist on the relevant components.

The E2E spec asserts the existing UX without changing it. If any test-id is missing for a target behavior assertion, that's a separate frontend follow-up and should be filed as a polish task — not folded into this spec.

---

## 7. Test Strategy

### Test pyramid

```
                E2E Tests (~25%)        — 5 spec scenarios + 1 smoke
               /                  \
          Integration Tests (~30%)     — boot-time + filter + tracking-still-fires
         /                          \
     Unit Tests (~45%)                — FakeLlmClient direct, behavior switching
```

### Unit tests (`sboot/src/test/java/com/interviewme/testharness/llm/`)

- `FakeLlmClientTest`
  - 5 tests, one per behavior, calling `client.complete(request)` directly with `FakeLlmBehaviorContext.set(...)` in arrange.
  - Covers happy-path payload determinism, exception type for `unavailable`, sleep-then-return for `slow` (asserted via `Awaitility.atLeast(slowMs)` + ceiling check), garbage payload shape.
- `FakeLlmBehaviorContextTest`
  - Verifies thread-local isolation across two threads, default returns `OK`, `clear()` removes the entry (no leak).
- `FakeLlmGuardrailTest`
  - Synthetic `Environment` instances asserting each of the 3 forbidden combinations throws `IllegalStateException` with a clear message.
- `FakeLlmTestHelperTest`
  - `withBehavior` clears thread-local even when the lambda throws.

**Framework:** JUnit 5 + AssertJ + `awaitility` (already in `spring-boot-starter-test`).

### Integration tests (`sboot/src/test/java/...`)

Run with `@SpringBootTest @ActiveProfiles({"test", "e2e-fake-llm"})`.

- `FakeLlmHarnessIntegrationTest`
  - **AC-1**: bean of type `LlmClient` is `FakeLlmClient`; `/actuator/info` returns `llmMode=fake`.
  - **AC-4** (canonical regression): hit a real LLM-routing endpoint with no header → `ok` response + assert one row in `llm_usage_event` (this is the v1.61.1 regression catch).
  - **AC-5**: send `X-Test-Llm-Behavior: unavailable` → 5xx + zero rows in `llm_usage_event`.
  - **AC-9**: launch two parallel `RestTemplate` calls on different threads with different headers; assert each thread's response matches its own header.
  - **AC-10 (negative)**: `@SpringBootTest @ActiveProfiles("test")` (no fake profile) + send `X-Test-Llm-Behavior: unavailable` → real client path tries to run (will fail in test env without api-key, but the *behavior* of the request should not be derived from the header). Asserted via Mockito spy on `FakeLlmClient` showing zero invocations.
  - **AC-11**: header value `explode` → returns `ok` + WARN log captured via `LogCaptor`.

- `FakeLlmGuardrailBootIntegrationTest`
  - Spins three sub-`SpringApplication.run(...)` invocations with the three forbidden env combinations and asserts each exits non-zero with the expected error message in stderr. **AC-2, AC-3.**

### E2E tests (`e2e/src/tests/`)

- `llm-failure-modes.spec.ts` — 5 scenarios (one per behavior) running against DEV (where `e2e-fake-llm` profile is active per §2 compose change).
  - Auth via existing `loginViaAPI` helper.
  - Use `withLlmBehavior(...)` to inject the header.
  - Hit a known LLM-routing endpoint (initial pick: `POST /api/v1/jobs/ai/generate-description` — already wired in v1.61.x).
  - Assert HTTP response shape (per future spec 038 contract — for now, just status code + non-empty error body for failure modes; assert `200` + canned content for `ok`).
  - For `slow`, assert latency > 1400 ms and that the spinner testid renders.
- `smoke.spec.ts` (existing, modified) — one new line:
  ```ts
  expect((await actuatorInfo()).llmMode).toBe('fake');
  ```

**Stability target:** AC-13 — 50 consecutive runs zero flakes. Mitigated by clamping `slow` defaults and using `Awaitility` ceilings on `timeout`.

### CI hooks

- New Gradle test tag `llm-resilience` (JUnit `@Tag("llm-resilience")`) bundling all harness-aware tests. Runs in standard pipeline.
- Pre-tag-release hook (informal — documented in `mcp/PUBLISHING.md` follow-up): if release diff touched `LlmRouterService` / `LlmClient` impls / `LlmUsageTrackingService`, ensure `llm-resilience` passed.

---

## 8. Versioning Bump

**MINOR** — bump from current PROD `v1.61.1` → **`v1.62.0`** at ship time.

- Adds a new **operational capability** (fake-LLM profile) and a new public-facing actuator field (`llmMode`). New tests are not user-visible but the actuator field IS, and the DEV-vs-PROD topology check is now a meaningful signal.
- Nothing breaking, nothing schema-impacting, no API contract change → not MAJOR.
- More than a bug fix → not PATCH.

Both `src/gradle.properties` (`appVersion=1.62.0`) and `src/frontend/package.json` (`"version": "1.62.0"`) updated together (per CLAUDE.md).

---

## 9. Deployment Plan (DEV-first; per Constitution Principle 16)

1. Local: `./gradlew :sboot:test` then `./gradlew :sboot:bootJar -x test`. All unit + integration tests green.
2. Build Docker image: `cd src && bash buildImage.sh 1.62.0`. Tag `interview-me:latest`.
3. **DEV deploy ONLY**: `cd src/others/docker && docker compose up -d`.
4. Wait for DEV health UP: `curl -sf https://dev-apps.fhgomes.com/interviewme-app/actuator/info` returns `version=1.62.0` AND `llmMode=fake`. **The `llmMode=fake` check is the new acceptance signal** — if it's `real`, the wiring regressed silently; STOP and debug.
5. Run smoke + harness E2E: `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts llm-failure-modes.spec.ts`. Both must pass.
6. **Ask Fernando before PROD promote** (per CLAUDE.md autonomy + constitution).
7. PROD promote (only after explicit approval):
   - Update `src/.env` `IM_APP_VERSION=1.62.0`.
   - `cd src && docker compose up -d`.
   - Verify PROD `/actuator/info` returns `version=1.62.0` AND `llmMode=real`. If `llmMode=fake` in PROD, the guardrail failed — pull image immediately, DO NOT roll forward, escalate.

### Rollback strategy

If `llmMode=fake` ever appears in PROD (catastrophic guardrail bypass): `docker compose down`, redeploy previous tag `v1.61.1`, then debug offline. The bug class is so severe that "rollback first, debug later" is the correct posture.

If a fake-mode test causes false positives in DEV: temporarily comment out `e2e-fake-llm` from DEV compose, redeploy DEV, debug locally — do NOT touch PROD.

---

## 10. ADR-006 (REQUIRED)

**Recommendation:** author ADR-006 alongside this plan, **before tasks.md**.

**Path:** `docs/adr/ADR-006-llm-failure-test-harness.md`

**One-paragraph summary** to seed the ADR:

> We adopt a profile-substituted, header-driven LLM-failure test harness over (a) WireMock standalone, (b) chaos proxy-killing, (c) Mockito-only mocking. The chosen pattern reuses the existing `LlmClient` interface and Spring's profile mechanism with zero new infra. A `FakeLlmClient` implementing the production interface is registered ONLY when profile `e2e-fake-llm` is active AND property `app.test.llm-fake.enabled=true` (gate duplo); per-request behavior is selected via the `X-Test-Llm-Behavior` HTTP header read by a profile-conditional `OncePerRequestFilter` that stores a thread-local cleared in `finally`. Defense-in-depth against PROD bleed is enforced by a five-layer guardrail (compose default, `application.yml` default, `EnvironmentPostProcessor` boot-time gate, `@PostConstruct` re-check, and `bootJar`-excluded test-support source set). Trade-offs accepted: harness covers HTTP-scoped paths only (not `@Async`, not the MCP Node process); behaviors expressible only through the existing `LlmClient` interface (extending the contract is forbidden by spec 037 §Out of scope; if needed, must go through spec 038 first).

ADR alternatives section will explicitly capture WireMock, chaos proxy-kill, and pure Mockito mocking as rejected approaches with rationale (already drafted in spec §Surface area / Constitution alignment).

---

## 11. Risk Register

| # | Risk | Probability | Impact | Mitigation |
|---|---|---|---|---|
| R1 | **Bleed-to-PROD**: `e2e-fake-llm` profile + `app.test.llm-fake.enabled=true` accidentally set in PROD (env var typo, copy-paste from DEV compose, build script regression) | Low | **Critical** | Five-layer guardrail (§5). Synthetic test in CI: deliberately misconfigure a container at boot, assert it exits non-zero. PROD smoke asserts `llmMode=real` post-deploy. |
| R2 | **Thread-local leak** across requests on a thread-pool worker, causing behavior bleed between unrelated tenant requests | Medium | High | `finally`-clear in `FakeLlmBehaviorFilter`. `FakeLlmHarnessExtension` JUnit `AfterEach` clear. AC-9 integration test covers cross-thread scenario. Docs in `FakeLlmBehaviorContext` flag the invariant. |
| R3 | **`slow` / `timeout` test flakes**: sleep-based timing is jittery on shared CI runners | Medium | Medium | `slow` default 1500 ms with `Awaitility.atLeast(1400)` (100 ms slack). `timeout` uses `clientTimeoutMs + 100` and a hard 30 s ceiling. Mark relevant tests with `@Tag("timing-sensitive")` so CI policy can retry once before failing. |
| R4 | **`testFixtures` vs custom source set bikeshed during implementation**: implementer second-guesses the §1 decision and rebuilds with `testFixtures`, doubling the work | Low | Low | This plan + ADR-006 commit explicitly to dedicated `test-support` source set. tasks.md will reference the decision verbatim. |
| R5 | **Real client `@Profile("!e2e-fake-llm")` annotation drift**: a future provider client (e.g. a Llama 4 client) is added without the negative profile annotation, allowing both real and fake to register simultaneously | Medium | High | Architectural test (`ArchUnit` rule, follow-up ticket): assert every class implementing `LlmClient` either lives in test-support OR has `@Profile("!e2e-fake-llm")`. Track in spec 038 if not delivered here. Filed as risk-mitigation TODO. |
| R6 | **`LlmUsageTrackingService` REQUIRES_NEW pathway breaks under fake mode** because the test transaction context differs from PROD (e.g. test rollback semantics swallow the side-effect, hiding regressions) | Medium | High (defeats the spec's primary motivation) | Dedicated integration test `FakeLlmHarnessIntegrationTest#ok_persistsUsageEvent` asserts `SELECT count(*) FROM llm_usage_event WHERE ...` returns 1 after a fake `ok` call. Without this assertion the harness fails its own success criterion. |
| R7 | **`LlmRouterService` provider-name lookup gets a future enhancement** that bypasses the `Map<String, LlmClient> clients` injection (e.g. switches to per-tenant explicit class lookup) | Low | High | This plan is read-only on `LlmRouterService`. Spec 038 may evolve the router; if it does, harness wiring needs re-verification. Captured as a tasks.md checkpoint: "post spec-038 ship, re-run `FakeLlmHarnessIntegrationTest#ac1`". |

---

## 12. Open Questions / Deferred Decisions

**Resolved during planning:**
- [x] Source-set strategy → dedicated `test-support` in `sboot/` (§1).
- [x] ADR timing → alongside plan.md (§1, §11).
- [x] Slow default → 1500 ms, 30 s ceiling, `X-Test-Llm-Slow-Ms` override (§1).
- [x] Header naming → `X-Test-Llm-Behavior` + `X-Test-Llm-Slow-Ms` (§1).
- [x] MCP coverage → out of scope v1.0 (§1).

**Deferred to spec 038 / follow-up:**
- [ ] Watchdog/timeout wrapper around `LlmClient.complete(...)` so `timeout` behavior produces a deterministic 504 — **belongs in spec 038**, not here.
- [ ] Refund-on-failure controller-side contract per behavior — **belongs in spec 038**.
- [ ] `ArchUnit` rule enforcing every `LlmClient` impl carries `@Profile("!e2e-fake-llm")` (R5 mitigation) — file as polish task.
- [ ] BYOK-bad-credential sixth behavior (`byok_invalid`) — explicitly out of scope per spec §Out of scope.
- [ ] Async / scheduled-job entry points coverage — out of scope per spec §Out of scope.

---

## References

- [Feature Specification](./spec.md)
- [Project Constitution](../../.specify/memory/constitution.md) (v2.5.0) — Principles 1, 5, 16
- [Tech Context](../../.specify/memory/tech-context.md)
- [AGENTS.md](../../src/AGENTS.md) — multi-tenancy gate + `@Transactional` boundary rules quoted in §5
- `src/ai-chat/src/main/java/com/interviewme/aichat/client/LlmClient.java`
- `src/ai-chat/src/main/java/com/interviewme/aichat/service/LlmRouterService.java`
- `src/ai-chat/src/main/java/com/interviewme/aichat/service/LlmUsageTrackingService.java`
- `src/sboot/src/main/java/com/interviewme/config/AppInfoContributor.java`

---

## Sign-Off

**Planning Complete:** Yes
**Constitution Validated:** Principles 1, 5, 16 — all PASSED. Other principles N/A (no DB, no auth surface, no async, no LinkedIn).
**Ready for Implementation:** Yes — pending ADR-006 authorship (parallel track) and Fernando's sign-off on the version-bump (MINOR → 1.62.0).

**Recommended next handoff:** `im-task-decomposer` against this plan path.

---

**Plan Version:** 2.0.0 (Amendment 2026-05-08 — chaos-via-flag, no new profile)
**Last Updated:** 2026-05-08
**Estimated Implementation Time:** ~7h (down from ~10h; profile/yml/compose tasks dropped)

---

## Amendment 2026-05-08 — Chaos via flag, no new profile

**Decision (Fernando, 2026-05-08):** drop the `e2e-fake-llm` Spring profile. Drop `application-e2e-fake-llm.yml`. Do not add a new `SPRING_PROFILES_ACTIVE` permutation to DEV compose. The test harness lives **inside the existing `dev` profile**.

### Why

- Operational cost: every profile is a new failure surface (env var typos, compose drift, missing yml in PROD jar). The v1.61.1 incident showed that we already struggle with single-profile correctness.
- Reversal cost: removing a profile from PROD compose later is its own deploy. A flag is just a property flip.
- Conceptual fit: the user wants **chaos-style failure injection** — flip a flag, send a header, watch the request fail in N modes. That's a feature toggle, not an environment.

### New design (overrides §1, §2 profile sections, §5 defense layers, §9 deploy)

1. **Flag**: `app.test.llm-fake.enabled` (boolean, default `false`).
   - `application.yml` (root, prod-inherited): `app.test.llm-fake.enabled: false`.
   - `application-dev.yml`: `app.test.llm-fake.enabled: true`.
   - PROD compose: untouched. Default-false applies. No env var to flip.
2. **Decorator pattern (not bean swap)**: `LlmRouterService.invoke(...)` checks `FakeLlmHolder.current()` BEFORE calling `client.complete(request)`. Flow:
   - Flag disabled → holder is always null → real client always called. No code path change in PROD.
   - Flag enabled (DEV) + no header → holder null → real client called.
   - Flag enabled (DEV) + header present → filter populates holder → router returns synthetic response per behavior, never touches the real client.
3. **No `@Profile` annotations on real clients.** They register normally in every profile. The decorator decides per-request.
4. **`FakeLlmBehaviorFilter`** is registered as a `@Bean` with `@ConditionalOnProperty(name = "app.test.llm-fake.enabled", havingValue = "true")`. In PROD (flag false), the filter is not registered → header is silently dropped → no log leak.
5. **Guardrail (single layer, sufficient)**: `FakeLlmConfiguration` has `@PostConstruct` that asserts: if `Environment.acceptsProfiles("prod")` AND flag is `true` → throw `IllegalStateException` and abort boot.
   - Drops `EnvironmentPostProcessor` (was overkill for this attack surface).
   - Drops the 4 `@Profile("!e2e-fake-llm")` annotations on real clients (no longer needed).
6. **`/actuator/info` `llmMode` field**: now derived from the flag (`fake` if flag enabled, `real` if disabled). Same field, same smoke check. PROD asserts `llmMode=real`; DEV asserts `llmMode=fake`.
7. **Test source set**: still recommended (keeps `FakeLlmClient` out of `bootJar`). Decision unchanged from §2.
8. **DEV compose**: **no env var change needed.** `application-dev.yml` already loaded by virtue of `SPRING_PROFILES_ACTIVE=dev` (existing). Just commit the flag in the yml.
9. **Thread-local clearance**: unchanged — filter clears in `finally`, mandatory.

### What this drops from the original plan

| Original artifact | Status |
|---|---|
| Profile `e2e-fake-llm` | **DROPPED** |
| `application-e2e-fake-llm.yml` | **DROPPED** |
| `EnvironmentPostProcessor` (`FakeLlmGuardrail`) | **DROPPED** (replaced by `@PostConstruct`) |
| `@Profile("!e2e-fake-llm")` on `OpenAiLlmClient`, `ClaudeLlmClient`, `GeminiLlmClient`, `OllamaLlmClient` | **DROPPED** |
| `META-INF/spring.factories` registration | **DROPPED** |
| DEV compose env var changes | **DROPPED** |
| Bean swap (`@Bean` returning `FakeLlmClient` under all 4 names) | **DROPPED** (decorator instead) |

### What this keeps

- `FakeLlmClient` (or `FakeLlmBehavior` strategy enum + dispatcher — the 5 behaviors are unchanged).
- `FakeLlmHolder` (thread-local).
- `FakeLlmBehaviorFilter` (now `@ConditionalOnProperty` instead of `@Profile`).
- `FakeLlmConfiguration` (now with `@PostConstruct` guardrail).
- `LlmModeInfoContributor` (reads flag instead of profile).
- All unit tests, all integration tests (incl. T-023 v1.61.1 REGRESSION catch), all 5 E2E scenarios.
- Test-support source set excluded from `bootJar`.

### What changes in `LlmRouterService`

One additional check at the top of `invoke(...)`:

```java
private LlmCompletionResult invoke(...) {
    var fakeBehavior = FakeLlmHolder.current();
    if (fakeBehavior != null) {
        return fakeBehavior.synthesize(client.getProvider(), effectiveModel, ...);
    }
    // existing real-client path unchanged
}
```

`FakeLlmHolder.current()` returns `null` unless the filter populated it. The filter only registers when flag is true. PROD code path = zero overhead, zero behavior change.

### PROD safety check (replaces §5 5-layer defense)

Three checks, all sufficient:
1. **Default-false flag** in `application.yml`.
2. **Filter `@ConditionalOnProperty`** — not registered in PROD.
3. **`@PostConstruct` guardrail** — boot fails if `prod` profile + flag true.

If a future deploy somehow flips the flag in PROD, the guardrail aborts boot. The decorator check is a no-op (holder always null because filter didn't populate). Worst case: PROD won't start. No silent bleed.

### Tasks impact (see `tasks.md` amendment block)

- Drop: T-013, T-015, T-018, T-019, T-020, T-021, T-024 (boot-fail integration test for `EnvironmentPostProcessor`), T-031 partially.
- Modify: T-012 (`FakeLlmGuardrail` becomes `@PostConstruct` check, not `EnvironmentPostProcessor`), T-014, T-016, T-017, T-022 (`LlmRouterService` decorator hook).
- Add: T-015b (flag in `application-dev.yml`), T-022b (decorator check in `LlmRouterService`), T-024b (integration test asserting flag-false PROD path = real client).

Net: ~5-7 fewer tasks, ~3h saved.

---

---

## 5-line digest

1. **Architecture**: profile-substituted `FakeLlmClient` (registered under all 4 provider names) + per-request `X-Test-Llm-Behavior` header read by a profile-conditional `OncePerRequestFilter` that stores a thread-local cleared in `finally`. Zero new infra, zero `LlmClient` interface drift.
2. **Modules touched**: `sboot/` (new `test-support` source set + `FakeLlmGuardrail` + `LlmModeInfoContributor` in main), `ai-chat/` (4-line `@Profile("!e2e-fake-llm")` annotations), `e2e/` (1 new spec + 1 helper + 1 smoke assertion), DEV compose; **frontend/, billing/, common/, mcp/ untouched**.
3. **Defense-in-depth**: 5-layer PROD-bleed guard (compose default, `application.yml` default, `EnvironmentPostProcessor` boot-fail, `@PostConstruct` re-check, `bootJar`-excluded source set). Header silently ignored in PROD (no log leak). Thread-local cleared in `finally`. Existing `LlmUsageTrackingService` REQUIRES_NEW path verified by integration test (catches the v1.61.1 regression class).
4. **Test strategy**: 4 unit-test classes + 2 integration-test classes (incl. boot-fail negative tests) + 5 E2E scenarios (one per behavior) + 1 smoke `llmMode=fake` assertion. CI tag `llm-resilience`.
5. **Ship**: MINOR bump to **v1.62.0**, DEV-first per Principle 16, PROD smoke asserts `llmMode=real` post-deploy. ADR-006 authored alongside (path `docs/adr/ADR-006-llm-failure-test-harness.md`). 6 risks logged; R1 (bleed-to-PROD) mitigated by 5 layers, R6 (REQUIRES_NEW path drift) mitigated by dedicated regression assertion.
