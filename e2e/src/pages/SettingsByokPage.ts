import { type Locator, type Page, expect } from '@playwright/test';

/**
 * BYOK (Bring Your Own Key) form on Settings → AI tab. Spec 016 / Wave 24.
 */
export class SettingsByokPage {
  readonly page: Page;

  readonly radioPlatform: Locator;
  readonly radioOwn: Locator;
  readonly providerSelect: Locator;
  readonly modelInput: Locator;
  readonly baseUrlInput: Locator;
  readonly apiKeyInput: Locator;
  readonly testButton: Locator;
  readonly saveButton: Locator;
  readonly resetButton: Locator;
  readonly testResult: Locator;
  readonly failedBanner: Locator;

  constructor(page: Page) {
    this.page = page;
    this.radioPlatform = page.getByTestId('byok-radio-platform');
    this.radioOwn = page.getByTestId('byok-radio-own');
    this.providerSelect = page.getByTestId('byok-provider-select');
    this.modelInput = page.getByTestId('byok-model-input');
    this.baseUrlInput = page.getByTestId('byok-base-url-input');
    this.apiKeyInput = page.getByTestId('byok-api-key-input');
    this.testButton = page.getByTestId('byok-test-button');
    this.saveButton = page.getByTestId('byok-save-button');
    this.resetButton = page.getByTestId('byok-reset-button');
    this.testResult = page.getByTestId('byok-test-result');
    this.failedBanner = page.getByTestId('byok-failed-banner');
  }

  async useOwn() {
    await this.radioOwn.check();
  }

  async usePlatform() {
    await this.radioPlatform.check();
  }

  async fillForm(opts: { provider: string; model: string; apiKey: string; customBaseUrl?: string }) {
    await this.useOwn();
    await this.providerSelect.click();
    await this.page.getByRole('option', { name: this.providerLabelFor(opts.provider) }).click();
    await this.modelInput.fill(opts.model);
    if (opts.provider === 'custom-openai' && opts.customBaseUrl) {
      await this.baseUrlInput.fill(opts.customBaseUrl);
    }
    await this.apiKeyInput.fill(opts.apiKey);
  }

  async save() {
    await this.saveButton.click();
    await this.page.waitForLoadState('networkidle');
  }

  async expectSavedRow() {
    await expect(this.apiKeyInput).toHaveAttribute('placeholder', /stored|armazenada/i);
  }

  private providerLabelFor(p: string): string | RegExp {
    switch (p) {
      case 'openai': return /OpenAI$/;
      case 'claude': return /Anthropic Claude/;
      case 'gemini': return /Google Gemini/;
      case 'custom-openai': return /Custom OpenAI-compatible/;
      default: return p;
    }
  }
}
