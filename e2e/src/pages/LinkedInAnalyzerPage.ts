import { type Locator, type Page, expect } from '@playwright/test';

export class LinkedInAnalyzerPage {
  readonly page: Page;
  readonly heading: Locator;
  readonly description: Locator;

  // Source selector
  readonly sourceSelector: Locator;
  readonly pdfSourceButton: Locator;
  readonly zipSourceButton: Locator;
  readonly profileSourceButton: Locator;

  // Upload section
  readonly uploadArea: Locator;
  readonly fileInput: Locator;
  readonly analyzeButton: Locator;
  readonly clearButton: Locator;

  // Profile analysis
  readonly analyzeProfileButton: Locator;

  // Processing
  readonly processingIndicator: Locator;

  // Results
  readonly overallScoreHeading: Locator;
  readonly sectionBreakdownHeading: Locator;

  // Error
  readonly errorAlert: Locator;

  // History
  readonly historyTitle: Locator;
  readonly historyTable: Locator;
  readonly newAnalysisButton: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: 'Profile Analyzer' });
    this.description = page.getByText(/Analyze your professional profile using AI/);

    // Source selector
    this.sourceSelector = page.getByText('Choose Analysis Source');
    this.pdfSourceButton = page.getByRole('button', { name: /PDF File/i });
    this.zipSourceButton = page.getByRole('button', { name: /ZIP File/i });
    this.profileSourceButton = page.getByRole('button', { name: /My Profile/i });

    // Upload area - matches both PDF and ZIP drop zones
    this.uploadArea = page.getByText(/Drop your .+ file here/);
    this.fileInput = page.locator('input[type="file"]');
    this.analyzeButton = page.getByRole('button', { name: 'Analyze Profile' });
    this.clearButton = page.getByRole('button', { name: /clear/i });

    // Profile analysis
    this.analyzeProfileButton = page.getByRole('button', { name: 'Analyze My Profile' });

    // Processing indicator
    this.processingIndicator = page.getByText('Analyzing your profile...');

    // Results
    this.overallScoreHeading = page.getByText('Overall Profile Score');
    this.sectionBreakdownHeading = page.getByText('Section Breakdown');

    // Error
    this.errorAlert = page.getByText('Analysis Failed');

    // History
    this.historyTitle = page.getByText('Analysis History');
    this.historyTable = page.locator('table');
    this.newAnalysisButton = page.getByRole('button', { name: 'New Analysis' });
  }

  async goto() {
    await this.page.goto('linkedin-analyzer');
  }

  async expectLoaded() {
    await expect(this.heading).toBeVisible();
    await expect(this.description).toBeVisible();
  }

  async expectUploadAreaVisible() {
    await expect(this.uploadArea).toBeVisible();
    await expect(this.fileInput).toBeAttached();
  }

  async selectPdfSource() {
    await this.pdfSourceButton.click();
  }

  async selectZipSource() {
    await this.zipSourceButton.click();
  }

  async selectProfileSource() {
    await this.profileSourceButton.click();
  }

  async uploadFile(filePath: string) {
    await this.fileInput.setInputFiles(filePath);
  }

  async clickAnalyze() {
    await this.analyzeButton.click();
  }

  async clickAnalyzeProfile() {
    await this.analyzeProfileButton.click();
  }

  async expectProcessing() {
    await expect(this.processingIndicator).toBeVisible({ timeout: 15_000 });
  }

  async expectResultsVisible() {
    await expect(this.overallScoreHeading).toBeVisible({ timeout: 120_000 });
    await expect(this.sectionBreakdownHeading).toBeVisible();
  }

  async expectAnalysisFailed() {
    await expect(this.errorAlert).toBeVisible({ timeout: 120_000 });
  }

  async expectHistoryVisible() {
    await expect(this.historyTitle).toBeVisible();
    await expect(this.historyTable).toBeVisible();
  }
}
