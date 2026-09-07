import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Wave 27 - CompanyProfilePage branding/preview POM.
 *
 * Backs the Company Profile page (frontend/src/pages/CompanyProfilePage.tsx).
 *
 * data-testid coverage from CompanyProfilePage.tsx:
 *   company-profile-backend-error, company-brand-color-input,
 *   company-brand-color-hex, company-tagline-input, company-hero-image-input,
 *   company-agent-name-input, company-profile-save-button.
 *
 * Wave 30.1 ships a live preview pane with the testIds:
 *   company-branding-preview, company-branding-preview-hero,
 *   company-branding-preview-tagline, company-branding-preview-agent-chip,
 *   company-branding-preview-color-warning.
 */
export class BrandingPreviewPage {
  readonly page: Page;
  readonly brandColorPicker: Locator;
  readonly brandColorHex: Locator;
  readonly taglineInput: Locator;
  readonly agentNameInput: Locator;
  readonly heroImageInput: Locator;
  readonly saveButton: Locator;
  readonly backendError: Locator;
  // Live preview pane (Wave 30.1 / Wave 31 — may not be deployed yet).
  readonly previewHero: Locator;
  readonly previewTagline: Locator;
  readonly previewAgentChip: Locator;
  readonly previewWcagWarning: Locator;

  constructor(page: Page) {
    this.page = page;
    this.brandColorPicker = page.getByTestId('company-brand-color-input');
    this.brandColorHex = page.getByTestId('company-brand-color-hex');
    this.taglineInput = page.getByTestId('company-tagline-input');
    this.agentNameInput = page.getByTestId('company-agent-name-input');
    this.heroImageInput = page.getByTestId('company-hero-image-input');
    this.saveButton = page.getByTestId('company-profile-save-button');
    this.backendError = page.getByTestId('company-profile-backend-error');
    this.previewHero = page.getByTestId('company-branding-preview-hero');
    this.previewTagline = page.getByTestId('company-branding-preview-tagline');
    this.previewAgentChip = page.getByTestId('company-branding-preview-agent-chip');
    this.previewWcagWarning = page.getByTestId('company-branding-preview-color-warning');
  }

  async goto(): Promise<void> {
    await this.page.goto('company/profile');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectLoaded(): Promise<void> {
    await expect(this.brandColorHex).toBeVisible();
  }

  /** Type a hex into the textual brand-color field. */
  async typeBrandColor(hex: string): Promise<void> {
    await this.brandColorHex.click();
    await this.brandColorHex.fill(hex);
  }

  async typeTagline(text: string): Promise<void> {
    await this.taglineInput.click();
    await this.taglineInput.fill(text);
  }

  async typeAgentName(name: string): Promise<void> {
    await this.agentNameInput.click();
    await this.agentNameInput.fill(name);
  }

  async clickSave(): Promise<void> {
    await this.saveButton.click();
  }

  /**
   * True if the live preview pane is rendered. Wave 30.1 / Wave 31 ships the
   * preview pane; until then, tests that need it should skip gracefully.
   */
  async isPreviewPaneAvailable(): Promise<boolean> {
    return this.previewHero
      .isVisible({ timeout: 1_500 })
      .catch(() => false);
  }
}
