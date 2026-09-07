import { type Locator, type Page, expect } from '@playwright/test';

export class LinkedInImportPage {
  readonly page: Page;
  readonly heading: Locator;
  readonly subtitle: Locator;

  // Stepper
  readonly stepper: Locator;

  // Step 0 - Instructions
  readonly step0Title: Locator;
  readonly step0PdfTitle: Locator;
  readonly linkedinDownloadLink: Locator;
  readonly nextButton: Locator;

  // Step 0 - Import source toggle
  readonly sourcePdfToggle: Locator;
  readonly sourceZipToggle: Locator;

  // Step 1 - Upload
  readonly dropzone: Locator;
  readonly fileInput: Locator;
  readonly uploadButton: Locator;
  readonly backButton: Locator;

  // Step 2 - Review & Import
  readonly profileInfo: Locator;
  readonly strategySection: Locator;
  readonly mergeRadio: Locator;
  readonly overwriteRadio: Locator;
  readonly overwriteCheckbox: Locator;
  readonly confirmButton: Locator;

  // Step 3 - Result
  readonly successHeading: Locator;
  readonly errorHeading: Locator;
  readonly viewProfileButton: Locator;
  readonly importAnotherButton: Locator;
  readonly retryButton: Locator;

  // Import History
  readonly historyTitle: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: 'Import from LinkedIn' });
    this.subtitle = page.getByText('Import your career data from LinkedIn');

    this.stepper = page.locator('.MuiStepper-root');

    // Step 0
    this.step0Title = page.getByRole('heading', { name: 'Download Your Data' });
    this.step0PdfTitle = page.getByRole('heading', { name: 'Save Your Profile as PDF' });
    this.linkedinDownloadLink = page.getByRole('link', { name: /linkedin\.com\/mypreferences/ });
    this.nextButton = page.getByRole('button', { name: /Next/i });

    // Step 0 - source toggle
    this.sourcePdfToggle = page.getByTestId('linkedin-import-source-pdf');
    this.sourceZipToggle = page.getByTestId('linkedin-import-source-zip');

    // Step 1
    this.dropzone = page.getByText(/Drag and drop your LinkedIn (ZIP|PDF)/);
    this.fileInput = page.getByTestId('linkedin-import-file-input');
    this.uploadButton = page.getByRole('button', { name: 'Upload' });
    this.backButton = page.getByRole('button', { name: /Back/i });

    // Step 2
    this.profileInfo = page.getByText('Profile Information');
    this.strategySection = page.getByText('Import Strategy');
    this.mergeRadio = page.getByLabel(/Merge/);
    this.overwriteRadio = page.getByLabel(/Overwrite/);
    this.overwriteCheckbox = page.getByRole('checkbox');
    this.confirmButton = page.getByRole('button', { name: /Confirm/i });

    // Step 3
    this.successHeading = page.getByText('Import Completed!');
    this.errorHeading = page.getByText('Import Failed');
    this.viewProfileButton = page.getByRole('button', { name: 'View Profile' });
    this.importAnotherButton = page.getByRole('button', { name: 'Import Another' });
    this.retryButton = page.getByRole('button', { name: 'Try Again' });

    // History
    this.historyTitle = page.getByRole('heading', { name: 'Import History' });
  }

  async goto() {
    await this.page.goto('linkedin-import');
  }

  async expectLoaded() {
    await expect(this.heading).toBeVisible();
    await expect(this.subtitle).toBeVisible();
  }

  async expectStep0Visible() {
    await expect(this.step0Title).toBeVisible();
    await expect(this.linkedinDownloadLink).toBeVisible();
    await expect(this.nextButton).toBeVisible();
  }

  async selectPdfSource() {
    await this.sourcePdfToggle.click();
  }

  async selectZipSource() {
    await this.sourceZipToggle.click();
  }

  async goToStep1() {
    await this.nextButton.click();
  }

  async expectStep1Visible() {
    await expect(this.dropzone).toBeVisible();
  }

  async uploadFile(filePath: string) {
    await this.fileInput.setInputFiles(filePath);
  }

  async clickUpload() {
    await this.uploadButton.click();
  }

  async expectStep2Visible() {
    await expect(this.profileInfo).toBeVisible();
    await expect(this.strategySection).toBeVisible();
  }

  async selectMergeStrategy() {
    await this.mergeRadio.check();
  }

  async selectOverwriteStrategy() {
    await this.overwriteRadio.check();
  }

  async confirmOverwrite() {
    await this.overwriteCheckbox.check();
  }

  async clickConfirm() {
    await this.confirmButton.click();
  }

  async expectImportSuccess() {
    await expect(this.successHeading).toBeVisible({ timeout: 30_000 });
  }

  async expectImportFailed() {
    await expect(this.errorHeading).toBeVisible({ timeout: 30_000 });
  }

  async expectHistoryVisible() {
    await expect(this.historyTitle).toBeVisible();
  }
}
