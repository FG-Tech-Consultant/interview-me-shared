import { type Locator, type Page, expect } from '@playwright/test';

/**
 * 2026-05-06 PM feedback #5 (gap A) — POM for the post-signup CPF
 * capture page. Mirrors the inline-checksum UX from RegisterPage so
 * tests can assert the same green check / red X icons appear here.
 */
export class CompleteProfilePage {
  readonly page: Page;
  readonly pageTitle: Locator;
  readonly cpfInput: Locator;
  readonly cpfValidIcon: Locator;
  readonly cpfInvalidIcon: Locator;
  readonly submitButton: Locator;

  constructor(page: Page) {
    this.page = page;
    this.pageTitle = page.getByText('One last step');
    this.cpfInput = page.getByTestId('complete-profile-cpf-input');
    this.cpfValidIcon = page.getByTestId('complete-profile-cpf-valid-icon');
    this.cpfInvalidIcon = page.getByTestId('complete-profile-cpf-invalid-icon');
    this.submitButton = page.getByTestId('complete-profile-submit-button');
  }

  async goto() {
    await this.page.goto('account/complete-profile');
  }

  async submit(cpf: string) {
    await this.cpfInput.fill(cpf);
    await this.submitButton.click();
  }

  async expectPageLoaded() {
    await expect(this.pageTitle).toBeVisible();
    await expect(this.cpfInput).toBeVisible();
    await expect(this.submitButton).toBeVisible();
  }
}
