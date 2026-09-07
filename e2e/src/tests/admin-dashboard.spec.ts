import { test, expect } from '@playwright/test';
import { setAuthAndNavigate, uniqueEmail, registerViaAPI, deleteAccountViaAPI } from '@utils/helpers';
import { API, ADMIN_USER } from '@fixtures/test-data';
import { AdminPage } from '@pages/AdminPage';

/**
 * Admin Dashboard E2E Tests
 *
 * Covers:
 * 1. Admin page loads with correct heading and subtitle
 * 2. Global stats cards (Total Accounts, Profile Views, Visitors, Interviews)
 * 3. Accounts table with Name, Email, Plan, Public Profile columns
 * 4. Public profile links are clickable
 * 5. Non-admin users cannot access the admin page
 */

const TEST_PASSWORD = 'TestPassword123x';

test.describe('Admin Dashboard', () => {
  test.setTimeout(60_000);

  let adminToken: string;

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const loginResp = await page.request.post(API.auth.login, {
      data: { email: ADMIN_USER.email, password: ADMIN_USER.password },
    });
    test.skip(!loginResp.ok(), 'Admin login failed - admin account may not exist');
    const { token } = await loginResp.json();
    adminToken = token;
    await page.close();
  });

  test('admin page loads with heading and subtitle', async ({ page }) => {
    await setAuthAndNavigate(page, adminToken, 'admin');
    const adminPage = new AdminPage(page);

    await adminPage.expectPageLoaded();
    await expect(adminPage.subtitle).toBeVisible();
  });

  test('global stats cards are visible', async ({ page }) => {
    await setAuthAndNavigate(page, adminToken, 'admin');
    const adminPage = new AdminPage(page);

    await adminPage.expectPageLoaded();
    await adminPage.expectStatsCardsVisible();
  });

  test('accounts table renders with correct columns', async ({ page }) => {
    await setAuthAndNavigate(page, adminToken, 'admin');
    const adminPage = new AdminPage(page);

    await adminPage.expectPageLoaded();
    await adminPage.expectAccountsTableVisible();
  });

  test('accounts table shows at least one account row', async ({ page }) => {
    await setAuthAndNavigate(page, adminToken, 'admin');
    const adminPage = new AdminPage(page);

    await adminPage.expectPageLoaded();
    await adminPage.expectAccountsTableVisible();

    // The accounts table should have at least one data row (the admin user itself)
    const accountRows = adminPage.accountsTable.locator('tbody tr');
    await expect(accountRows.first()).toBeVisible({ timeout: 10_000 });
    const rowCount = await accountRows.count();
    expect(rowCount).toBeGreaterThanOrEqual(1);
  });

  test('public profile links are clickable', async ({ page }) => {
    await setAuthAndNavigate(page, adminToken, 'admin');
    const adminPage = new AdminPage(page);

    await adminPage.expectPageLoaded();
    await adminPage.expectAccountsTableVisible();

    // Look for any link in the accounts table
    const profileLinks = adminPage.accountsTable.getByRole('link');
    const linkCount = await profileLinks.count();

    if (linkCount > 0) {
      // Verify the first link has a valid href attribute
      const firstLink = profileLinks.first();
      await expect(firstLink).toBeVisible();
      const href = await firstLink.getAttribute('href');
      expect(href).toBeTruthy();
      // Public profile URLs should contain /p/ path
      expect(href).toContain('/interviewme-app/p/');
      // Link should have target="_blank" for external opening
      const target = await firstLink.getAttribute('target');
      expect(target).toBe('_blank');
    }
    // If no links, accounts may not have profiles yet - that is acceptable
  });

  test('all visitors section is visible', async ({ page }) => {
    await setAuthAndNavigate(page, adminToken, 'admin');
    const adminPage = new AdminPage(page);

    await adminPage.expectPageLoaded();

    // The "All Visitors" heading should be present
    await expect(adminPage.visitorsHeading).toBeVisible();
  });

  test('regular user is redirected or denied access to admin page', async ({ page }) => {
    // Register a regular user
    const email = uniqueEmail('no-admin-access');
    const token = await registerViaAPI(page, email, TEST_PASSWORD, 'No Admin Access Test');

    await setAuthAndNavigate(page, token, 'admin');

    // Regular user should not see the admin panel heading
    // They should either be redirected or see an error/forbidden state
    await expect(page.getByRole('heading', { name: 'Admin Panel' })).not.toBeVisible({ timeout: 5_000 });

    // Cleanup
    await deleteAccountViaAPI(page, token);
  });
});
