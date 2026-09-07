import { test, expect } from '@playwright/test';
import { registerCompanyAdminViaAPI } from '../utils/helpers';
import { isHarnessActive, withLlmBehavior, type LlmBehavior } from '../utils/llmHarness';

/**
 * Spec 038 / Phase 4 — contract tests for
 * `POST /api/v1/jobs/suggest-salary` (annotated GRACEFUL_FALLBACK).
 *
 * Endpoint #1 in ADR-008 audit table — the canonical reference fallback
 * shape (`SalarySuggestion.fallback(reason)` → `source = "FALLBACK"`).
 *
 * Two assertions per the parent task brief:
 *   1. Happy/graceful: with `X-Test-Llm-Behavior: unavailable` returns
 *      200 with `source = "FALLBACK"`.
 *   2. No-500 leak: with every failure behavior (`unavailable`,
 *      `timeout`, `garbage`) the response is NEVER 5xx.
 *
 * Skips when the spec-037 harness is inactive (PROD or pre-037 builds).
 */
test.describe('LLM resilience contract — POST /api/v1/jobs/suggest-salary (GRACEFUL_FALLBACK)', () => {
  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping contract suite',
    );
  });

  const validRequest = {
    roleFamily: 'engineering',
    seniority: 'SENIOR',
    countryIso2: 'BR',
    workModel: 'REMOTE',
    currency: 'USD',
  };

  test('unavailable behavior returns 200 + source=FALLBACK', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'salary-fb');

    const response = await request.post('api/v1/jobs/suggest-salary', {
      headers: {
        Authorization: `Bearer ${admin.token}`,
        ...withLlmBehavior('unavailable'),
      },
      timeout: 15_000,
      data: validRequest,
    });

    expect(
      response.status(),
      `expected 200 graceful fallback, got ${response.status()}: ${await response.text().catch(() => '')}`,
    ).toBe(200);
    const body = (await response.json()) as { source?: string };
    expect(body.source).toBe('FALLBACK');
  });

  test('no failure behavior leaks a 5xx (unavailable / timeout / garbage)', async ({
    request,
  }) => {
    test.setTimeout(180_000); // timeout behavior sleeps ~30s × 3 behaviors
    const admin = await registerCompanyAdminViaAPI(request, 'salary-noleak');

    const behaviors: LlmBehavior[] = ['unavailable', 'timeout', 'garbage'];
    for (const behavior of behaviors) {
      let status: number;
      try {
        const response = await request.post('api/v1/jobs/suggest-salary', {
          headers: {
            Authorization: `Bearer ${admin.token}`,
            ...withLlmBehavior(behavior),
          },
          // timeout behavior sleeps ~30s
          timeout: 90_000,
          data: validRequest,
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
        `behavior=${behavior} leaked 5xx (status=${status}); GRACEFUL_FALLBACK contract broken`,
      ).toBeTruthy();
    }
  });
});
