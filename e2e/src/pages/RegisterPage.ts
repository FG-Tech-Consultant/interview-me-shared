import { type Locator, type Page, expect } from '@playwright/test';

export class RegisterPage {
  readonly page: Page;
  readonly pageTitle: Locator;
  readonly emailInput: Locator;
  readonly passwordInput: Locator;
  readonly organizationInput: Locator;
  readonly cpfInput: Locator;
  readonly cpfValidIcon: Locator;
  readonly cpfInvalidIcon: Locator;
  readonly registerButton: Locator;
  /** v1.74.2 — reveals the email/password form (Google-first signup). */
  readonly emailToggle: Locator;
  /** Spec 039 — mandatory Terms/Privacy acceptance checkbox. */
  readonly termsCheckbox: Locator;
  readonly loginLink: Locator;
  readonly errorMessage: Locator;
  readonly passwordHelper: Locator;
  readonly orgHelper: Locator;

  constructor(page: Page) {
    this.page = page;
    this.pageTitle = page.getByText('Create Account');
    this.emailInput = page.getByLabel('Email Address');
    this.passwordInput = page.getByLabel('Password');
    // PM feedback 2026-05-06 — candidate registration uses "Your full name" copy.
    this.organizationInput = page.getByLabel('Your full name');
    // CPF input + adornment icons by testid.
    this.cpfInput = page.getByTestId('register-cpf-input');
    this.cpfValidIcon = page.getByTestId('register-cpf-valid-icon');
    this.cpfInvalidIcon = page.getByTestId('register-cpf-invalid-icon');
    this.registerButton = page.getByRole('button', { name: 'Register' });
    this.emailToggle = page.getByTestId('register-email-toggle');
    this.termsCheckbox = page.getByTestId('register-terms-checkbox');
    this.loginLink = page.getByText('Already have an account? Login');
    this.errorMessage = page.locator('[role="alert"], .MuiAlert-root');
    this.passwordHelper = page.getByText('Must be at least 8 characters');
    this.orgHelper = page.getByText('Your full name as it will appear on your public profile');
  }

  async goto() {
    await this.page.goto('register');
  }

  /**
   * v1.74.2 — Google-first signup hides the email/password form behind a
   * "Create account with email" button. Idempotent: only clicks the toggle
   * when it's still present.
   */
  async revealEmailForm() {
    if (await this.emailToggle.isVisible().catch(() => false)) {
      await this.emailToggle.click();
      await expect(this.emailInput).toBeVisible();
    }
  }

  async register(email: string, password: string, orgName: string, cpf: string) {
    await this.revealEmailForm();
    await this.emailInput.fill(email);
    await this.passwordInput.fill(password);
    await this.organizationInput.fill(orgName);
    await this.cpfInput.fill(cpf);
    // Spec 039 — registration requires explicit Terms/Privacy acceptance
    await this.termsCheckbox.check();
    await this.registerButton.click();
  }

  async expectPageLoaded() {
    await expect(this.pageTitle).toBeVisible();
    await this.revealEmailForm();
    await expect(this.emailInput).toBeVisible();
    await expect(this.passwordInput).toBeVisible();
    await expect(this.organizationInput).toBeVisible();
    await expect(this.cpfInput).toBeVisible();
    await expect(this.registerButton).toBeVisible();
  }

  async expectErrorVisible() {
    await expect(this.errorMessage).toBeVisible();
  }
}
