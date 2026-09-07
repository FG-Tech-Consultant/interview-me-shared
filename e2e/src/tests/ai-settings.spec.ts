import { test, expect } from '@playwright/test';
import { API, TEST_USER } from '../fixtures/test-data';
import { SettingsAiPage } from '../pages/SettingsAiPage';
import {
  registerViaAPI,
  setAuthAndNavigate,
  deleteAccountViaAPI,
  uniqueEmail,
} from '../utils/helpers';

/**
 * AI Settings Feature -- E2E Tests
 *
 * Self-contained flow: register a fresh user, navigate to Settings > AI Settings tab,
 * and verify provider selection, model override, save, and reset functionality.
 */
test.describe('AI Settings', () => {
  test.describe.configure({ mode: 'serial' });

  let token: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('ai-settings');
    token = await registerViaAPI(page, email, TEST_USER.password, 'AI Settings Test Tenant');
    tokens.push(token);
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('should display AI Settings tab', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'settings');

    const settingsAi = new SettingsAiPage(page);
    await settingsAi.expectTabVisible();
  });

  test('should load AI Settings form when tab is clicked', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'settings');

    const settingsAi = new SettingsAiPage(page);
    await settingsAi.navigateToAiTab();
    await settingsAi.expectFormVisible();
  });

  test('should show System Default option in provider dropdown', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'settings');

    const settingsAi = new SettingsAiPage(page);
    await settingsAi.navigateToAiTab();

    // Open the provider dropdown
    await settingsAi.providerSelect.click();

    // Verify "System Default" option exists
    const systemDefaultOption = page.getByRole('option', { name: /System Default/i });
    await expect(systemDefaultOption).toBeVisible();

    // Close the dropdown by pressing Escape
    await page.keyboard.press('Escape');
  });

  test('should load available providers from API', async ({ page }) => {
    // First verify the API returns providers
    const apiResp = await page.request.get(API.settingsAi, {
      headers: { Authorization: `Bearer ${token}` },
    });
    test.skip(!apiResp.ok(), 'AI Settings API not available');

    const body = await apiResp.json();
    expect(body.availableProviders).toBeDefined();
    expect(body.availableProviders.length).toBeGreaterThan(0);

    // Now verify them in the UI
    await setAuthAndNavigate(page, token, 'settings');
    const settingsAi = new SettingsAiPage(page);
    await settingsAi.navigateToAiTab();

    // Open provider dropdown
    await settingsAi.providerSelect.click();

    // Verify at least one non-default provider option is present
    const options = page.getByRole('option');
    const count = await options.count();
    // Should have at least 2 options: System Default + at least one provider
    expect(count).toBeGreaterThanOrEqual(2);

    await page.keyboard.press('Escape');
  });

  test('should save provider selection', async ({ page }) => {
    // Get available providers from API to know which one to select
    const apiResp = await page.request.get(API.settingsAi, {
      headers: { Authorization: `Bearer ${token}` },
    });
    test.skip(!apiResp.ok(), 'AI Settings API not available');

    const body = await apiResp.json();
    const firstProvider = body.availableProviders[0];
    test.skip(!firstProvider, 'No AI providers available');

    await setAuthAndNavigate(page, token, 'settings');
    const settingsAi = new SettingsAiPage(page);
    await settingsAi.navigateToAiTab();

    // Select a provider
    await settingsAi.selectProvider(firstProvider.name);
    await settingsAi.save();
    await settingsAi.expectSuccessAlert();

    // Reload and verify persisted
    await settingsAi.goto();
    await settingsAi.navigateToAiTab();
    await settingsAi.expectProviderSelected(firstProvider.name);
  });

  test('should save model override', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'settings');
    const settingsAi = new SettingsAiPage(page);
    await settingsAi.navigateToAiTab();

    const customModel = 'gpt-4o-test-model';
    await settingsAi.setModel(customModel);
    await settingsAi.save();
    await settingsAi.expectSuccessAlert();

    // Reload and verify persisted
    await settingsAi.goto();
    await settingsAi.navigateToAiTab();
    const modelValue = await settingsAi.getModelValue();
    expect(modelValue).toBe(customModel);
  });

  test('should reset to defaults', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'settings');
    const settingsAi = new SettingsAiPage(page);
    await settingsAi.navigateToAiTab();

    // Reset to defaults
    await settingsAi.resetToDefault();
    await settingsAi.expectSuccessAlert();

    // Verify model field is cleared
    const modelValue = await settingsAi.getModelValue();
    expect(modelValue).toBe('');

    // Verify provider is reset via API (MUI Select shows label as placeholder when empty)
    const apiResp = await page.request.get(API.settingsAi, {
      headers: { Authorization: `Bearer ${token}` },
    });
    const body = await apiResp.json();
    expect(body.provider).toBeNull();
    expect(body.chatModel).toBeNull();
  });
});
