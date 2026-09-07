import { test, expect } from '@playwright/test';
import { SettingsPage } from '../pages/SettingsPage';
import { uniqueEmail, registerViaAPI, setAuthAndNavigate } from '../utils/helpers';

test.describe('Settings - Account Deletion', () => {
  test('delete account flow works end-to-end', async ({ page }) => {
    // Register a fresh throwaway account
    const email = uniqueEmail('settings');
    const password = 'TestPassword123!';
    const token = await registerViaAPI(page, email, password, 'Settings Test Tenant');

    // Navigate to settings as the new user
    await setAuthAndNavigate(page, token, 'settings');
    await page.waitForLoadState('networkidle');

    const settings = new SettingsPage(page);
    await settings.expectLoaded();

    // Open delete dialog and confirm
    await settings.openDeleteDialog();
    await settings.confirmationInput.fill('DELETE MY ACCOUNT');
    await expect(settings.confirmDeleteButton).toBeEnabled();
    await settings.confirmDeleteButton.click();

    // Should redirect to login after deletion
    await expect(page).toHaveURL(/\/interviewme-app\/login/, { timeout: 15000 });
  });
});
