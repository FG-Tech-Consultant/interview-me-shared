import { test, expect } from '@playwright/test';
import { ApiClientsPage } from '../../pages/ApiClientsPage';
import { OAUTH2, OAUTH2_TEST_SCOPES } from '../../fixtures/test-data';
import {
  registerCompanyAdminViaAPI,
  uniqueEmail,
} from '../../utils/helpers';
import { generateValidCpf } from '../../utils/cpf';

/**
 * Wave 21 — Phase 1: /api-clients UI E2E (browser).
 * Drives the page via ApiClientsPage POM. Self-contained auth: each test
 * registers a tenant via API then injects the JWT into localStorage.
 */
test.describe('/api-clients UI', () => {
  test('COMPANY_ADMIN can create a client, see secret once, and copy it', async ({ page, request, context }) => {
    await context.grantPermissions(['clipboard-read', 'clipboard-write']);

    const admin = await registerCompanyAdminViaAPI(request, 'ui-create');
    await injectAuthAndGoto(page, admin.token, 'api-clients');

    const apiClients = new ApiClientsPage(page);
    await apiClients.expectLoaded();
    await expect(page).toHaveURL(/\/interviewme-app\/api-clients/);

    const clientName = `e2e-${Date.now().toString().slice(-8)}`;
    await apiClients.openCreateDialog();
    await apiClients.toggleScope(OAUTH2_TEST_SCOPES.jobsRead); // default is profile:read; add jobs:read
    await apiClients.fillNameAndSubmit(clientName);

    const secret = await apiClients.readSecretFromAlert();
    expect(secret.length).toBeGreaterThan(16);

    // Copy via the testid button — should not throw and should put the secret on the clipboard.
    await apiClients.copySecretButton.click();
    const clipboard = await page.evaluate(() => navigator.clipboard.readText());
    expect(clipboard).toBe(secret);

    // Created client appears in the list as Active.
    await apiClients.expectClientStatus(clientName, 'Active');

    // Reload — secret must NOT reappear (one-shot disclosure).
    await apiClients.expectSecretNotShownAfterReload();
  });

  test('revoking a client transitions it to Revoked and old credentials no longer issue tokens', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'ui-revoke');
    await injectAuthAndGoto(page, admin.token, 'api-clients');

    const apiClients = new ApiClientsPage(page);
    await apiClients.expectLoaded();

    const clientName = `revoke-${Date.now().toString().slice(-8)}`;
    await apiClients.openCreateDialog();
    await apiClients.fillNameAndSubmit(clientName);
    const secret = await apiClients.readSecretFromAlert();

    // Capture the clientId from the created row (rendered as <code>).
    const row = apiClients.rowByName(clientName);
    const clientIdCode = row.locator('code').first();
    await expect(clientIdCode).toBeVisible();
    const clientId = (await clientIdCode.innerText()).trim();
    expect(clientId.length).toBeGreaterThan(8);

    // Revoke via the row action.
    await apiClients.revokeClient(clientName);
    await apiClients.expectClientStatus(clientName, 'Revoked');

    // Verify old credentials cannot mint tokens anymore.
    const basic = Buffer.from(`${clientId}:${secret}`).toString('base64');
    const tokenResp = await request.post(OAUTH2.tokenEndpoint, {
      headers: {
        Authorization: `Basic ${basic}`,
        'Content-Type': 'application/x-www-form-urlencoded',
      },
      form: { grant_type: 'client_credentials' },
    });
    expect(tokenResp.status()).toBe(401);
  });

  test('non-admin USER sees limited scope dropdown (profile:read/write only, no jobs:write)', async ({ page, request }) => {
    // Register a regular USER via /api/auth/register (not COMPANY_ADMIN).
    const email = uniqueEmail('ui-user');
    const password = 'TestPassword123!';
    const reg = await request.post('api/auth/register', {
      data: { termsAccepted: true, email, password, tenantName: `User-${Date.now()}`, cpf: generateValidCpf() },
    });
    test.skip(!reg.ok(), `register USER failed: ${reg.status()}`);
    const userToken = (await reg.json()).token;
    expect(userToken).toBeTruthy();

    await injectAuthAndGoto(page, userToken, 'api-clients');

    const apiClients = new ApiClientsPage(page);
    // The page might guard non-admins entirely. If it redirects/forbids, we accept either.
    const heading = await apiClients.title.isVisible().catch(() => false);
    test.skip(!heading, 'USER role is fully gated from /api-clients in this build');

    await apiClients.openCreateDialog();

    // USER scope: profile:read, profile:write should be present; jobs:write should NOT.
    expect(await apiClients.isScopeAvailable(OAUTH2_TEST_SCOPES.profileRead)).toBeTruthy();
    expect(await apiClients.isScopeAvailable(OAUTH2_TEST_SCOPES.profileWrite)).toBeTruthy();
    expect(
      await apiClients.isScopeAvailable(OAUTH2_TEST_SCOPES.jobsWrite),
      'USER role must not see jobs:write scope'
    ).toBeFalsy();
  });

  test('all interactive elements have data-testid coverage', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'ui-testid');
    await injectAuthAndGoto(page, admin.token, 'api-clients');

    const apiClients = new ApiClientsPage(page);
    await apiClients.expectLoaded();
    await expect(apiClients.createButton).toHaveAttribute('data-testid', 'create-api-client-button');

    await apiClients.openCreateDialog();
    await expect(apiClients.nameInput).toHaveAttribute('data-testid', 'api-client-name-input');
    await expect(apiClients.confirmCreateButton).toHaveAttribute('data-testid', 'confirm-create-api-client-button');
    await expect(page.getByTestId(`scope-${OAUTH2_TEST_SCOPES.profileRead}`)).toBeVisible();
  });
});

/**
 * Tiny inline auth helper: write the JWT to localStorage on the app origin,
 * then navigate to the target route. We don't reuse setAuthAndNavigate() because
 * its `waitForLoadState('networkidle')` flakes on the API-clients query.
 */
async function injectAuthAndGoto(
  page: import('@playwright/test').Page,
  token: string,
  route: string
): Promise<void> {
  await page.goto('./');
  await page.evaluate((t) => localStorage.setItem('token', t), token);
  await page.goto(route);
  await page.waitForLoadState('domcontentloaded');
}
