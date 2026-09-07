import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Wave 31 — Job Creation Wizard POM.
 *
 * Backed by data-testid coverage in:
 *   - frontend/src/pages/admin/JobCreateWizard.tsx
 *   - frontend/src/components/wizard/SeedContextInput.tsx
 *   - frontend/src/components/wizard/SeniorityPicker.tsx
 *   - frontend/src/components/wizard/WorkModelPicker.tsx
 *   - frontend/src/components/wizard/SalaryRangeInput.tsx
 *
 * Routes:
 *   - /interviewme-app/admin/jobs/wizard (explicit, deep-link)
 *   - /interviewme-app/company/jobs/new  (auto-routes to wizard unless
 *     VITE_WIZARD_DISABLED=true)
 */
export class JobCreateWizardPage {
  readonly page: Page;

  // Stepper + nav
  readonly stepLabel: (n: number) => Locator;
  readonly cancelBtn: Locator;
  readonly backBtn: Locator;
  readonly nextBtn: Locator;
  readonly skipBtn: Locator;
  readonly skipAllBtn: Locator;
  readonly publishBtn: Locator;

  // Step 1
  readonly titleInput: Locator;
  readonly seedContextInput: Locator;
  readonly seedWarnChip: Locator;

  // Step 2
  readonly roleFamilySelect: Locator;
  readonly senioritySenior: Locator;

  // Step 3
  readonly locationAutocomplete: Locator;
  readonly locationInput: Locator;
  readonly workModelRemote: Locator;
  readonly relocationToggle: Locator;

  // Step 4
  readonly salaryCurrency: Locator;
  readonly salaryMin: Locator;
  readonly salaryMax: Locator;
  readonly salaryPublish: Locator;
  readonly salaryWhy: Locator;
  readonly salaryFallback: Locator;
  readonly salaryLoading: Locator;
  readonly salarySource: Locator;

  // Step 5
  readonly reviewDescription: Locator;
  readonly reviewRequirements: Locator;
  readonly reviewBenefits: Locator;

  constructor(page: Page) {
    this.page = page;
    this.stepLabel = (n: number) => page.getByTestId(`wizard-step-${n}`);
    this.cancelBtn = page.getByTestId('wizard-cancel');
    this.backBtn = page.getByTestId('wizard-back');
    this.nextBtn = page.getByTestId('wizard-next');
    this.skipBtn = page.getByTestId('wizard-skip');
    this.skipAllBtn = page.getByTestId('wizard-skip-all');
    this.publishBtn = page.getByTestId('wizard-publish');

    this.titleInput = page.getByTestId('wizard-job-title');
    this.seedContextInput = page.getByTestId('wizard-seed-context');
    this.seedWarnChip = page.getByTestId('wizard-seed-warn');

    this.roleFamilySelect = page.getByTestId('wizard-role-family');
    this.senioritySenior = page.getByTestId('wizard-seniority-Senior');

    this.locationAutocomplete = page.getByTestId('wizard-location-autocomplete');
    this.locationInput = page.getByTestId('wizard-location-autocomplete-input');
    this.workModelRemote = page.getByTestId('wizard-workmodel-Remote');
    this.relocationToggle = page.getByTestId('wizard-relocation-toggle');

    this.salaryCurrency = page.getByTestId('wizard-salary-currency');
    this.salaryMin = page.getByTestId('wizard-salary-min');
    this.salaryMax = page.getByTestId('wizard-salary-max');
    this.salaryPublish = page.getByTestId('wizard-salary-publish');
    this.salaryWhy = page.getByTestId('wizard-salary-why');
    this.salaryFallback = page.getByTestId('wizard-salary-fallback');
    this.salaryLoading = page.getByTestId('wizard-salary-loading');
    this.salarySource = page.getByTestId('wizard-salary-source');

    this.reviewDescription = page.getByTestId('wizard-review-description');
    this.reviewRequirements = page.getByTestId('wizard-review-requirements');
    this.reviewBenefits = page.getByTestId('wizard-review-benefits');
  }

  async gotoExplicit(): Promise<void> {
    await this.page.goto('admin/jobs/wizard');
  }

  async gotoCompanyCreate(): Promise<void> {
    await this.page.goto('company/jobs/new');
  }

  async expectLoaded(): Promise<void> {
    await expect(this.titleInput).toBeVisible();
  }

  async fillTitle(title: string): Promise<void> {
    await this.titleInput.fill(title);
  }

  async fillSeed(text: string): Promise<void> {
    await this.seedContextInput.fill(text);
  }

  async clickNext(): Promise<void> {
    await this.nextBtn.click();
  }

  async clickSkip(): Promise<void> {
    await this.skipBtn.click();
  }

  async clickSkipAll(): Promise<void> {
    await this.skipAllBtn.click();
  }

  async selectRoleFamily(value: string): Promise<void> {
    await this.roleFamilySelect.selectOption(value);
  }

  async selectSeniority(value: string): Promise<void> {
    await this.page.getByTestId(`wizard-seniority-${value}`).click();
  }

  async selectWorkModelRemote(): Promise<void> {
    await this.workModelRemote.check();
  }

  async overrideSalary(min: number, max: number): Promise<void> {
    await this.salaryMin.fill(String(min));
    await this.salaryMax.fill(String(max));
  }

  async publish(): Promise<void> {
    await this.publishBtn.click();
  }
}
