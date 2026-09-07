import { test, expect } from '@playwright/test';
import { registerCompanyAdminViaAPI } from '../utils/helpers';

/**
 * Contract test for POST /api/v1/jobs/suggest-salary.
 *
 * Same regression class as job-ai-generate-description: in v1.61.0 PROD
 * the endpoint returned 500 with SQLState 25006 because the controller
 * is annotated @Transactional(readOnly=true) and LlmRouterService tried
 * to INSERT a llm_usage_event row inside that tx after a successful
 * LLM round-trip. The fix in v1.61.1 (LlmUsageTrackingService with
 * REQUIRES_NEW propagation) covers every caller of LlmRouterService —
 * this test pins down the salary endpoint specifically so a future
 * refactor can't silently re-introduce the bug here.
 *
 * The endpoint has a built-in fallback path: when the LLM is offline
 * or returns garbage, SalarySuggestionService.suggest() returns a
 * SalarySuggestion with Source = FALLBACK and a 200. So unlike the
 * generate-description test, we don't skip on 502/503/504 — those
 * shouldn't even reach the client. We assert 200 and that the
 * response body has a recognized {@code source} value. A 500 here
 * means the readOnly-tx regression came back.
 */
test.describe('Job AI — suggest-salary endpoint contract', () => {
  test('POST /api/v1/jobs/suggest-salary returns 200 with LLM or FALLBACK source', async ({
    request,
  }) => {
    test.setTimeout(90_000);
    const admin = await registerCompanyAdminViaAPI(request, 'ai-salary');

    const response = await request.post('api/v1/jobs/suggest-salary', {
      headers: { Authorization: `Bearer ${admin.token}` },
      // LLM round-trip can take 15-25s through the platform proxy.
      timeout: 60_000,
      data: {
        roleFamily: 'BACKEND',
        seniority: 'SENIOR',
        countryIso2: 'BR',
        admin1Code: 'SP',
        workModel: 'REMOTE',
        currency: 'BRL',
      },
    });

    const status = response.status();
    expect(
      response.ok(),
      `suggest-salary returned ${status}: ${await response.text().catch(() => '<no body>')}`,
    ).toBeTruthy();

    const body = (await response.json()) as {
      currency: string | null;
      min: number | null;
      max: number | null;
      source: 'LLM' | 'FALLBACK' | 'INTERNAL_BENCHMARK';
      reasoning: string | null;
      fromCache: boolean;
    };

    // The service is allowed to fall back gracefully when the LLM is
    // unreachable or returns unparseable JSON — but it must NEVER
    // bubble up a 500 to the caller. Either path proves the readOnly
    // tx isolation is working.
    expect(['LLM', 'FALLBACK', 'INTERNAL_BENCHMARK']).toContain(body.source);

    if (body.source === 'LLM') {
      expect(body.min, 'LLM source must include numeric min').not.toBeNull();
      expect(body.max, 'LLM source must include numeric max').not.toBeNull();
      expect(body.currency, 'LLM source must include currency code').toBe('BRL');
    }
  });
});
