# Spec 037 — LLM Failure Test Harness

**Wave target:** 39 — platform reliability / dev-experience
**Status:** spec only
**Author:** Claude (drafted from architectural memo, ADR-006 candidate, post v1.61.0 incident)
**Pairs with:** Spec 038 (LLM Resilience Contracts) — consumes this harness
**ADR follow-up:** ADR-006 needed to ratify Combination B+C (profile-substituted bean + per-request behavior header) — flagged in Open questions, not authored here

---

## Problem

In v1.61.0 PROD, `POST /api/v1/jobs/ai/generate-description` and `POST /api/v1/jobs/suggest-salary` returned **HTTP 500 / SQLState 25006** on every successful LLM call. Root cause: `LlmRouterService.persistUsageEvent` ran inside a `@Transactional(readOnly=true)` transaction after the LLM round-trip succeeded — the readonly tx refused the write.

The pathological signal: **the bug only triggered when the LLM SUCCEEDED**. In DEV the `claude-proxy` was offline, so the LLM call short-circuited to a fallback path that never reached `persistUsageEvent`. E2E ran green, smoke ran green, the bug shipped to PROD where the proxy is healthy.

Today we have **no deterministic way to test what happens when the LLM is unreachable, slow, returns garbage, or the BYOK key is revoked**. Every "LLM-down" test today is implicit and depends on the live `claude-proxy` being broken (a degraded environment is silently masquerading as a passing one). Worse, the inverse — "LLM is healthy and returns a normal response" — is *also* not deterministically testable in DEV because the proxy is intermittent.

This spec specifies a **first-class test harness** that lets backend integration tests and E2E specs ask the system "behave as if the LLM is down right now" or "behave as if the LLM returned this exact payload" with zero flakiness, zero dependency on `claude-proxy`, and zero risk of bleeding into PROD.

## ICP fit

- **Internal**: backend dev (deterministic LLM-failure tests), QA dev (E2E fallback paths), SRE (PROD-bleed protection).
- **Indirect external**: every paying customer benefits from regressions like v1.61.0 being caught in CI instead of PROD.
- Not a wedge feature — pure platform hygiene. Feeds spec 038 (LLM Resilience Contracts), which IS user-facing (graceful degradation messaging, refund-on-failure UX).

## Personas affected

- **Backend dev** writing service-layer integration tests for code that calls `LlmClient`.
- **QA dev (E2E)** writing Playwright specs that exercise frontend fallback UX (toasts, retry buttons, refund banners).
- **SRE / on-call** auditing the deploy pipeline to confirm fake-LLM mode cannot bleed into PROD.
- **Platform Admin** (indirectly): they get fewer 500s in PROD because the fallback paths are now genuinely tested.

## User stories

| ID | Priority | Story |
|---|---|---|
| US-1 | P1 | As a backend dev, I want to write a `@SpringBootTest(profiles="e2e-fake-llm")` integration test that sets a request header `X-Test-Llm-Behavior: unavailable` and asserts the controller returns a graceful 503 + refund — without depending on a real LLM provider. |
| US-2 | P1 | As an E2E dev, I want to send `X-Test-Llm-Behavior: timeout` from a Playwright spec running against DEV (with profile `e2e-fake-llm` active) and assert the frontend shows a "model is slow, retry" toast + refund debit reversal. |
| US-3 | P1 | As an SRE, I want a build-time / boot-time guard that **fails the application startup** if profile `prod` and profile `e2e-fake-llm` are both active, AND if `app.test.llm-fake.enabled=true` is ever observed in a non-test profile. The guardrail must be impossible to bypass with a single env-var typo. |
| US-4 | P1 | As a backend dev, I want behavior selection to be **per-request scoped** (thread-local, cleared at end of request) so that two parallel tests in the same JVM cannot bleed behaviors into each other. Default behavior when no header is present: `ok` (returns a canned, deterministic response). |
| US-5 | P2 | As a QA dev, I want 5 well-defined behaviors: `ok` (deterministic happy-path response), `unavailable` (immediate connection-refused-style error), `timeout` (exceeds the configured client timeout), `garbage` (returns a syntactically valid but semantically unusable payload — wrong JSON shape, hallucinated keys), `slow` (returns valid response after a configurable delay shorter than timeout — exercises latency-sensitive UX). |
| US-6 | P2 | As a backend dev migrating an existing test from a manually-mocked `LlmClient` to the harness, I want the migration to be ≤10 lines of diff per test (add profile annotation + behavior header). |
| US-7 | P2 | As a backend dev, I want the fake client to emit the **same domain events and persistence side-effects** as the real client on `ok` (usage event row written, coins debited) so that downstream assertions (refund logic, audit rows) are exercised end-to-end. |
| US-8 | P3 | As an SRE, I want the actuator info endpoint to expose whether profile `e2e-fake-llm` is active, so a quick `/actuator/info` curl in DEV vs PROD makes the deployment topology obvious. |

