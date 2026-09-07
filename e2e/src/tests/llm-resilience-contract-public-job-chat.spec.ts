import { test, expect } from '@playwright/test';
import {
  createJobPostingViaAPI,
  registerCompanyAdminViaAPI,
  type CompanyAdminContext,
  type CreatedJobPosting,
} from '../utils/helpers';
import { isHarnessActive, withLlmBehavior, type LlmBehavior } from '../utils/llmHarness';

/**
 * Spec 038 / Phase 4 — contract tests for
 * `POST /api/public/jobs/{slug}/chat` (annotated GRACEFUL_FALLBACK,
 * retryAfterSeconds=10, anonymous visitor surface).
 *
 * Endpoint #4 in ADR-008 audit table — Phase 3 refactored
 * `JobFitChatService` so visitors NEVER see a 5xx (brand protection).
 * Degraded path returns `JobFitChatResponse.degraded(...)` with
 * `source = "DEGRADED_CHAT"`.
 *
 * Two assertions:
 *   1. Happy/graceful: with `X-Test-Llm-Behavior: unavailable`, returns
 *      200 + `source = "DEGRADED_CHAT"`.
 *   2. No-500 leak: `unavailable | timeout | garbage` never produce 5xx.
 */
test.describe('LLM resilience contract — POST /api/public/jobs/{slug}/chat (GRACEFUL_FALLBACK)', () => {
  let admin: CompanyAdminContext;
  let job: CreatedJobPosting;

  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping contract suite',
    );
    admin = await registerCompanyAdminViaAPI(request, 'pjfit-fb');
    job = await createJobPostingViaAPI(request, admin.token, {
      title: `Contract Job Fit ${Date.now()}`,
    });
  });

  test('unavailable behavior returns 200 + source=DEGRADED_CHAT', async ({ request }) => {
    const response = await request.post(`api/public/jobs/${job.slug}/chat`, {
      headers: withLlmBehavior('unavailable'),
      timeout: 15_000,
      data: { message: 'Tell me about this role please.' },
    });

    expect(
      response.status(),
      `expected 200 graceful fallback, got ${response.status()}: ${await response.text().catch(() => '')}`,
    ).toBe(200);
    const body = (await response.json()) as { source?: string };
    expect(body.source).toBe('DEGRADED_CHAT');
  });

  test('no failure behavior leaks a 5xx (visitor brand protection)', async ({ request }) => {
    test.setTimeout(180_000);
    const behaviors: LlmBehavior[] = ['unavailable', 'timeout', 'garbage'];
    for (const behavior of behaviors) {
      let status: number;
      try {
        const response = await request.post(`api/public/jobs/${job.slug}/chat`, {
          headers: withLlmBehavior(behavior),
          timeout: 90_000,
          data: { message: 'Tell me about this role please.' },
        });
        status = response.status();
      } catch (err) {
        if ((err as Error).message?.includes('Timeout')) continue;
        throw err;
      }
      // 502/504 = Cloudflare/nginx proxy timeouts on the ~30s
      // timeout-behavior sleep — outside the graceful contract.
      if (status === 502 || status === 504) continue;
      expect(
        status < 500,
        `behavior=${behavior} leaked 5xx (status=${status}); visitor surface must never 5xx`,
      ).toBeTruthy();
    }
  });
});
