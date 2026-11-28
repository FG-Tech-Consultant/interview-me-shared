import { Locator, Page, expect } from '@playwright/test';

/**
 * Spec 039 — POM for the public legal surface: /legal/terms, /legal/privacy
 * and /legal/forget-me. All paths are relative (subpath deployment rule).
 */
export class LegalPage {
  readonly page: Page;
  readonly termsRoot: Locator;
  readonly privacyRoot: Locator;
  readonly forgetMeRoot: Locator;
  readonly forgetMeLink: Locator;
  readonly forgetMeSubmit: Locator;
  readonly forgetMeConfirm: Locator;
  readonly forgetMeResult: Locator;

  constructor(page: Page) {
    this.page = page;
    this.termsRoot = page.getByTestId('legal-terms-page');
    this.privacyRoot = page.getByTestId('legal-privacy-page');
    this.forgetMeRoot = page.getByTestId('legal-forget-me-page');
    this.forgetMeLink = page.getByTestId('legal-forget-me-link');
    this.forgetMeSubmit = page.getByTestId('forget-me-submit');
    this.forgetMeConfirm = page.getByTestId('forget-me-confirm');
    this.forgetMeResult = page.getByTestId('forget-me-result');
  }

  async gotoTerms(): Promise<void> {
    await this.page.goto('legal/terms');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async gotoPrivacy(): Promise<void> {
    await this.page.goto('legal/privacy');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async gotoForgetMe(): Promise<void> {
    await this.page.goto('legal/forget-me');
    await this.page.waitForLoadState('domcontentloaded');
  }

  /** Sets the locale BEFORE first visiting a legal page (origin needed for localStorage). */
  async switchLanguageInit(code: 'en' | 'pt-BR' | 'es'): Promise<void> {
    await this.page.goto('./');
    await this.page.evaluate((lng) => localStorage.setItem('i18nextLng', lng), code);
  }

  async switchLanguage(code: 'en' | 'pt-BR' | 'es'): Promise<void> {
    await this.page.evaluate((lng) => localStorage.setItem('i18nextLng', lng), code);
    await this.page.reload();
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectTermsHeading(text: string): Promise<void> {
    await expect(this.page.getByRole('heading', { name: text, level: 1 })).toBeVisible();
  }

  async expectPrivacyHeading(text: string): Promise<void> {
    await expect(this.page.getByRole('heading', { name: text, level: 1 })).toBeVisible();
  }
}
