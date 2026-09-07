import { test, expect } from '@playwright/test';
import { registerCompanyAdminViaAPI } from '../../utils/helpers';

/**
 * Wave 25 (spec 017) — granted clients (linked apps & integrations) on the
 * Settings → Account tab. Verifies the empty-state renders for a freshly
 * registered user.
 *
 * The full PKCE happy-path test (oauth2-pkce.spec.ts) requires a registered
 * public client + browser PKCE flow; that lives in the same suite once the
 * admin UI surface for client_type=public is built (Wave 26+ — out of scope
 * for v1.43.0). For Wave 25 we ship the surface and verify it renders.
 */
test.describe('Settings — Linked apps & integrations', () => {
  test('shows empty state for a fresh tenant', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'granted-clients');

    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), admin.token);
    await page.goto('settings');
    await page.waitForLoadState('domcontentloaded');

    // Account tab is the default — verify empty state renders.
    const emptyState = page.getByTestId('granted-clients-empty-state');
    await expect(emptyState).toBeVisible({ timeout: 15_000 });
  });
});
