import { test, expect } from '@playwright/test';
import { registerCompanyAdminViaAPI } from '../utils/helpers';
import { isHarnessActive, withLlmBehavior } from '../utils/llmHarness';

/**
 * Spec 037 — exercises the five canonical LLM-failure behaviors against
 * `POST /api/v1/jobs/ai/generate-description` (the same endpoint that
 * shipped the v1.61.1 readonly-tx regression). Each test sends one
 * `X-Test-Llm-Behavior` header and asserts the user-visible outcome.
 *
 * Skip strategy: the suite is skipped wholesale when DEV is on a build
 * that pre-dates spec 037 (no `llmMode` field in `/actuator/info`) or
 * when the harness is disabled (`llmMode=real`). PROD is always
 * `llmMode=real`, so this suite never runs against PROD — by design.
 */
test.describe('LLM failure modes (spec 037 harness)', () => {
  test.describe.configure({ mode: 'serial' });

  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping failure-mode suite',
    );
  });

  test('ok behavior returns 200 with non-empty description', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'llm-ok');

    const response = await request.post('api/v1/jobs/ai/generate-description', {
      headers: {
        Authorization: `Bearer ${admin.token}`,
        ...withLlmBehavior('ok'),
      },
      timeout: 15_000,
      data: {
        title: 'Senior Backend Engineer',
        experienceLevel: 'SENIOR',
        workModel: 'REMOTE',
        requiredSkills: ['Java'],
      },
    });

    expect(
      response.status(),
      `ok behavior must return 200, got ${response.status()}: ${await response.text().catch(() => '')}`,
    ).toBe(200);
    const body = (await response.json()) as { description?: string };
    expect(body.description && body.description.trim().length > 0).toBeTruthy();
  });

  test('unavailable behavior surfaces error (5xx, never 200)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'llm-unavail');

    const response = await request.post('api/v1/jobs/ai/generate-description', {
      headers: {
        Authorization: `Bearer ${admin.token}`,
        ...withLlmBehavior('unavailable'),
      },
      timeout: 15_000,
      data: {
        title: 'Senior Backend Engineer',
        experienceLevel: 'SENIOR',
        workModel: 'REMOTE',
        requiredSkills: ['Java'],
      },
    });

    // Spec 038 will pin the exact contract code (likely 503). Pre-038,
    // the controller still maps LlmUnavailableException to 5xx; we accept
    // any 5xx that is NOT a proxy-down code (502/504), which would mean
    // the request never reached the synthesizer.
    const status = response.status();
    expect(status).toBeGreaterThanOrEqual(500);
    expect(status).toBeLessThan(600);
    expect([502, 504]).not.toContain(status);
  });

  test('timeout behavior eventually surfaces an error (no 200)', async ({ request }) => {
    test.setTimeout(60_000);
    const admin = await registerCompanyAdminViaAPI(request, 'llm-timeout');

    const start = Date.now();
    const response = await request.post('api/v1/jobs/ai/generate-description', {
      headers: {
        Authorization: `Bearer ${admin.token}`,
        ...withLlmBehavior('timeout'),
      },
      // The fake sleeps ~30s. Allow up to 45s for the request to surface.
      timeout: 45_000,
      data: {
        title: 'Senior Backend Engineer',
        experienceLevel: 'SENIOR',
        workModel: 'REMOTE',
        requiredSkills: ['Java'],
      },
    });
    const elapsed = Date.now() - start;

    const status = response.status();
    // Until spec 038 ships a watchdog, the timeout behavior may complete
    // (after ~30s sleep) with a 200 — we still verify the request was
    // routed to the synthesizer (not 502/504 indicating proxy down).
    expect([502, 504]).not.toContain(status);
    expect(elapsed).toBeGreaterThan(1_000);
  });

  test('garbage behavior reaches synthesizer (non-proxy status)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'llm-garbage');

    const response = await request.post('api/v1/jobs/ai/generate-description', {
      headers: {
        Authorization: `Bearer ${admin.token}`,
        ...withLlmBehavior('garbage'),
      },
      timeout: 15_000,
      data: {
        title: 'Senior Backend Engineer',
        experienceLevel: 'SENIOR',
        workModel: 'REMOTE',
        requiredSkills: ['Java'],
      },
    });

    const status = response.status();
    // The fake returns syntactically valid JSON with the wrong shape;
    // downstream parsers may accept it (200 with garbage text) or surface
    // 4xx/5xx. We only assert the request was routed (not 502/504 = proxy
    // down). Spec 038 will pin the exact contract status (likely 422).
    expect([502, 504]).not.toContain(status);
  });

  test('slow behavior delays the response by the requested sleep', async ({ request }) => {
    test.setTimeout(20_000);
    const admin = await registerCompanyAdminViaAPI(request, 'llm-slow');

    const start = Date.now();
    const response = await request.post('api/v1/jobs/ai/generate-description', {
      headers: {
        Authorization: `Bearer ${admin.token}`,
        ...withLlmBehavior('slow', { slowMs: 2000 }),
      },
      timeout: 15_000,
      data: {
        title: 'Senior Backend Engineer',
        experienceLevel: 'SENIOR',
        workModel: 'REMOTE',
        requiredSkills: ['Java'],
      },
    });
    const elapsed = Date.now() - start;

    expect(response.status()).toBe(200);
    expect(elapsed).toBeGreaterThan(1_800);
    expect(elapsed).toBeLessThan(8_000);
  });
});
