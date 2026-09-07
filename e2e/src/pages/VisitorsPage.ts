import { type Locator, type Page, expect } from '@playwright/test';

export class VisitorsPage {
  readonly page: Page;

  // Page heading
  readonly heading: Locator;
  readonly subtitle: Locator;

  // Stat Cards
  readonly profileViewsStat: Locator;
  readonly totalVisitorsStat: Locator;
  readonly chatVisitorsStat: Locator;

  // Visitors Table
  readonly visitorsTable: Locator;
  readonly nameColumn: Locator;
  readonly companyColumn: Locator;
  readonly roleColumn: Locator;
  readonly dateColumn: Locator;
  readonly sessionsColumn: Locator;
  readonly messagesColumn: Locator;
  readonly contactColumn: Locator;
  readonly actionsColumn: Locator;

  // Empty state
  readonly emptyAlert: Locator;

  // Reveal dialog
  readonly revealDialogTitle: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: 'Visitors' });
    this.subtitle = page.getByText('People who visited your public profile');

    // Stat cards
    this.profileViewsStat = page.getByText('Profile Views');
    this.totalVisitorsStat = page.getByText('Total Visitors');
    this.chatVisitorsStat = page.getByText('Interviewed You');

    // Table
    this.visitorsTable = page.locator('table');
    this.nameColumn = page.getByRole('columnheader', { name: 'Name' });
    this.companyColumn = page.getByRole('columnheader', { name: 'Company' });
    this.roleColumn = page.getByRole('columnheader', { name: 'Role' });
    this.dateColumn = page.getByRole('columnheader', { name: 'Date' });
    this.sessionsColumn = page.getByRole('columnheader', { name: 'Sessions' });
    this.messagesColumn = page.getByRole('columnheader', { name: 'Messages' });
    this.contactColumn = page.getByRole('columnheader', { name: 'Contact' });
    this.actionsColumn = page.getByRole('columnheader', { name: 'Actions' });

    // Empty state
    this.emptyAlert = page.getByRole('alert');

    // Reveal dialog
    this.revealDialogTitle = page.getByText('Reveal Visitor Info?');
  }

  async goto(): Promise<void> {
    await this.page.goto('visitors');
  }

  async expectPageLoaded(): Promise<void> {
    await expect(this.heading).toBeVisible();
  }

  async expectStatsVisible(): Promise<void> {
    await expect(this.profileViewsStat).toBeVisible();
    await expect(this.totalVisitorsStat).toBeVisible();
    await expect(this.chatVisitorsStat).toBeVisible();
  }

  async expectTableColumnsVisible(): Promise<void> {
    await expect(this.nameColumn).toBeVisible();
    await expect(this.companyColumn).toBeVisible();
    await expect(this.roleColumn).toBeVisible();
  }

  getRevealInfoButtons(): Locator {
    return this.page.getByRole('button', { name: 'Reveal Info' });
  }

  getVisitorRows(): Locator {
    return this.visitorsTable.locator('tbody tr');
  }
}
