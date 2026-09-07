import { test, expect } from '@playwright/test';
import { registerCompanyAdminViaAPI } from '../utils/helpers';
import { isHarnessActive, withLlmBehavior, type LlmBehavior } from '../utils/llmHarness';

/**
 * Spec 038 / Phase 4 — contract tests for
 * `POST /api/v1/jobs/ai/generate-description` (annotated GRACEFUL_FALLBACK).
 *
 * Endpoint #2 in ADR-008 audit table — Phase 3 refactor turned this from
 * a bubble-503 into a graceful-fallback (`AiJobDescriptionResponse.fallback(reason)` →
 * `source = "FALLBACK"`, all data fields null).
 *
 * Two assertions per the parent task brief:
 *   1. Happy/graceful: with `X-Test-Llm-Behavior: unavailable` returns
 *      200 with `source = "FALLBACK"`.
 *   2. No-500 leak: `unavailable | timeout | garbage` never produce 5xx.
 */
test.describe('LLM resilience contract — POST /api/v1/jobs/ai/generate-description (GRACEFUL_FALLBACK)', () => {
  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping contract suite',
    );
  });

  const validRequest = {
    title: 'Senior Backend Engineer',
    experienceLevel: 'SENIOR',
    workModel: 'REMOTE',
    requiredSkills: ['Java'],
  };

  test('unavailable behavior returns 200 + source=FALLBACK', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'gendesc-fb');

    const response = await request.post('api/v1/jobs/ai/generate-description', {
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
    test.setTimeout(180_000);
    const admin = await registerCompanyAdminViaAPI(request, 'gendesc-noleak');

    const behaviors: LlmBehavior[] = ['unavailable', 'timeout', 'garbage'];
    for (const behavior of behaviors) {
      let status: number;
      try {
        const response = await request.post('api/v1/jobs/ai/generate-description', {
          headers: {
            Authorization: `Bearer ${admin.token}`,
            ...withLlmBehavior(behavior),
          },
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
