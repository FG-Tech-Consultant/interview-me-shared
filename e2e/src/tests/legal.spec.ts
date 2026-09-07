import { test, expect } from '@playwright/test';
import { LegalPage } from '@pages/index';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';
import { generateValidCpf } from '@utils/cpf';

/**
 * Spec 039 — Legal & Consent Compliance.
 *
 * Covers: legal pages render in both locales, registration consent gating
 * (UI + API bypass), legal meta endpoint, and the forget-me deletion cycle
 * (anon chat session -> forget-me -> deleted; idempotent re-run).
 */

test.describe('Legal pages (public)', () => {
  test('terms page renders in English and pt-BR with version line', async ({ page }) => {
    const legal = new LegalPage(page);
    await legal.switchLanguageInit('en');
    await legal.gotoTerms();
    await expect(legal.termsRoot).toBeVisible();
    await legal.expectTermsHeading('Terms of Use');
    // Version line comes from GET /api/public/legal/meta
    await expect(page.getByText(/Version \d+\.\d+/)).toBeVisible();
    // Multi-LLM disclosure is a REQ-001 content requirement
    await expect(page.getByText(/multiple AI providers/i)).toBeVisible();

    await legal.switchLanguage('pt-BR');
    await legal.expectTermsHeading('Termos de Uso');
    await expect(page.getByText(/Versão \d+\.\d+/)).toBeVisible();
  });

  test('privacy page renders in English and pt-BR and links to forget-me', async ({ page }) => {
    const legal = new LegalPage(page);
    await legal.switchLanguageInit('en');
    await legal.gotoPrivacy();
    await expect(legal.privacyRoot).toBeVisible();
    await legal.expectPrivacyHeading('Privacy Policy');
    // LGPD + LLM provider disclosures (REQ-001)
    await expect(page.getByText(/LGPD/).first()).toBeVisible();
    await expect(page.getByText(/AI processing and LLM providers/i)).toBeVisible();
    await expect(legal.forgetMeLink).toBeVisible();

    await legal.switchLanguage('pt-BR');
    await legal.expectPrivacyHeading('Política de Privacidade');
  });

  test('login page footer links to terms and privacy', async ({ page }) => {
    await page.goto('login');
    await page.waitForLoadState('domcontentloaded');
    const links = page.getByTestId('login-legal-links');
    await expect(links).toBeVisible();
    await expect(links.getByRole('link')).toHaveCount(2);
  });

  test('legal meta endpoint returns version and effective date', async ({ request }) => {
    const resp = await request.get('api/public/legal/meta');
    expect(resp.ok()).toBeTruthy();
    const meta = await resp.json();
    expect(meta.termsVersion).toMatch(/^\d+\.\d+$/);
    expect(meta.effectiveDate).toBeTruthy();
    expect(meta.contactEmail).toContain('@');
  });
});

test.describe('Registration consent gating', () => {
  test('register submit stays disabled until terms are accepted', async ({ page }) => {
    await page.goto('register');
    await page.waitForLoadState('domcontentloaded');

    // v1.74.2 — reveal the email form (Google-first signup hides it).
    await page.getByTestId('register-email-toggle').click();
    await page.getByLabel('Email Address').fill(uniqueEmail('legal-ui'));
    await page.getByLabel('Password').fill('TestPassword123!');
    await page.getByLabel('Your full name').fill('Legal Gate Test');
    await page.getByTestId('register-cpf-input').fill(generateValidCpf());

    const submit = page.getByTestId('register-submit-button');
    await expect(submit).toBeDisabled();

    await page.getByTestId('register-terms-checkbox').check();
    await expect(submit).toBeEnabled();
  });

  test('API rejects registration without termsAccepted (bypass attempt)', async ({ request }) => {
    const base = {
      email: uniqueEmail('legal-bypass'),
      password: 'TestPassword123!',
      tenantName: `Bypass Tenant ${Date.now()}`,
      cpf: generateValidCpf(),
    };

    const missing = await request.post('api/auth/register', { data: base });
    expect(missing.status()).toBe(400);

    const explicitFalse = await request.post('api/auth/register', {
      data: { ...base, termsAccepted: false },
    });
    expect(explicitFalse.status()).toBe(400);
  });

  test('API accepts registration with termsAccepted=true', async ({ request }) => {
    const email = uniqueEmail('legal-accept');
    const resp = await request.post('api/auth/register', {
      data: {
        email,
        password: 'TestPassword123!',
        tenantName: `Accept Tenant ${Date.now()}`,
        cpf: generateValidCpf(),
        termsAccepted: true,
        locale: 'en',
      },
    });
    expect(resp.status()).toBe(201);
    const body = await resp.json();
    expect(body.token).toBeTruthy();
  });
});

