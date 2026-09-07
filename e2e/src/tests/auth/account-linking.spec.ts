import { test, expect } from '@playwright/test';
import { loginViaAPI, setAuthAndNavigate, uniqueEmail } from '../../utils/helpers';
import { generateValidCpf } from '../../utils/cpf';

/**
 * Wave 26 (spec 018-google-oauth-signin) — Settings → Linked Identities.
 *
 * <p>Verifies the Settings panel renders the "Linked Identities" section and
 * shows the Link-Google button when no Google identity is attached. The
 * full link/unlink round-trip requires a real Google flow and lives in the
 * backend integration tests; this file covers the UI shape only.
 */
test.describe('Wave 26 — Linked Identities (Settings)', () => {
  test('Linked Identities section is visible with link CTA for fresh email/password user', async ({ page, request }) => {
    const email = uniqueEmail('w26-link');
    const password = 'TestPassword123!';
    const tenantName = `Tenant ${Date.now()}`;

    // Register a fresh email/password account; gracefully skip if backend is down.
    const registerResp = await request.post('api/auth/register', {
      data: { termsAccepted: true, email, password, tenantName, cpf: generateValidCpf() },
    });
    test.skip(!registerResp.ok(), 'Register endpoint not OK; skipping');

    const token = await loginViaAPI(page, email, password);
    await setAuthAndNavigate(page, token, 'settings');

    await expect(page.getByTestId('linked-identities-section')).toBeVisible();
    await expect(page.getByTestId('linked-identity-google')).toBeVisible();
    // Fresh user has no Google linked → Link button visible, not Unlink.
    await expect(page.getByTestId('link-google-button')).toBeVisible();
  });
});
