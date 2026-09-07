import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for the JobFitTestDialog modal (v1.59.x).
 *
 * Views (data-testid):
 *  - choose-anonymous: anonymous landing → login / register / continue-anonymous
 *  - choose-authed:    authed-candidate landing → from-profile / customize
 *  - stepper:          3-step skills/experience/summary form
 *  - computing:        progress spinner while LLM scores
 *  - result:           score badge + auto-close hint (~1.5s)
 *  - error:            soft-fail with retry-back button
 *
 * The dialog auto-closes 1.5s after view='result' so the host banner can
 * surface bucket-conditional CTAs. Tests should allow ~2.5s tolerance.
 */
export class JobFitTestDialog {
  readonly page: Page;
  readonly dialog: Locator;
  readonly closeButton: Locator;

  // Choose views
  readonly chooseAnonymous: Locator;
  readonly chooseAuthed: Locator;
  readonly anonymousFitButton: Locator;
  readonly fromProfileButton: Locator;
  readonly customizeButton: Locator;

  // Stepper
  readonly stepper: Locator;
  readonly skillsInput: Locator;
  readonly yearsInput: Locator;
  readonly roleInput: Locator;
  readonly summaryInput: Locator;
  readonly nextButton: Locator;
  readonly calculateButton: Locator;
  readonly consentCheckbox: Locator;

  // Result / computing / error
  readonly computing: Locator;
  readonly result: Locator;
  readonly resultAutoCloseHint: Locator;
  readonly error: Locator;

  constructor(page: Page) {
    this.page = page;
    this.dialog = page.getByTestId('job-fit-test-dialog');
    this.closeButton = this.dialog.getByRole('button', { name: /close|fechar/i });

    this.chooseAnonymous = page.getByTestId('job-fit-test-choose-anonymous');
    this.chooseAuthed = page.getByTestId('job-fit-test-choose-authed');
    this.anonymousFitButton = page.getByTestId('job-fit-test-anonymous');
    this.fromProfileButton = page.getByTestId('job-fit-test-from-profile');
    this.customizeButton = page.getByTestId('job-fit-test-customize');

    this.stepper = page.getByTestId('job-fit-test-stepper');
    this.skillsInput = page.getByTestId('job-fit-test-skills-input');
    this.yearsInput = page.getByTestId('job-fit-test-years-input');
    this.roleInput = page.getByTestId('job-fit-test-role-input');
    this.summaryInput = page.getByTestId('job-fit-test-summary-input');
    this.nextButton = page.getByTestId('job-fit-test-next');
    this.calculateButton = page.getByTestId('job-fit-test-calculate');
    this.consentCheckbox = page.getByTestId('job-fit-test-consent-checkbox');

    this.computing = page.getByTestId('job-fit-test-computing');
    this.result = page.getByTestId('job-fit-test-result');
    this.resultAutoCloseHint = page.getByTestId('job-fit-test-auto-close-hint');
    this.error = page.getByTestId('job-fit-test-error');
  }

  async expectOpen(): Promise<void> {
    await expect(this.dialog).toBeVisible({ timeout: 10_000 });
  }

  async expectClosed(timeoutMs = 5_000): Promise<void> {
    await expect(this.dialog).toBeHidden({ timeout: timeoutMs });
  }

  async expectChooseAnonymousVisible(): Promise<void> {
    await expect(this.chooseAnonymous).toBeVisible();
  }

  async expectChooseAuthedVisible(): Promise<void> {
    await expect(this.chooseAuthed).toBeVisible({ timeout: 10_000 });
  }

  async clickAnonymousFit(): Promise<void> {
    await this.anonymousFitButton.click();
    await expect(this.stepper).toBeVisible({ timeout: 5_000 });
  }

  /**
   * Walk the 3-step form. Skills are required to advance from step 0;
   * experience + summary are optional. The final step exposes "Calculate fit".
   */
  async fillSkillsAndAdvance(skills: string): Promise<void> {
    await this.skillsInput.fill(skills);
    await this.nextButton.click();
  }

  async skipExperienceStep(): Promise<void> {
    // Step 1 is fully optional — Next is enabled even when blank.
    await this.nextButton.click();
  }

  /** Tick the single required consent checkbox on the final step. */
  async acceptTerms(): Promise<void> {
    await this.consentCheckbox.check();
  }

  async clickCalculate(): Promise<void> {
    // The consent checkbox is required to enable the Calculate button.
    await this.consentCheckbox.check();
    await this.calculateButton.click();
  }

  async expectComputing(): Promise<void> {
    await expect(this.computing).toBeVisible({ timeout: 5_000 });
  }

  /**
   * Wait for the score to land in the result view.
   * The LLM round-trip can take 15-30s on DEV, hence the generous timeout.
   */
  async expectResultVisible(timeoutMs = 45_000): Promise<void> {
    await expect(this.result).toBeVisible({ timeout: timeoutMs });
  }

  /** Click the dialog's close (X) icon. Disabled while view='computing'. */
  async close(): Promise<void> {
    await this.closeButton.click();
  }
}
