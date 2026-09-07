import { test, expect } from '@playwright/test';
import { registerCompanyAdminViaAPI } from '../utils/helpers';

/**
 * Contract test for POST /api/v1/jobs/ai/generate-description.
 *
 * Why this exists (v1.61.1): in PROD the endpoint was returning 500 with
 * SQLState 25006 ("cannot execute INSERT in a read-only transaction") —
 * the LLM call succeeded but persisting the llm_usage_event row inside
 * the controller's @Transactional(readOnly=true) tx poisoned the commit.
 * The wizard E2E (job-wizard-create.spec.ts) hides this by typing a
 * manual description into the review editor when the LLM round-trip
 * fails, so a 500 from the AI endpoint never failed the suite.
 *
 * This spec hits the endpoint directly and asserts:
 *   - status 200 (the bug surfaced as 500),
 *   - non-empty description in the response body.
 *
 * If the platform LLM proxy is genuinely offline (503/502/504), we
 * test.skip() with a clear cause — that's an environmental problem,
 * not a regression. Any 500 fails the test, which is exactly what we
 * want: the readOnly-tx regression returned a 500 in PROD.
 */
test.describe('Job AI — generate-description endpoint contract', () => {
  test('POST /api/v1/jobs/ai/generate-description returns 200 + non-empty body', async ({
    request,
  }) => {
    test.setTimeout(90_000);
    const admin = await registerCompanyAdminViaAPI(request, 'ai-genjob');

    const response = await request.post('api/v1/jobs/ai/generate-description', {
      headers: { Authorization: `Bearer ${admin.token}` },
      // LLM round-trip routinely takes 15-25s through the platform proxy.
      timeout: 60_000,
      data: {
        title: 'Senior Backend Engineer',
        experienceLevel: 'SENIOR',
        workModel: 'REMOTE',
        requiredSkills: ['Java', 'Spring Boot', 'PostgreSQL'],
        additionalContext: 'FinTech company, payments domain',
      },
    });

    const status = response.status();

    // LLM proxy is allowed to be offline in non-PROD — that's an env
    // condition, not a regression. Skip rather than fail.
    test.skip(
      status === 502 || status === 503 || status === 504,
      `LLM proxy unavailable (HTTP ${status}) — env issue, not a code bug`,
    );

    // Anything else non-2xx is a failure. Specifically, the v1.61.0 bug
    // returned 500 here while the LLM itself produced a valid description.
    expect(
      response.ok(),
      `generate-description returned ${status}: ${await response.text().catch(() => '<no body>')}`,
    ).toBeTruthy();

    const body = (await response.json()) as {
      description?: string;
      tokensUsed?: number;
      source?: string;
    };
    expect(
      body.description && body.description.trim().length > 0,
      'expected non-empty description in response body',
    ).toBeTruthy();
  });
});
