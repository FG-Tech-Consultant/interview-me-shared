import { test, expect } from '@playwright/test';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';
import fernandoData from '../fixtures/fernando-gomes-test-data.json';

/**
 * Spec 043 — RAG Observability & Audit Console (DEV).
 * Verifies: (1) the test-mode console renders the full trace; (2) the default
 * chat shows no console; (3) the always-on audit accrues (stats count grows).
 */
const STRATEGY_LABEL: Record<string, string> = {
  DEFAULT: 'Default (production pipeline)',
  SIMPLE: 'Simple RAG (vector only)',
  ADVANCED_FULL: 'Full (multi-query + HyDE + graph)',
};
const QUESTION = 'What is this professional best known for?';

test.describe('Spec 043 — RAG Audit Console (DEV)', () => {
  test.setTimeout(600_000);

  let token = '';
  let slug = '';
  let visitorToken = '';

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('spec043');
    token = await registerViaAPI(page, email, 'TestPassword123x', `Spec043 ${Date.now()}`);
    const headers = { Authorization: `Bearer ${token}` };

    const { slug: _drop, ...profilePayload } = fernandoData.profile as Record<string, unknown>;
    const resp = await page.request.post('api/profiles', { headers, data: profilePayload, timeout: 120_000 });
    expect(resp.ok(), `profile create: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    slug = (await resp.json()).slug;
    expect(slug).toBeTruthy();

    const idResp = await page.request.post(`api/public/visitors/${slug}/identify`, {
      data: { name: 'Spec043 Recruiter', company: 'ACME', jobRole: 'Talent' }, timeout: 60_000,
    });
    expect(idResp.ok()).toBeTruthy();
    visitorToken = (await idResp.json()).visitorToken;

    const meta = await (await page.request.get('api/public/legal/meta')).json();
    const ver = (t: string) => (meta.policies?.find((p: any) => p.type === t)?.version) ?? 1;
    const consent = await page.request.post(`api/public/chat/${slug}/consent`, {
      data: { visitorToken, termsVersion: ver('TERMS'), privacyVersion: ver('PRIVACY') },
    });
    expect(consent.ok()).toBeTruthy();

    await page.waitForTimeout(8000); // embeddings settle
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    if (!token) return;
    const page = await browser.newPage();
    await deleteAccountViaAPI(page, token);
    await page.close();
  });

  async function seedAndOpen(page: any, testMode: boolean) {
    // Spec 055 — test mode is honoured only for the profile owner's JWT.
    await page.addInitScript(([s, vt, tk]: [string, string, string]) => {
      try {
        sessionStorage.setItem(`visitor_token_${s}`, vt);
        sessionStorage.setItem(`chat_consent_${s}`, '1');
        localStorage.setItem('token', tk);
      } catch { /* ignore */ }
    }, [slug, visitorToken, token]);
    await page.goto(testMode ? `p/${slug}?test_mode=true` : `p/${slug}`);
    await page.getByRole('button', { name: 'Start Chat' }).click();
  }

  test('test mode: console renders full trace with prompt, tokens, cost', async ({ page }) => {
    await seedAndOpen(page, true);
    const selector = page.getByTestId('rag-strategy-select');
    await expect(selector).toBeVisible({ timeout: 10_000 });
    // Spec 043 — clean-session checkbox present next to the selector.
    await expect(page.getByTestId('rag-fresh-context')).toBeVisible();
    await selector.click();
    await page.getByRole('option', { name: STRATEGY_LABEL.ADVANCED_FULL }).click();

    const input = page.getByRole('textbox').last();
    await input.fill(QUESTION);
    await input.press('Enter');

    const console_ = page.getByTestId('rag-trace-console').last();
    await expect(console_).toBeVisible({ timeout: 120_000 });
    await expect(page.getByTestId('rag-trace-section-finalprompt').last()).toBeVisible();
    await expect(page.getByTestId('rag-trace-tokens').last()).toBeVisible();
    await expect(page.getByTestId('rag-trace-cost').last()).toBeVisible();
    const costText = (await page.getByTestId('rag-trace-cost').last().textContent())?.trim() ?? '';
    console.log(`[cost] ${costText}`);
    expect(costText.toLowerCase()).toContain('cost');
  });

  test('default (no test_mode): no trace console', async ({ page }) => {
    await seedAndOpen(page, false);
    await expect(
      page.getByTestId('chat-panel-default-header').or(page.getByTestId('chat-panel-named-header'))
    ).toBeVisible({ timeout: 10_000 });
    const input = page.getByRole('textbox').last();
    await input.fill(QUESTION);
    await input.press('Enter');
    // Give the answer time to render, then assert no console was fetched/rendered.
    await page.waitForTimeout(8000);
    await expect(page.getByTestId('rag-trace-console')).toHaveCount(0);
    await expect(page.getByTestId('rag-strategy-select')).toHaveCount(0);
  });

  test('always-on audit: stats count grows after messages', async ({ page }) => {
    const headers = { Authorization: `Bearer ${token}` };
    const sum = async () => {
      const r = await page.request.get('api/chat/rag-audit/stats', { headers });
      expect(r.ok(), `stats: ${r.status()} ${await r.text()}`).toBeTruthy();
      const body = await r.json();
      return (body.perStrategy ?? []).reduce((acc: number, s: any) => acc + Number(s.count), 0);
    };
    // Poll: the earlier tests' messages are audited asynchronously.
    let count = 0;
    for (let i = 0; i < 15; i++) {
      count = await sum();
      if (count > 0) break;
      await page.waitForTimeout(2000);
    }
    console.log(`[audit] total rows for tenant = ${count}`);
    expect(count).toBeGreaterThan(0);
  });
});
