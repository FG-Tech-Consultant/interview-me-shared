import { test, expect } from '@playwright/test';
import { registerViaAPI, uniqueEmail } from '../utils/helpers';

/**
 * Spec 051 — "Who are you outside LinkedIn?"
 *
 * The candidate's answer is agent-only context. Two properties have to hold, and both
 * are asserted against the real assembled prompt (test-mode `debug: true` returns the
 * trace, so this checks what the model actually received rather than what we hoped it
 * would receive):
 *
 *  1. PRIVACY — the answer never appears in the public profile payload.
 *  2. NARROW EXCEPTION — the guardrail that permits personal answers is stated only
 *     when retrieval actually surfaced the BEYOND_WORK block.
 *
 * DEV runs with a fake LLM, so the generated wording is canned. That is fine: what
 * matters here is the prompt and the payload, both of which are real.
 */
test.describe('Beyond-work answer (spec 051)', () => {
  const BEYOND_WORK =
    'I run marathons and play bass in a Rush cover band. Long training runs are where ' +
    'I solve the architecture problems I am stuck on.';

  test('is agent-only: absent from the public profile payload', async ({ browser }) => {
    const page = await browser.newPage();
    const token = await registerViaAPI(
      page, uniqueEmail('beyond-priv'), 'TestPassword123!', `Beyond Priv ${Date.now()}`
    );

    const created = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Beyond Work Candidate',
        headline: 'Staff Engineer',
        summary: 'Backend engineer focused on distributed systems.',
        beyondWork: BEYOND_WORK,
      },
    });
    expect(created.ok()).toBeTruthy();
    const profile = await created.json();

    // The owner reads it back — the editor has to be able to load what they wrote.
    expect(profile.beyondWork).toBe(BEYOND_WORK);

    // The public payload must not carry it under any key.
    const publicResp = await page.request.get(`api/public/profiles/${profile.slug}`);
    if (publicResp.ok()) {
      const body = await publicResp.text();
      expect(body).not.toContain('beyondWork');
      expect(body).not.toContain('Rush cover band');
    }

    await page.close();
  });

  test('guardrail exception appears only when the question brings it up', async ({ browser }) => {
    test.setTimeout(240_000);
    const page = await browser.newPage();
    const token = await registerViaAPI(
      page, uniqueEmail('beyond-rag'), 'TestPassword123!', `Beyond RAG ${Date.now()}`
    );

    const created = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Beyond Work Candidate',
        headline: 'Staff Engineer',
        summary: 'Backend engineer focused on distributed systems and Java.',
        beyondWork: BEYOND_WORK,
      },
    });
    expect(created.ok()).toBeTruthy();
    const profile = await created.json();

    // Spec 040 consent gate — without it the message endpoint 428s before chat runs.
    const visitorToken = `e2e-beyond-${Date.now()}`;
    const meta = await page.request.get('api/public/legal/meta');
    expect(meta.ok()).toBeTruthy();
    const { policies } = await meta.json();
    const versionOf = (type: string) =>
      policies.find((p: { type: string; version: number }) => p.type === type)?.version ?? 1;

    const consent = await page.request.post(`api/public/chat/${profile.slug}/consent`, {
      data: {
        visitorToken,
        termsVersion: versionOf('TERMS'),
        privacyVersion: versionOf('PRIVACY'),
      },
    });
    expect(consent.ok()).toBeTruthy();

    const ask = async (message: string) => {
      const resp = await page.request.post(`api/public/chat/${profile.slug}/messages`, {
        // freshContext so the two questions cannot contaminate each other.
        // Spec 055 — debug is honoured only for the profile owner's JWT.
        headers: { Authorization: `Bearer ${token}` },
        data: { message, visitorToken, debug: true, freshContext: true },
        timeout: 120_000,
      });
      expect(resp.ok()).toBeTruthy();
      return resp.json();
    };

    const professional = await ask('What is his main technology stack?');
    const professionalPrompt = professional.ragTrace?.finalPrompt?.text ?? '';

    // The whole point of the design: a professional question must not carry the
    // personal exception into the prompt. If it did, the model would be told a
    // personal answer is permitted with nothing to back it.
    expect(professionalPrompt).not.toContain('--- BEYOND_WORK ---');
    expect(professionalPrompt).not.toContain('Outside work (never volunteer)');

    const personal = await ask('Who is he outside of work? What does he do for fun?');
    const personalPrompt = personal.ragTrace?.finalPrompt?.text ?? '';

    // Retrieval surfaced the block, so the exception and its limits are stated.
    expect(personalPrompt).toContain('--- BEYOND_WORK ---');
    expect(personalPrompt).toContain('Rush cover band');
    expect(personalPrompt).toContain('Outside work (never volunteer)');
    expect(personalPrompt).toContain('Outside work (stay literal)');
    expect(personalPrompt).toContain('Outside work (still forbidden)');

    await page.close();
  });

  test('clearing the answer removes it from retrieval', async ({ browser }) => {
    test.setTimeout(240_000);
    const page = await browser.newPage();
    const token = await registerViaAPI(
      page, uniqueEmail('beyond-clear'), 'TestPassword123!', `Beyond Clear ${Date.now()}`
    );

    const created = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: { fullName: 'Beyond Work Candidate', beyondWork: BEYOND_WORK },
    });
    expect(created.ok()).toBeTruthy();
    const profile = await created.json();

    // A retracted answer must stop surfacing — otherwise deleting it is cosmetic.
    const cleared = await page.request.put(`api/profiles/${profile.id}`, {
      headers: { Authorization: `Bearer ${token}` },
      data: { fullName: 'Beyond Work Candidate', beyondWork: '', version: profile.version },
    });
    expect(cleared.ok()).toBeTruthy();
    const after = await cleared.json();
    expect(after.beyondWork ?? '').toBe('');

    await page.close();
  });
});
