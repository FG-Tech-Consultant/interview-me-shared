import { type Locator, type Page, expect } from '@playwright/test';

export class AdminPage {
  readonly page: Page;

  // Page heading
  readonly heading: Locator;
  readonly subtitle: Locator;

  // Global Stats Cards
  readonly totalAccountsStat: Locator;
  readonly totalProfileViewsStat: Locator;
  readonly totalVisitorsStat: Locator;
  readonly totalInterviewsStat: Locator;

  // Accounts section
  readonly accountsHeading: Locator;
  readonly accountsTable: Locator;
  readonly accountNameColumn: Locator;
  readonly accountEmailColumn: Locator;
  readonly accountPlanColumn: Locator;
  readonly accountPublicProfileColumn: Locator;

  // Visitors section
  readonly visitorsHeading: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: 'Admin Panel' });
    this.subtitle = page.getByText('Visitor analytics across all profiles');

    // Stats cards use the label text from admin.json
    this.totalAccountsStat = page.getByText('Total Accounts');
    this.totalProfileViewsStat = page.getByText('Total Profile Views');
    this.totalVisitorsStat = page.getByText('Total Visitors');
    this.totalInterviewsStat = page.getByText('Total Interviews');

    // Accounts section
    this.accountsHeading = page.getByRole('heading', { name: 'Registered Accounts' });
    this.accountsTable = page.locator('table').first();
    this.accountNameColumn = page.getByRole('columnheader', { name: 'Name' });
    this.accountEmailColumn = page.getByRole('columnheader', { name: 'Email' });
    this.accountPlanColumn = page.getByRole('columnheader', { name: /Plan/ });
    this.accountPublicProfileColumn = page.getByRole('columnheader', { name: 'Public Profile' });

    // Visitors section
    this.visitorsHeading = page.getByRole('heading', { name: 'All Visitors' });
  }

  async goto(): Promise<void> {
    await this.page.goto('admin');
  }

  async expectPageLoaded(): Promise<void> {
    await expect(this.heading).toBeVisible();
  }

  async expectStatsCardsVisible(): Promise<void> {
    await expect(this.totalAccountsStat).toBeVisible();
    await expect(this.totalProfileViewsStat).toBeVisible();
    await expect(this.totalVisitorsStat).toBeVisible();
    await expect(this.totalInterviewsStat).toBeVisible();
  }

  async expectAccountsTableVisible(): Promise<void> {
    await expect(this.accountsHeading).toBeVisible();
    await expect(this.accountsTable).toBeVisible();
    await expect(this.accountNameColumn).toBeVisible();
    await expect(this.accountEmailColumn).toBeVisible();
    await expect(this.accountPlanColumn).toBeVisible();
    await expect(this.accountPublicProfileColumn).toBeVisible();
  }

  async getPublicProfileLinks(): Promise<Locator> {
    return this.accountsTable.getByRole('link');
  }
}