## Acceptance criteria

| # | Given | When | Then |
|---|---|---|---|
| AC-1 | Spring profile `e2e-fake-llm` is active AND `app.test.llm-fake.enabled=true` | App boots | `LlmClient` bean is `FakeLlmClient`, NOT any real provider client; `/actuator/info` shows `llmMode=fake` |
| AC-2 | Spring profile `prod` AND profile `e2e-fake-llm` are both active at boot | App boots | **Boot fails fast** with a clear error: "Refusing to start: e2e-fake-llm profile must never coexist with prod"; container exits non-zero; no HTTP listener opens |
| AC-3 | Spring profile `e2e-fake-llm` is active BUT `app.test.llm-fake.enabled=false` (or absent) | App boots | **Boot fails fast** with a clear error: "Profile e2e-fake-llm requires app.test.llm-fake.enabled=true (gate duplo)"; the inverse (flag true, profile absent) ALSO fails |
| AC-4 | Profile `e2e-fake-llm` active, no header set on request | Any LLM-routing endpoint is called | `FakeLlmClient` returns the canned `ok` response; usage event persisted; coins debited normally |
| AC-5 | Profile `e2e-fake-llm` active, header `X-Test-Llm-Behavior: unavailable` | Endpoint called | `FakeLlmClient` throws the same exception type the real client throws on connection refused; controller returns the contract-defined error code (e.g. 503 + refund); usage event NOT persisted; coins refunded |
| AC-6 | Profile `e2e-fake-llm` active, header `X-Test-Llm-Behavior: timeout` | Endpoint called | `FakeLlmClient` blocks for `client.timeout + 100ms`; controller times out; same error contract as real timeout |
| AC-7 | Profile `e2e-fake-llm` active, header `X-Test-Llm-Behavior: garbage` | Endpoint called | `FakeLlmClient` returns syntactically valid JSON with wrong shape; downstream parser/validator surfaces the error; controller returns the contract-defined "model returned unusable response" error |
| AC-8 | Profile `e2e-fake-llm` active, header `X-Test-Llm-Behavior: slow` (default 1500ms, overridable via header `X-Test-Llm-Slow-Ms`) | Endpoint called | `FakeLlmClient` blocks for the configured delay (must be < client timeout), then returns canned `ok` response; latency-sensitive frontend UX (spinner, "still working...") observable |
| AC-9 | Profile `e2e-fake-llm` active, two parallel requests on different threads with different `X-Test-Llm-Behavior` values | Both run concurrently | Each thread sees ONLY its own header value; no behavior bleed; thread-local cleared at end of request even on exception path |
| AC-10 | PROD profile active (no `e2e-fake-llm`), header `X-Test-Llm-Behavior: unavailable` sent by an attacker | Endpoint called | Header is **silently ignored**; real `LlmClient` is invoked; no behavior change; no log entry that would leak the existence of the test header to attackers |
| AC-11 | Profile `e2e-fake-llm` active, header value is unknown (e.g. `X-Test-Llm-Behavior: explode`) | Endpoint called | Treated as `ok` with a WARN-level log entry naming the bad value; never throws an unhandled exception that masks the test |
| AC-12 | Backend integration test importing the test fixtures source set | Test class annotated with `@SpringBootTest @ActiveProfiles("e2e-fake-llm")` | Test boots in <5s additional overhead vs a vanilla `@SpringBootTest`; `FakeLlmClient` is autowired; behavior helper API (e.g. `FakeLlmTestHelper.withBehavior("unavailable", () -> ...)`) is available |
| AC-13 | E2E spec `e2e/src/tests/llm-failure-modes.spec.ts` runs against DEV (profile active there) | Suite runs in CI | All 5 behaviors are exercised end-to-end through real HTTP; spec runs in <60s total; zero flakes across 50 consecutive runs |

## Surface area

### Constitution alignment

- **Principle 1 (Simplicity First)** — drove the rejection of WireMock standalone (extra container, extra port, extra dep tree) and chaos-style proxy-killing (flaky, only covers 1 mode). The chosen pattern reuses the existing `LlmClient` interface + Spring profile mechanism — zero new infra.
- **Principle 5 (LLM in backend)** — the harness reinforces this principle: by substituting at the `LlmClient` interface level, all tenant-config / cost-tracking / RAG plumbing above it is exercised exactly as in PROD. Tests don't bypass the router.
- **Principle 16 (DEV-First Deploy Gating)** — the harness is what makes DEV-first gating *meaningful*: today DEV smoke can be green while the LLM path is broken because the proxy is offline. With this harness, DEV smoke deterministically exercises both healthy AND degraded LLM paths every run.

