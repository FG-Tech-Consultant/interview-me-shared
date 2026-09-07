import { type Locator, type Page, expect } from '@playwright/test';

export class ExportsPage {
  readonly page: Page;
  readonly heading: Locator;
  readonly newResumeExportButton: Locator;
  readonly exportHistory: Locator;

  // Export Form Dialog
  readonly exportDialog: Locator;
  readonly templateField: Locator;
  readonly targetRoleInput: Locator;
  readonly locationInput: Locator;
  readonly cancelButton: Locator;
  readonly nextButton: Locator;
  readonly backButton: Locator;
  readonly confirmButton: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: 'Exports' });
    this.newResumeExportButton = page.getByRole('button', { name: 'New Resume Export' });
    this.exportHistory = page.getByText('Export History');

    this.exportDialog = page.getByRole('dialog');
    this.templateField = page.getByLabel('Template');
    this.targetRoleInput = page.getByLabel('Target Role');
    this.locationInput = page.getByLabel('Location');
    this.cancelButton = page.getByRole('button', { name: 'Cancel' });
    this.nextButton = page.getByRole('button', { name: 'Next' });
    this.backButton = page.getByRole('button', { name: 'Back' });
    this.confirmButton = page.getByRole('button', { name: 'Confirm & Generate' });
  }

  async goto() {
    await this.page.goto('exports');
  }

  async expectLoaded() {
    await expect(this.heading).toBeVisible();
  }

  async expectExportHistoryVisible() {
    await expect(this.exportHistory).toBeVisible();
  }
}
