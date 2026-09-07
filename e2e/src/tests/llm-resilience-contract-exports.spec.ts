import { test, expect } from '@playwright/test';
import { isHarnessActive } from '../utils/llmHarness';

/**
 * Spec 038 / Phase 4 — contract tests for the export endpoints
 * (annotated BUBBLE_503, retryAfterSeconds=60).
 *
 *  - `POST /api/exports/resume`           (endpoint #7)
 *  - `POST /api/exports/cover-letter`     (endpoint #8)
 *  - `POST /api/exports/background-deck`  (endpoint #9)
 *
 * These endpoints are annotated BUBBLE_503 in the controller, but the
 * actual LLM call is dispatched to an `@Async("exportTaskExecutor")`
 * job inside `ExportJobService.processExport(Long)`. The controller
 * returns HTTP 202 ACCEPTED synchronously — long BEFORE the async job
 * touches the LLM — which means an `X-Test-Llm-Behavior: unavailable`
 * header on the request can't be observed by the controller-side
 * `GlobalExceptionHandler` and therefore can't surface a 503 + Retry-After.
 *
 * The async path also doesn't carry the per-request thread-local that
 * the spec-037 fake harness uses to select a behavior, so injecting a
 * synthetic LLM failure into the background job from a Playwright HTTP
 * test is not currently possible.
 *
 * We deliberately ship this file with a `test.fixme(...)` per endpoint
 * so the suite is greppable and the gap is documented next to the
 * three sibling specs that DO exercise their bubble contract
 * (linkedin-post-draft, linkedin-analyze, linkedin-suggestions).
 *
 * Follow-ups required to lift the fixme:
 *   - propagate the `FakeLlmHolder` thread-local across the
 *     `@Async` boundary (see spec-037 plan §2 — `TaskDecorator`
 *     pattern), OR
 *   - add an integration-test mirror in the JVM `sboot/test` source
 *     set that drives `ExportJobService.processExport(...)` directly
 *     with `FakeLlmTestHelper.withBehavior(...)`.
 *
 * Either path is a Phase-4 follow-up, NOT in scope of the parallel
 * agent dispatch that produced this file.
 */
test.describe('LLM resilience contract — export endpoints (BUBBLE_503)', () => {
  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping contract suite',
    );
  });

  test.fixme(
    'exports/resume bubble 503 — async dispatch hides controller-level Retry-After',
    async () => {
      // see file-level docstring; needs TaskDecorator propagation or JVM-side mirror.
      expect(true).toBeTruthy();
    },
  );

  test.fixme(
    'exports/cover-letter bubble 503 — async dispatch hides controller-level Retry-After',
    async () => {
      expect(true).toBeTruthy();
    },
  );

  test.fixme(
    'exports/background-deck bubble 503 — async dispatch hides controller-level Retry-After',
    async () => {
      expect(true).toBeTruthy();
    },
  );
});