### New backend modules / files

- **New test source set** in `sboot/`: `sboot/src/test-support/java/...` (Gradle `testFixtures` plugin OR a dedicated `test-support` source set — choose in plan.md). Goal: production code in `main` source set never imports the fakes; only test code (and other modules' tests via `testImplementation testFixtures(project(":sboot"))`) can.
- **New class** `FakeLlmClient implements LlmClient` — must implement the existing interface unchanged (no signature drift). Returns canned/erroring responses based on per-request behavior. Lives in the test-support source set.
- **New class** `FakeLlmBehaviorFilter implements jakarta.servlet.Filter` — reads `X-Test-Llm-Behavior` and `X-Test-Llm-Slow-Ms` headers, stores in a thread-local, cleared in `finally`. Registered ONLY when profile `e2e-fake-llm` is active. Lives in test-support.
- **New class** `FakeLlmGuardrail implements ApplicationListener<ApplicationEnvironmentPreparedEvent>` (or similar early-boot hook) — the gate-duplo. Refuses to start when profile combinations or property states are invalid (AC-2, AC-3). Lives in `main` source set so it runs even if test-support isn't on the classpath (defense in depth — if test-support somehow leaked to PROD, this still catches it).
- **Profile-conditional bean wiring** in `LlmClientAdapter.java` (or wherever `LlmClient` beans are declared today): `@Profile("!e2e-fake-llm")` on real client `@Bean` methods + `@Profile("e2e-fake-llm")` on `FakeLlmClient` `@Bean`. Conditional must be on the `@Bean` method, NOT the `@Configuration` class, to avoid accidentally disabling neighbor beans.
- **New properties file** `sboot/src/main/resources/application-e2e-fake-llm.yml` with `app.test.llm-fake.enabled: true`, default canned responses, default slow-ms value.
- **Actuator info contributor** updated to expose `llmMode: real | fake` (AC-1, US-8).

### New frontend

- **None.** The harness is backend-and-test-only. Frontend behavior is exercised THROUGH the harness; no frontend code change.

### New E2E

- **New spec** `e2e/src/tests/llm-failure-modes.spec.ts` (POM-light, runs against DEV with `e2e-fake-llm` profile active there). 5 tests, one per behavior, asserts the user-visible error/success state the frontend renders (toast text, refund banner, retry button visibility).
- **New helper** `e2e/src/utils/llmHarness.ts` — exports `withLlmBehavior(behavior, fn)` that wraps a Playwright request context to add the `X-Test-Llm-Behavior` header.
- **Existing** `e2e/src/tests/smoke.spec.ts` — adds 1 single test asserting the harness is wired (DEV `/actuator/info` returns `llmMode=fake`); guards against silent regression of the wiring itself.

### DB schema deltas

- **None.** Pure runtime / wiring change. No migration.

### i18n

- **None.** Backend-only feature; existing error messages from spec 038 (LLM Resilience Contracts) cover user-facing strings.

### Operational rollout (DEV vs PROD)

- DEV `src/others/docker/compose.yaml` adds `SPRING_PROFILES_ACTIVE=dev,e2e-fake-llm` AND `APP_TEST_LLM_FAKE_ENABLED=true`. Deliberate, gate-duplo satisfied.
- PROD `src/docker-compose.yml` is untouched (default profile `prod`, no fake env vars). Boot guardrail (AC-2, AC-3) catches any accidental misconfiguration before HTTP listener opens.
- DEV E2E smoke now ALWAYS exercises real fallback paths — no more silent green from a degraded `claude-proxy`.

### CI hooks

- New Gradle task / test tag `llm-resilience` that bundles all tests using the harness. Runs in the standard CI pipeline.
- Pre-tag-release check: if any spec uses the harness AND has been modified in the release diff, ensure `llm-resilience` tag passes (cannot ship a release that touched LLM code without exercising the harness).

## Out of scope (v1.0)

- BYOK-bad-credential testing (e.g. revoked OpenAI key, malformed Claude key) — has its own track tied to BYOK observability work; the harness will be extensible to support it later, but v1 ships only the 5 transport/payload behaviors.
- Real LLM-provider chaos testing (kill the live `claude-proxy`, observe behavior) — out; not deterministic, defeats the purpose.
- Modifying the existing `LlmClient` interface signature — strictly forbidden in this spec; if a behavior cannot be expressed within the existing interface, that's a signal for spec 038 to evolve the contract first.
- Migrating existing PROD observability (metrics, dashboards, alerts) to differentiate fake-LLM traffic — DEV-only concern; PROD never sees fake traffic.
- Frontend mock LLM toggle (a "Pretend LLM is down" button in the admin UI) — out; the harness is for tests, not for runtime customer-facing demos.
- Documenting the harness in user-facing docs — internal-only feature; covered in `.specify/memory/tech-context.md` updates as part of plan.md.
- BehaviorFilter for non-HTTP entry points (Spring `@Async`, scheduled jobs, MCP server entry points) — v1 covers only HTTP-request-scoped paths because that's where the v1.61.0 bug lived. Async paths land in v1.1 if a real bug demands it.

## Success metrics

- **Coverage migration**: ≥80% of contract-style tests today using ad-hoc `Mockito.mock(LlmClient.class)` migrated to `FakeLlmClient` within 1 wave after this ships. Counted by `git grep` before/after.
- **CI failure-mode coverage**: 5 of 5 behaviors (`ok`, `unavailable`, `timeout`, `garbage`, `slow`) exercised in CI on every push to main. Tracked by Gradle test report.
- **Time-to-first-test for new LLM endpoint**: < 30 minutes from "I added a new controller calling `LlmClient`" to "I have an integration test that asserts its degraded-mode behavior". Measured by wall-clock of the next 3 LLM endpoints we ship after this lands.
- **Regression prevention**: zero PROD 5xx incidents in the next 90 days that, in retrospect, would have been caught by exercising one of the 5 behaviors in CI. Measured against the v1.61.0 baseline (1 such incident in the prior 90d).
- **Boot-guardrail effectiveness**: 100% of attempted `prod + e2e-fake-llm` boots fail fast. Audited via a quarterly synthetic test that spins up a deliberately-misconfigured container and asserts non-zero exit.
- **DEV smoke health**: DEV `actuator/info` returns `llmMode=fake` 100% of the time post-rollout. Anything else means the harness wiring regressed silently.

## Dependencies

- **No spec-time dependencies** — the harness can be specced and built standalone.
- **Consumes**: existing `LlmClient` interface (must remain stable; this spec's plan.md will audit the interface for accidental coupling to a specific provider).
- **Consumed by**: spec 038 (LLM Resilience Contracts) — defines the canonical error-code contract that controllers must return for each behavior. Spec 038 will be the first big customer of this harness; without 038 the harness is plumbing-only. Sequencing: 037 ships first, 038 plans against it.

## Open questions for Fernando

1. **Test source-set strategy**: Gradle `testFixtures` plugin (modern, integrates cleanly across multi-module Gradle) vs a dedicated `test-support` source set in `sboot/` (more explicit, slightly more boilerplate). `testFixtures` is the more idiomatic 2026 choice; flagging in case there's a project-level reason to avoid it.
2. **ADR-006 authorship**: this spec is pre-ADR. The combination B+C decision (profile-substituted bean + per-request behavior header), the rejection of WireMock + chaos proxy-killing, and the gate-duplo guardrail design deserve an ADR before plan.md. Should I dispatch the `adr-writer` agent (or whatever the equivalent is) to author ADR-006 before plan.md is written, or fold the ADR rationale into plan.md?
3. **Slow-behavior default**: 1500ms feels right (visible spinner, doesn't blow CI runtime budget). But our LLM client timeout might be 30s — confirm the default. If LLM timeout is 30s, slow=1500ms exercises latency UX without timing out; slow=29500ms would exercise the *almost-timeout* edge case and might also be worth a fixture.
4. **MCP server entry point** (`mcp/`): the harness gates HTTP requests. The MCP server is a separate Node process that calls the backend via OAuth2 + REST — those calls ARE HTTP, so the harness covers them transparently. But if MCP grows its own LLM-calling code path in-process (it shouldn't per Principle 5, but worth confirming), this spec does NOT cover it.
5. **Naming**: `X-Test-Llm-Behavior` header name — propose this exact spelling? Alternatives: `X-IM-Test-Llm-Behavior` (namespaced to the product), `X-Llm-Behavior-Override` (more declarative). My pick: `X-Test-Llm-Behavior` — short, unambiguous, the `Test-` prefix flags intent and pairs naturally with the `Test-` prefix in any future test-only headers.

---

**Estimated scope**: ~10h (test-support source set wiring ~3h, FakeLlmClient + filter + guardrail ~3h, profile-conditional bean wiring + actuator contributor ~1h, e2e spec + smoke wiring ~2h, DEV compose update + first migration of 1 existing test as a worked example ~1h). Pure platform work, no UX, no migration.
