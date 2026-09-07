import { test, expect } from '@playwright/test';
import { SettingsPage } from '../pages/SettingsPage';

test.describe('Settings Page', () => {
  let settings: SettingsPage;

  test.beforeEach(async ({ page }) => {
    settings = new SettingsPage(page);
    await settings.goto();
    await page.waitForLoadState('networkidle');
  });

  test('settings page loads with tabs', async () => {
    await settings.expectLoaded();
  });

  test('account tab shows user information', async () => {
    await settings.expectAccountInfoVisible();
  });

  test('account tab shows danger zone', async () => {
    await settings.expectDangerZoneVisible();
  });

  test('account tab shows logout button', async () => {
    await expect(settings.logoutButton).toBeVisible();
  });

  test('delete account dialog opens and cancels', async () => {
    await settings.openDeleteDialog();
    await expect(settings.confirmationInput).toBeVisible();
    await expect(settings.confirmDeleteButton).toBeDisabled();
    await settings.cancelDeleteDialog();
    await expect(settings.deleteDialogTitle).not.toBeVisible();
  });

  test('delete button stays disabled with wrong confirmation text', async () => {
    await settings.openDeleteDialog();
    await settings.confirmationInput.fill('wrong text');
    await expect(settings.confirmDeleteButton).toBeDisabled();
    await settings.cancelDeleteDialog();
  });

  test('preferences tab shows language selector', async () => {
    await settings.switchToPreferences();
    await expect(settings.languageSelect).toBeVisible();
  });

  test('sidebar shows settings nav item', async ({ page }) => {
    const settingsNav = page.getByText('Settings').first();
    await expect(settingsNav).toBeVisible();
  });

  test('account tab does not expose internal tenant id label', async ({ page }) => {
    // Info-leak guard: the raw tenant_id is irrelevant to end users and must
    // not be rendered. See SettingsPage.tsx (account tab) — the field stays in
    // /api/auth/me for internal SPA + OAuth2 use, but is no longer surfaced.
    await expect(page.getByText('Tenant ID', { exact: false })).toHaveCount(0);
    await expect(page.getByText('ID do Inquilino', { exact: false })).toHaveCount(0);
  });
});