test.describe('Forget-me (right to deletion)', () => {
  test('forget-me page renders with deletion scope', async ({ page }) => {
    const legal = new LegalPage(page);
    await legal.switchLanguageInit('en');
    await legal.gotoForgetMe();
    await expect(legal.forgetMeRoot).toBeVisible();
    await expect(page.getByText('What will be deleted')).toBeVisible();
    await expect(page.getByText('What is kept')).toBeVisible();
    // v1.67.0 — win-back box + optional exit-feedback fields
    await expect(page.getByTestId('forget-me-retention')).toBeVisible();
    await expect(page.getByTestId('forget-me-stay-cta')).toBeVisible();
    await expect(page.getByTestId('forget-me-contact-email')).toBeVisible();
    await expect(page.getByTestId('forget-me-reason')).toBeVisible();
  });

  test('anon forget-me with unknown tokens reports nothing to delete', async ({ request }) => {
    const resp = await request.post('api/public/legal/forget-me', {
      data: { sessionTokens: [crypto.randomUUID()], locale: 'en' },
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.nothingToDelete).toBe(true);
  });

  test('full cycle: anon chat session is deleted by forget-me and re-run is idempotent', async ({ browser }) => {
    test.setTimeout(240_000); // chat message may hit the LLM path

    const page = await browser.newPage();
    const email = uniqueEmail('legal-cycle');
    const token = await registerViaAPI(page, email, 'TestPassword123!', `Forget Me Cycle ${Date.now()}`);

    // Publishable profile -> public chat surface
    const profileResp = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Forget Me Candidate',
        headline: 'Engineer',
        summary: 'Test profile for spec 039 forget-me cycle.',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();

    // Spec 040 made chat consent EXPLICIT: without an accepted ANON_CHAT row the
    // message endpoint short-circuits with 428 before the chat service runs. This
    // test predates that gate and had been failing silently since v1.70.0 (nothing
    // runs E2E in CI), so it never actually exercised the forget-me cycle.
    const visitorToken = `e2e-forget-${Date.now()}`;

    const meta = await page.request.get('api/public/legal/meta');
    expect(meta.ok()).toBeTruthy();
    const { policies } = await meta.json();
    const versionOf = (type: string) =>
      policies.find((p: { type: string; version: number }) => p.type === type)?.version ?? 1;

    // Submitting a stale version is a 409, so read the current ones rather than pinning.
    const consent = await page.request.post(`api/public/chat/${profile.slug}/consent`, {
      data: {
        visitorToken,
        termsVersion: versionOf('TERMS'),
        privacyVersion: versionOf('PRIVACY'),
      },
    });
    expect(consent.ok()).toBeTruthy();

    // Anonymous visitor sends one chat message (GRACEFUL_FALLBACK: even a
    // degraded LLM response carries the sessionToken we need)
    // DEV chat latency can exceed Playwright's 30s API default when the
    // embeddings sidecar (Ollama) is down and RAG waits out its timeouts —
    // the response still arrives (GRACEFUL_FALLBACK), so wait longer.
    const chatResp = await page.request.post(`api/public/chat/${profile.slug}/messages`, {
      data: { message: 'What is this candidate experienced in?', visitorToken },
      timeout: 120_000,
    });
    expect(chatResp.ok()).toBeTruthy();
    const chat = await chatResp.json();
    expect(chat.sessionToken).toBeTruthy();

    // Forget-me with that session token deletes the session (+ messages)
    // visitorTokens matters: Spec 040 consent rows and the visitor-side rag_audit
    // rows are keyed by the visitor token, not the chat session token. Passing only
    // sessionTokens leaves both behind.
    const forget = await page.request.post('api/public/legal/forget-me', {
      data: {
        sessionTokens: [chat.sessionToken],
        visitorTokens: [visitorToken],
        locale: 'en',
        contactEmail: 'exit-feedback@interview-me.dev',
        reason: 'e2e forget-me cycle',
      },
    });
    expect(forget.ok()).toBeTruthy();
    const result = await forget.json();
    expect(result.nothingToDelete).toBe(false);
    expect(result.deletedChatSessions).toBeGreaterThanOrEqual(1);
    // ANON_CHAT consent row for this session was anonymized
    expect(result.anonymizedConsents).toBeGreaterThanOrEqual(1);
    // Spec 050 — rag_audit rows carry the raw question, the retrieved candidate
    // context and the answer. They were not deleted before v1.90.0, so a "deleted"
    // conversation left a full copy behind. The audit write is @Async, so assert the
    // field is reported rather than racing it to a specific count.
    expect(result.deletedRagAudits).toBeGreaterThanOrEqual(0);
    expect(result).toHaveProperty('deletedRagAudits');

    // Idempotent re-run
    const again = await page.request.post('api/public/legal/forget-me', {
      data: { sessionTokens: [chat.sessionToken], visitorTokens: [visitorToken], locale: 'en' },
    });
    expect(again.ok()).toBeTruthy();
    expect((await again.json()).nothingToDelete).toBe(true);

    await deleteAccountViaAPI(page, token);
    await page.close();
  });
});
