import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Wave 30.4 + 2026-05-07 hotfix — Customize Branding dialog POM.
 *
 * Backs the in-page MUI Dialog rendered by
 * `frontend/src/components/company/CustomizeBrandingDialog.tsx` and opened
 * from CompanyProfilePage via `branding-customize-open-button`.
 *
 * Selector contract (data-testid):
 *   open trigger:        branding-customize-open-button
 *   dialog root:         customize-branding-dialog
 *   form pane:           customize-branding-form
 *   preview pane:        customize-branding-preview-pane
 *   tabs root:           customize-branding-tabs
 *   tabs:                dialog-tab-company | dialog-tab-job | dialog-tab-chat
 *   preview mocks:       preview-section-company | preview-section-job | preview-section-chat
 *   form fields:         dialog-company-name | dialog-brand-color-input |
 *                        dialog-brand-color-hex | dialog-tagline |
 *                        dialog-agent-name | dialog-logo-url |
 *                        dialog-hero-image-url | dialog-description
 *   override:            dialog-brand-color-override-checkbox
 *   actions:             dialog-cancel | dialog-reset-default | dialog-save
 *   reset confirm:       dialog-reset-confirm-dialog | dialog-reset-confirm |
 *                        dialog-reset-cancel
 */
export class CustomizeBrandingDialog {
  readonly page: Page;
  readonly openButton: Locator;
  readonly root: Locator;
  readonly tabsRoot: Locator;
  readonly tabCompany: Locator;
  readonly tabJob: Locator;
  readonly tabChat: Locator;
  readonly previewCompany: Locator;
  readonly previewJob: Locator;
  readonly previewChat: Locator;
  readonly nameInput: Locator;
  readonly brandColorPicker: Locator;
  readonly brandColorHex: Locator;
  readonly taglineInput: Locator;
  readonly agentNameInput: Locator;
  readonly logoUrlInput: Locator;
  readonly heroImageUrlInput: Locator;
  readonly descriptionInput: Locator;
  readonly lowContrastCheckbox: Locator;
  readonly cancelButton: Locator;
  readonly resetButton: Locator;
  readonly saveButton: Locator;
  readonly resetConfirmDialog: Locator;
  readonly resetConfirmButton: Locator;
  readonly resetCancelButton: Locator;
  readonly errorAlert: Locator;

  constructor(page: Page) {
    this.page = page;
    this.openButton = page.getByTestId('branding-customize-open-button');
    this.root = page.getByTestId('customize-branding-dialog');
    this.tabsRoot = this.root.getByTestId('customize-branding-tabs');
    this.tabCompany = this.root.getByTestId('dialog-tab-company');
    this.tabJob = this.root.getByTestId('dialog-tab-job');
    this.tabChat = this.root.getByTestId('dialog-tab-chat');
    this.previewCompany = this.root.locator('[data-testid="preview-section-company"]');
    this.previewJob = this.root.locator('[data-testid="preview-section-job"]');
    this.previewChat = this.root.locator('[data-testid="preview-section-chat"]');
    this.nameInput = this.root.getByTestId('dialog-company-name').locator('input');
    this.brandColorPicker = this.root.getByTestId('dialog-brand-color-input');
    this.brandColorHex = this.root.getByTestId('dialog-brand-color-hex').locator('input');
    this.taglineInput = this.root.getByTestId('dialog-tagline').locator('input');
    this.agentNameInput = this.root.getByTestId('dialog-agent-name').locator('input');
    this.logoUrlInput = this.root.getByTestId('dialog-logo-url').locator('input');
    this.heroImageUrlInput = this.root.getByTestId('dialog-hero-image-url').locator('input');
    this.descriptionInput = this.root.getByTestId('dialog-description').locator('textarea').first();
    this.lowContrastCheckbox = this.root
      .getByTestId('dialog-brand-color-override-checkbox')
      .locator('input[type="checkbox"]');
    this.cancelButton = this.root.getByTestId('dialog-cancel');
    this.resetButton = this.root.getByTestId('dialog-reset-default');
    this.saveButton = this.root.getByTestId('dialog-save');
    // Reset confirm dialog is rendered as a sibling MUI Dialog — query from page.
    this.resetConfirmDialog = page.getByTestId('dialog-reset-confirm-dialog');
    this.resetConfirmButton = page.getByTestId('dialog-reset-confirm');
    this.resetCancelButton = page.getByTestId('dialog-reset-cancel');
    this.errorAlert = this.root.getByTestId('customize-branding-error');
  }

  async open(): Promise<void> {
    await this.openButton.click();
    await expect(this.root).toBeVisible();
  }

  async expectClosed(): Promise<void> {
    await expect(this.root).toBeHidden();
  }

  async fillBrandColor(hex: string): Promise<void> {
    await this.brandColorHex.click();
    await this.brandColorHex.fill(hex);
  }

  async clickTab(target: 'company' | 'job' | 'chat'): Promise<void> {
    const tabMap = { company: this.tabCompany, job: this.tabJob, chat: this.tabChat };
    await tabMap[target].click();
  }

  async save(): Promise<void> {
    await this.saveButton.click();
  }

  async cancel(): Promise<void> {
    await this.cancelButton.click();
  }

  /** Click Reset to default and confirm — dialog closes after save completes. */
  async resetToDefault(): Promise<void> {
    await this.resetButton.click();
    await expect(this.resetConfirmDialog).toBeVisible();
    await this.resetConfirmButton.click();
  }

  async acknowledgeLowContrast(): Promise<void> {
    await this.lowContrastCheckbox.check();
    await expect(this.lowContrastCheckbox).toBeChecked();
  }

  /** Read-only snapshot of the current form values. */
  async readSnapshot(): Promise<{
    name: string;
    brandColor: string;
    tagline: string;
    agentName: string;
    logoUrl: string;
    heroImageUrl: string;
  }> {
    return {
      name: await this.nameInput.inputValue(),
      brandColor: await this.brandColorHex.inputValue(),
      tagline: await this.taglineInput.inputValue(),
      agentName: await this.agentNameInput.inputValue(),
      logoUrl: await this.logoUrlInput.inputValue(),
      heroImageUrl: await this.heroImageUrlInput.inputValue(),
    };
  }
}
