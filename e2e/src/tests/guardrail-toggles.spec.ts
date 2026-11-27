import { test, expect } from '@playwright/test';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';
import fernandoData from '../fixtures/fernando-gomes-test-data.json';

/**
 * Spec 045 — Test-Mode Guardrail Toggles (DEV).
 * Verifies that unchecking a guardrail in test mode omits its block from the
 * final system prompt (visible untruncated in the trace console), and that the
 * block is present when the guardrail is left enabled.
 */
const SCOPE_SENTENCE = /Only answer questions related to the candidate/i;
// v1.87.1 — end-of-prompt scope reinforcement (gated by scope + offTopic keys).
const FINAL_SCOPE_CHECK = /FINAL SCOPE CHECK/;
const QUESTION = 'What is this professional best known for?';

test.describe('Spec 045 — Guardrail toggles (DEV)', () => {
  test.setTimeout(600_000);

  let token = '';
  let slug = '';
  let visitorToken = '';

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('spec045');
    token = await registerViaAPI(page, email, 'TestPassword123x', `Spec045 ${Date.now()}`);
    const headers = { Authorization: `Bearer ${token}` };

    const { slug: _drop, ...profilePayload } = fernandoData.profile as Record<string, unknown>;
    const resp = await page.request.post('api/profiles', { headers, data: profilePayload, timeout: 120_000 });
    expect(resp.ok(), `profile create: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    slug = (await resp.json()).slug;

    const idResp = await page.request.post(`api/public/visitors/${slug}/identify`, {
      data: { name: 'Spec045 Recruiter', company: 'ACME', jobRole: 'Talent' }, timeout: 60_000,
    });
    visitorToken = (await idResp.json()).visitorToken;

    const meta = await (await page.request.get('api/public/legal/meta')).json();
    const ver = (t: string) => (meta.policies?.find((p: any) => p.type === t)?.version) ?? 1;
    await page.request.post(`api/public/chat/${slug}/consent`, {
      data: { visitorToken, termsVersion: ver('TERMS'), privacyVersion: ver('PRIVACY') },
    });

    await page.waitForTimeout(8000);
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    if (!token) return;
    const page = await browser.newPage();
    await deleteAccountViaAPI(page, token);
    await page.close();
  });

  async function open(page: any) {
    // Spec 055 — test mode is honoured only for the profile owner's JWT.
    await page.addInitScript(([s, vt, tk]: [string, string, string]) => {
      try {
        sessionStorage.setItem(`visitor_token_${s}`, vt);
        sessionStorage.setItem(`chat_consent_${s}`, '1');
        localStorage.setItem('token', tk);
      } catch { /* ignore */ }
    }, [slug, visitorToken, token]);
    await page.goto(`p/${slug}?test_mode=true`);
    await page.getByRole('button', { name: 'Start Chat' }).click();
    await expect(page.getByTestId('rag-strategy-select')).toBeVisible({ timeout: 10_000 });
  }

  async function ask(page: any): Promise<string> {
    const input = page.getByRole('textbox').last();
    await input.fill(QUESTION);
    await input.press('Enter');
    await expect(page.getByTestId('rag-trace-console').last()).toBeVisible({ timeout: 120_000 });
    // Expand the final-prompt accordion and read the complete prompt text.
    await page.getByTestId('rag-trace-section-finalprompt').last().click();
    const fp = page.getByTestId('rag-trace-final-prompt').last();
    await expect(fp).toBeVisible({ timeout: 10_000 });
    return (await fp.textContent()) ?? '';
  }

  test('scope guardrail ON (default): scope block present in final prompt', async ({ page }) => {
    await open(page);
    // guardrail checkbox visible + checked by default
    await expect(page.getByTestId('rag-guardrail-scope')).toBeVisible();
    const prompt = await ask(page);
    expect(prompt).toMatch(SCOPE_SENTENCE);
    // v1.87.1 — the end-of-prompt reinforcement ships with defaults ON.
    expect(prompt).toMatch(FINAL_SCOPE_CHECK);
  });

  test('scope guardrail OFF: scope block omitted from final prompt', async ({ page }) => {
    await open(page);
    // Uncheck "scope" (starts checked → one click disables it).
    await page.getByTestId('rag-guardrail-scope').click();
    const prompt = await ask(page);
    expect(prompt).not.toMatch(SCOPE_SENTENCE);
    // Final scope check is gated by the scope key too — must drop with it.
    expect(prompt).not.toMatch(FINAL_SCOPE_CHECK);
  });

  test('offTopic guardrail OFF: final scope check omitted from final prompt', async ({ page }) => {
    await open(page);
    await page.getByTestId('rag-guardrail-offTopic').click();
    const prompt = await ask(page);
    // Scope block itself stays (only offTopic was disabled)...
    expect(prompt).toMatch(SCOPE_SENTENCE);
    // ...but the reinforcement block requires BOTH scope and offTopic.
    expect(prompt).not.toMatch(FINAL_SCOPE_CHECK);
  });
});
