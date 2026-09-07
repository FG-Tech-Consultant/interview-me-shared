import { test, expect } from '@playwright/test';
import { isHarnessActive } from '../utils/llmHarness';

/**
 * Spec 038 / Phase 4 — contract tests for the LinkedIn analyzer endpoints
 * (annotated BUBBLE_503).
 *
 *  - `POST /api/v1/linkedin/analyze`
 *      (endpoint #10a; retryAfterSeconds=30)
 *  - `POST /api/v1/linkedin/analyses/{id}/sections/{sectionName}/suggestions`
 *      (endpoint #10b; retryAfterSeconds=30)
 *
 * Both are annotated BUBBLE_503 in `LinkedInController`, but exercising
 * the bubble contract from a contract-level Playwright test is currently
 * blocked:
 *
 *   `analyze`     — same async-dispatch problem as the export endpoints:
 *                   `LinkedInAnalysisService.processAnalysis(...)` is
 *                   `@Async`, so the controller returns 202 ACCEPTED long
 *                   before the LLM call lands and the per-request
 *                   `FakeLlmHolder` thread-local doesn't propagate across
 *                   the executor boundary. Also requires a real LinkedIn
 *                   PDF/ZIP/profile fixture.
 *
 *   `suggestions` — runs the LLM call synchronously, so the BUBBLE_503
 *                   contract IS exercisable in principle. BUT it requires
 *                   a pre-existing analysis row in `COMPLETED` status,
 *                   which can only be produced by running the async
 *                   pipeline above to completion against a real PDF
 *                   fixture. Seed cost is high enough to defer past
 *                   the parallel agent dispatch that produced this file.
 *
 * Follow-ups required to lift the fixmes:
 *   - propagate `FakeLlmHolder` across `@Async` (TaskDecorator), OR
 *   - mirror in JVM `sboot/test` source set with `FakeLlmTestHelper`,
 *   - stage a parseable LinkedIn PDF fixture under `e2e/fixtures/`.
 */
test.describe('LLM resilience contract — LinkedIn analyzer (BUBBLE_503)', () => {
  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping contract suite',
    );
  });

  test.fixme(
    'linkedin/analyze bubble 503 — async dispatch hides controller-level Retry-After',
    async () => {
      expect(true).toBeTruthy();
    },
  );

  test.fixme(
    'linkedin/analyses/{id}/sections/{name}/suggestions bubble 503 — needs completed-analysis seed',
    async () => {
      expect(true).toBeTruthy();
    },
  );
});
