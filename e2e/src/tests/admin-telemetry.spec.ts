import { test, expect } from '@playwright/test';
import {
  setAuthAndNavigate,
  registerViaAPI,
  uniqueEmail,
  deleteAccountViaAPI,
} from '@utils/helpers';
import { API, ADMIN_USER } from '@fixtures/test-data';
import { AdminTelemetryPage } from '@pages/AdminTelemetryPage';

/**
 * Spec 049 — LLM Telemetry & Cost Analytics (admin).
 *
 * Covers the contract, not the values: the numbers on this page depend on whatever
 * traffic the environment has seen, so the assertions pin the *shape* of the payload,
 * the presence of every panel, the estimate disclaimer, and the role gate.
 *
 * Mostly read-only. The one exception is the conversation-correlation test, which
 * creates a throwaway tenant + profile and drives two chat turns through the Spec 037
 * fake-LLM decorator (no provider tokens consumed), then deletes the account. DEV only
 * — never run this spec against PROD.
 */

const OVERVIEW = 'api/admin/telemetry/llm/overview';

test.describe('Spec 049 — admin LLM telemetry', () => {
  test.setTimeout(120_000);

  let adminToken = '';

  test.beforeAll(async ({ browser }) => {
    // The seeded admin credentials were removed from DEV/PROD during the 2026-08
    // security remediation, so an explicitly supplied token wins. Falling back to
    // the seed login keeps this spec working on environments that still have it.
    if (process.env.E2E_ADMIN_TOKEN) {
      adminToken = process.env.E2E_ADMIN_TOKEN;
      return;
    }
    const page = await browser.newPage();
    const resp = await page.request.post(API.auth.login, {
      data: {
        email: process.env.E2E_ADMIN_EMAIL ?? ADMIN_USER.email,
        password: process.env.E2E_ADMIN_PASSWORD ?? ADMIN_USER.password,
      },
    });
    if (resp.ok()) {
      adminToken = (await resp.json()).token;
    }
    await page.close();
  });

  test('overview API returns a well-formed telemetry payload', async ({ page }) => {
    test.skip(!adminToken, 'admin login failed — admin account may not exist on this env');

    const resp = await page.request.get(`${OVERVIEW}?days=30`, {
      headers: { Authorization: `Bearer ${adminToken}` },
    });
    expect(resp.ok(), `overview: ${resp.status()} ${await resp.text()}`).toBeTruthy();

    const body = await resp.json();

    // Effective scope must always be echoed so the UI can't mislabel the data.
    expect(['tenant', 'platform']).toContain(body.scope);
    expect(typeof body.platformScopeAvailable).toBe('boolean');
    expect(body.days).toBeGreaterThan(0);

    // Totals — present and numeric even on an empty period (zeros, never nulls).
    for (const key of [
      'events',
      'conversations',
      'inputTokens',
      'outputTokens',
      'totalTokens',
      'estCostUsd',
      'avgLatencyMs',
      'unpricedEvents',
    ]) {
      expect(typeof body.totals[key], `totals.${key}`).toBe('number');
    }

    // Per-conversation / per-question statistics — the reason this feature exists.
    for (const key of [
      'avgTokens',
      'medianTokens',
      'p95Tokens',
      'minTokens',
      'maxTokens',
      'avgCostUsd',
      'minCostUsd',
      'maxCostUsd',
      'avgQuestions',
      'avgTokensPerQuestion',
      'avgCostPerQuestion',
    ]) {
      expect(typeof body.conversations[key], `conversations.${key}`).toBe('number');
    }

    for (const key of ['byRequestKind', 'byModel', 'byProvider', 'bySource', 'daily', 'topConversations']) {
      expect(Array.isArray(body[key]), `${key} should be an array`).toBeTruthy();
    }

    // Input + output must reconcile with the reported total.
    expect(body.totals.inputTokens + body.totals.outputTokens).toBeLessThanOrEqual(
      body.totals.totalTokens + 1,
    );
  });

  test('period parameter is honoured and clamped', async ({ page }) => {
    test.skip(!adminToken, 'admin login failed — admin account may not exist on this env');
    const headers = { Authorization: `Bearer ${adminToken}` };

    const week = await (await page.request.get(`${OVERVIEW}?days=7`, { headers })).json();
    expect(week.days).toBeLessThanOrEqual(7);

    // A caller asking for a decade gets the configured ceiling, not a table scan.
    const huge = await (await page.request.get(`${OVERVIEW}?days=99999`, { headers })).json();
    expect(huge.days).toBeLessThanOrEqual(365);
  });

  test('dashboard renders KPIs, distribution and breakdown tables', async ({ page }) => {
    test.skip(!adminToken, 'admin login failed — admin account may not exist on this env');

    await setAuthAndNavigate(page, adminToken, 'admin/telemetry');
    const telemetry = new AdminTelemetryPage(page);

    await telemetry.expectPageLoaded();
    await telemetry.expectKpisVisible();
    await telemetry.expectBreakdownsVisible();

    // Every cost on this page is an estimate; saying so is part of the feature.
    await telemetry.expectEstimateDisclaimerVisible();
  });

  test('changing the period refetches without breaking the page', async ({ page }) => {
    test.skip(!adminToken, 'admin login failed — admin account may not exist on this env');

    await setAuthAndNavigate(page, adminToken, 'admin/telemetry');
    const telemetry = new AdminTelemetryPage(page);
    await telemetry.expectPageLoaded();

    await telemetry.selectPeriod(7);
    await telemetry.expectKpisVisible();

    await telemetry.selectPeriod(90);
    await telemetry.expectKpisVisible();
  });

  /**
   * The write path is what the whole feature rests on: without chat_session_id and
   * turn_index on every usage event, no per-interview or per-question figure can
   * exist. This drives a real 2-question conversation through the public chat and
   * then asserts the telemetry API sees it as ONE conversation with TWO questions.
   *
   * Uses the Spec 037 fake-LLM header so no provider tokens are consumed — the fake
   * path deliberately still goes through usageTrackingService.track().
   */
  test('a real conversation is attributed with session and turn index', async ({ page }) => {
    test.skip(!adminToken, 'admin login failed — admin account may not exist on this env');

    const fake = { 'X-Test-Llm-Behavior': 'OK' };
    const email = uniqueEmail('spec049-conv');
    const ownerToken = await registerViaAPI(page, email, 'TestPassword123x', `Spec049 ${Date.now()}`);
    test.skip(!ownerToken, 'register failed — DEV may be down');

    try {
      const profileResp = await page.request.post('api/profiles', {
        headers: { Authorization: `Bearer ${ownerToken}` },
        data: {
          fullName: 'Spec049 Telemetry',
          headline: 'Staff Engineer',
          summary: 'Profile used to verify LLM telemetry conversation correlation.',
        },
        timeout: 120_000,
      });
      test.skip(!profileResp.ok(), `profile create failed: ${profileResp.status()}`);
      const slug = (await profileResp.json()).slug;

      const idResp = await page.request.post(`api/public/visitors/${slug}/identify`, {
        data: { name: 'Spec049 Recruiter', company: 'E2E', jobRole: 'QA' },
        timeout: 60_000,
      });
      test.skip(!idResp.ok(), `visitor identify failed: ${idResp.status()}`);
      const visitorToken = (await idResp.json()).visitorToken;

      const meta = await (await page.request.get('api/public/legal/meta')).json();
      const ver = (type: string) =>
        meta.policies?.find((p: { type: string; version: number }) => p.type === type)?.version ?? 1;
      const consent = await page.request.post(`api/public/chat/${slug}/consent`, {
        data: { visitorToken, termsVersion: ver('TERMS'), privacyVersion: ver('PRIVACY') },
      });
      test.skip(!consent.ok(), `consent failed: ${consent.status()}`);

      // Two questions in ONE session — the numbers only make sense if the second
      // reuses the session token returned by the first.
      const first = await page.request.post(`api/public/chat/${slug}/messages`, {
        headers: fake,
        data: { message: 'What are you best known for?', visitorToken },
        timeout: 600_000,
      });
      expect(first.ok(), `chat turn 1: ${first.status()} ${await first.text()}`).toBeTruthy();
      const sessionToken = (await first.json()).sessionToken;
      expect(sessionToken).toBeTruthy();

      const second = await page.request.post(`api/public/chat/${slug}/messages`, {
        headers: fake,
        data: { message: 'And what would you like to do next?', sessionToken, visitorToken },
        timeout: 600_000,
      });
      expect(second.ok(), `chat turn 2: ${second.status()}`).toBeTruthy();

      // Platform scope: the conversation belongs to the freshly-created tenant,
      // not to the admin's own.
      const overview = await page.request.get(`${OVERVIEW}?days=1&scope=platform`, {
        headers: { Authorization: `Bearer ${adminToken}` },
      });
      expect(overview.ok()).toBeTruthy();
      const body = await overview.json();
      test.skip(
        body.scope !== 'platform',
        'admin is not on the platform tenant — cannot see another tenant\'s conversation',
      );

      expect(body.totals.conversations, 'the conversation must be counted').toBeGreaterThan(0);
      expect(body.conversations.avgQuestions, 'questions must be counted').toBeGreaterThan(0);
      expect(body.topConversations.length).toBeGreaterThan(0);

      const mine = body.topConversations.find(
        (c: { questions: number }) => c.questions >= 2,
      );
      expect(mine, 'a 2-question conversation must appear in the rollup').toBeTruthy();
      expect(mine.totalTokens).toBeGreaterThan(0);
      expect(mine.events).toBeGreaterThanOrEqual(2);

      // Drill-down must list per-turn events carrying the turn index.
      const detail = await page.request.get(
        `api/admin/telemetry/llm/conversations/${mine.sessionId}?scope=platform`,
        { headers: { Authorization: `Bearer ${adminToken}` } },
      );
      expect(detail.ok(), `detail: ${detail.status()}`).toBeTruthy();
      const detailBody = await detail.json();
      expect(detailBody.events.length).toBeGreaterThanOrEqual(2);
      expect(detailBody.events.some((e: { turnIndex: number | null }) => e.turnIndex === 1)).toBeTruthy();
      expect(detailBody.events.some((e: { turnIndex: number | null }) => e.turnIndex === 2)).toBeTruthy();
    } finally {
      await deleteAccountViaAPI(page, ownerToken);
    }
  });

  test('non-admin is refused by the API and bounced from the route', async ({ page }) => {
    const email = uniqueEmail('spec049-nonadmin');
    const token = await registerViaAPI(page, email, 'TestPassword123x', `Spec049 ${Date.now()}`);
    test.skip(!token, 'register failed — DEV may be down');

    const resp = await page.request.get(`${OVERVIEW}?days=7`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(resp.status(), 'non-admin must not read platform telemetry').toBe(403);

    await setAuthAndNavigate(page, token, 'admin/telemetry');
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);
    await expect(page.getByTestId('telemetry-page')).toHaveCount(0);
  });

  test('unauthenticated request is rejected', async ({ page }) => {
    const resp = await page.request.get(`${OVERVIEW}?days=7`);
    expect([401, 403]).toContain(resp.status());
  });
});
