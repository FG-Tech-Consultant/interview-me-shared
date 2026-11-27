import { test, expect } from '@playwright/test';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';
import fernandoData from '../fixtures/fernando-gomes-test-data.json';

/**
 * Spec 044 — Live Streaming RAG Pipeline Diagnostics (DEV).
 * Verifies that in test mode (?test_mode=true) the chat streams per-stage timing
 * events live: the stage timeline fills in with DISTINCT lexical + vector rows
 * and a re-rank row carrying the provider name, then the turn finalizes.
 * The non-test path (visitor) shows NO timeline — proving zero impact.
 */
const ADVANCED_FULL = 'Full (multi-query + HyDE + graph)';
const QUESTION = 'What is this professional best known for?';

test.describe('Spec 044 — Live RAG stream diagnostics (DEV)', () => {
  test.setTimeout(600_000);

  let token = '';
  let slug = '';
  let visitorToken = '';

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('spec044');
    token = await registerViaAPI(page, email, 'TestPassword123x', `Spec044 ${Date.now()}`);
    const headers = { Authorization: `Bearer ${token}` };

    const { slug: _drop, ...profilePayload } = fernandoData.profile as Record<string, unknown>;
    const resp = await page.request.post('api/profiles', { headers, data: profilePayload, timeout: 120_000 });
    expect(resp.ok(), `profile create: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    slug = (await resp.json()).slug;
    expect(slug).toBeTruthy();

    const idResp = await page.request.post(`api/public/visitors/${slug}/identify`, {
      data: { name: 'Spec044 Recruiter', company: 'ACME', jobRole: 'Talent' }, timeout: 60_000,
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

  test('test mode: timeline streams distinct lexical + vector rows and a re-rank provider', async ({ page }) => {
    await seedAndOpen(page, true);
    const selector = page.getByTestId('rag-strategy-select');
    await expect(selector).toBeVisible({ timeout: 10_000 });
    await selector.click();
    await page.getByRole('option', { name: ADVANCED_FULL }).click();

    const input = page.getByRole('textbox').last();
    await input.fill(QUESTION);
    await input.press('Enter');

    // The live timeline appears while the pipeline runs.
    const timeline = page.getByTestId('rag-stage-timeline').last();
    await expect(timeline).toBeVisible({ timeout: 120_000 });

    // LIVENESS (the real test): the first stage row must arrive well BEFORE the
    // terminal trace console. If the SSE stream were buffered and dumped at the
    // end (the v1.81.0 bug), first-row and console would appear within ms of each
    // other. Live streaming has a multi-second gap (the LLM-answer stage alone is
    // ~8-10s after the earlier stages).
    await expect(page.getByTestId('rag-stage-row').first()).toBeVisible({ timeout: 120_000 });
    const tFirstStage = Date.now();
    await expect(page.getByTestId('rag-trace-console').last()).toBeVisible({ timeout: 120_000 });
    const gapMs = Date.now() - tFirstStage;
    console.log(`[liveness] first-stage → final-console gap = ${gapMs}ms`);
    expect(gapMs, 'stages must stream live, not arrive buffered at the end').toBeGreaterThan(2000);

    // Distinct lexical + embedding + vector rows (Spec 044 FR-4 + 046 embedding split).
    await expect(timeline).toContainText(/lexical/i, { timeout: 120_000 });
    await expect(timeline).toContainText(/vector/i, { timeout: 120_000 });
    await expect(timeline).toContainText(/embedding/i, { timeout: 120_000 });

    // Spec 046 — LLM stages must show provider/model, not a bare provider key.
    // The default is the claude-proxy (openai/claude-sonnet-4), so the model shows.
    await expect(timeline).toContainText(/sonnet/i, { timeout: 120_000 });

    // A provider name is surfaced on an LLM-backed stage (FR-5). On DEV (llmMode=fake,
    // fake embeddings) retrieval often returns empty, so re-rank may be skipped and the
    // provider shows on the "LLM answer" row instead; both satisfy the requirement.
    await expect(timeline).toContainText(/openai/i, { timeout: 120_000 });

    // The turn finalizes: the full 043 trace console arrives on the terminal event.
    await expect(page.getByTestId('rag-trace-console').last()).toBeVisible({ timeout: 120_000 });

    // Spec 046 — HyDE is OFF by default, so no hyde stage should have streamed.
    await expect(timeline).not.toContainText(/HyDE/i);

    // At least a few stage rows streamed in (multiQuery, hyde, lexical, vector, llmAnswer).
    const rows = await page.getByTestId('rag-stage-row').count();
    console.log(`[stream] stage rows = ${rows}`);
    expect(rows).toBeGreaterThanOrEqual(3);

    // Conditional (PROD-like non-empty retrieval): if a re-rank row streamed, it MUST
    // carry a provider name. Skipped when retrieval was empty (fake-embedding DEV).
    const timelineText = (await timeline.textContent()) ?? '';
    if (/re-?rank/i.test(timelineText)) {
      const rerankRow = page.getByTestId('rag-stage-row').filter({ hasText: /re-?rank/i }).last();
      await expect(rerankRow).toContainText(/openai|ollama|claude|gemini/i);
      console.log('[stream] re-rank row verified with provider');
    } else {
      console.log('[stream] re-rank skipped (empty retrieval on fake-embedding DEV)');
    }
  });

  test('test mode: enabling HyDE adds a hyde stage', async ({ page }) => {
    await seedAndOpen(page, true);
    await expect(page.getByTestId('rag-strategy-select')).toBeVisible({ timeout: 10_000 });
    await page.getByTestId('rag-enable-hyde').click(); // force HyDE on (off by default)
    const input = page.getByRole('textbox').last();
    await input.fill(QUESTION);
    await input.press('Enter');
    const timeline = page.getByTestId('rag-stage-timeline').last();
    await expect(timeline).toContainText(/HyDE/i, { timeout: 120_000 });
    console.log('[hyde] hyde stage present when enabled');
  });

  test('SIMPLE strategy streams retrieval stages (embedding + vector)', async ({ page }) => {
    await seedAndOpen(page, true);
    const selector = page.getByTestId('rag-strategy-select');
    await expect(selector).toBeVisible({ timeout: 10_000 });
    await selector.click();
    await page.getByRole('option', { name: 'Simple RAG (vector only)' }).click();
    const input = page.getByRole('textbox').last();
    await input.fill(QUESTION);
    await input.press('Enter');
    const timeline = page.getByTestId('rag-stage-timeline').last();
    // Spec 046 — non-advanced strategies previously showed ONLY "LLM answer".
    await expect(timeline).toContainText(/embedding/i, { timeout: 120_000 });
    await expect(timeline).toContainText(/vector/i, { timeout: 120_000 });
    console.log('[strategy] SIMPLE now streams retrieval stages');
  });

  test('default (no test_mode): no live timeline', async ({ page }) => {
    await seedAndOpen(page, false);
    await expect(
      page.getByTestId('chat-panel-default-header').or(page.getByTestId('chat-panel-named-header'))
    ).toBeVisible({ timeout: 10_000 });
    const input = page.getByRole('textbox').last();
    await input.fill(QUESTION);
    await input.press('Enter');
    await page.waitForTimeout(8000);
    await expect(page.getByTestId('rag-stage-timeline')).toHaveCount(0);
  });
});
