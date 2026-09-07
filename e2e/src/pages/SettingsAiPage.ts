import { type Locator, type Page, expect } from '@playwright/test';

export class SettingsAiPage {
  readonly page: Page;

  // Tabs
  readonly aiSettingsTab: Locator;

  // AI Settings form
  readonly providerSelect: Locator;
  readonly modelField: Locator;
  readonly saveButton: Locator;
  readonly resetButton: Locator;

  // Alerts
  readonly successAlert: Locator;
  readonly errorAlert: Locator;

  constructor(page: Page) {
    this.page = page;

    this.aiSettingsTab = page.getByRole('tab', { name: /AI Settings/i });

    // MUI Select uses a hidden input with label linkage — use text-based locator
    this.providerSelect = page.locator('[role="combobox"]').filter({ hasText: /.*/ }).first();
    this.modelField = page.getByLabel(/Model/i);
    this.saveButton = page.getByRole('button', { name: /Save Settings/i });
    this.resetButton = page.getByRole('button', { name: /Reset to Default/i });

    this.successAlert = page.getByRole('alert').filter({ hasText: /saved|success/i });
    this.errorAlert = page.getByRole('alert').filter({ hasText: /error|failed/i });
  }

  async goto() {
    await this.page.goto('settings');
    await this.page.waitForLoadState('networkidle');
  }

  async navigateToAiTab() {
    await this.aiSettingsTab.click();
    await this.page.waitForLoadState('networkidle');
  }

  async selectProvider(providerName: string) {
    // MUI Select: click the combobox trigger, then pick the option from the listbox
    await this.providerSelect.click();
    await this.page.getByRole('option', { name: providerName }).click();
  }

  async selectSystemDefault() {
    await this.providerSelect.click();
    await this.page.getByRole('option', { name: /System Default/i }).click();
  }

  async setModel(modelName: string) {
    await this.modelField.clear();
    await this.modelField.fill(modelName);
  }

  async clearModel() {
    await this.modelField.clear();
  }

  async save() {
    await this.saveButton.click();
    await this.page.waitForLoadState('networkidle');
  }

  async resetToDefault() {
    await this.resetButton.click();
    await this.page.waitForLoadState('networkidle');
  }

  async getSelectedProvider(): Promise<string> {
    return await this.providerSelect.innerText();
  }

  async getModelValue(): Promise<string> {
    return await this.modelField.inputValue();
  }

  async expectSuccessAlert() {
    await expect(this.successAlert).toBeVisible({ timeout: 10_000 });
  }

  async expectProviderSelected(name: string | RegExp) {
    await expect(this.providerSelect).toContainText(name);
  }

  async expectTabVisible() {
    await expect(this.aiSettingsTab).toBeVisible();
  }

  async expectFormVisible() {
    await expect(this.saveButton).toBeVisible();
    await expect(this.resetButton).toBeVisible();
  }
}
