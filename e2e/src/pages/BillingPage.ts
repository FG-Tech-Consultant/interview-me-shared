import { type Locator, type Page, expect } from '@playwright/test';

export class BillingPage {
  readonly page: Page;
  readonly heading: Locator;
  readonly currentBalance: Locator;
  readonly freeTierQuotas: Locator;
  readonly transactionHistory: Locator;
  readonly typeFilter: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: 'Billing' });
    this.currentBalance = page.getByText('Current Balance');
    this.freeTierQuotas = page.getByText('Free Tier Quotas');
    this.transactionHistory = page.getByText('Transaction History');
    this.typeFilter = page.getByLabel('Type');
  }

  async goto() {
    await this.page.goto('billing');
  }

  async expectLoaded() {
    await expect(this.heading).toBeVisible();
  }

  async expectBalanceVisible() {
    await expect(this.currentBalance).toBeVisible();
  }

  async expectQuotasVisible() {
    await expect(this.freeTierQuotas).toBeVisible();
  }

  async expectTransactionHistoryVisible() {
    await expect(this.transactionHistory).toBeVisible();
  }
}
