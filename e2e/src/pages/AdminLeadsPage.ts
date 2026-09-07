import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for /company/leads (CompanyLeadsPage).
 *
 * NOTE: the current frontend route is `/company/leads`, NOT `/admin/leads`.
 * The page is rendered inside ProtectedRoute (authed users) but is NOT
 * RequireAdmin-wrapped — leads belong to the COMPANY_ADMIN's tenant and
 * the API filters by tenant_id. The POM is named AdminLeadsPage because
 * the page is part of the admin-style company-management surface and the
 * task brief refers to it as such.
 *
 * Mirrors data-testid attributes from
 *   src/frontend/src/pages/CompanyLeadsPage.tsx
 */
export class AdminLeadsPage {
  readonly page: Page;
  readonly heading: Locator;
  readonly count: Locator;
  readonly filter: Locator;
  readonly filterAll: Locator;
  readonly filterSubmitted: Locator;
  readonly filterShortlisted: Locator;
  readonly drawer: Locator;
  readonly drawerStatusControl: Locator;
  readonly drawerStatusSelect: Locator;
  readonly drawerStatusError: Locator;
  readonly drawerTranscript: Locator;
  readonly drawerTranscriptEmpty: Locator;
  readonly drawerTranscriptError: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { level: 4 });
    this.count = page.getByTestId('company-leads-count');
    this.filter = page.getByTestId('company-leads-filter');
    this.filterAll = page.getByTestId('company-leads-filter-all');
    this.filterSubmitted = page.getByTestId('company-leads-filter-submitted');
    this.filterShortlisted = page.getByTestId('company-leads-filter-shortlisted');
    this.drawer = page.getByTestId('company-lead-drawer');
    this.drawerStatusControl = page.getByTestId('lead-drawer-status-control');
    this.drawerStatusSelect = page.getByTestId('lead-drawer-status-select');
    this.drawerStatusError = page.getByTestId('lead-drawer-status-error');
    this.drawerTranscript = page.getByTestId('lead-drawer-transcript');
    this.drawerTranscriptEmpty = page.getByTestId('lead-drawer-transcript-empty');
    this.drawerTranscriptError = page.getByTestId('lead-drawer-transcript-error');
  }

  async goto(): Promise<void> {
    await this.page.goto('company/leads');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectLoaded(): Promise<void> {
    // The heading uses the i18n string `leads.title` so we rely on h4 + filter
    // to confirm we landed on the page (and weren't bounced).
    await expect(this.heading).toBeVisible({ timeout: 10_000 });
    await expect(this.filter).toBeVisible({ timeout: 10_000 });
  }

  async expectOnLeadsUrl(): Promise<void> {
    await expect(this.page).toHaveURL(/\/interviewme-app\/company\/leads/);
  }

  /** All lead cards rendered in the list (data-testid="company-lead-card-*"). */
  cards(): Locator {
    return this.page.locator('[data-testid^="company-lead-card-"]');
  }

  fitChip(leadId: number | string): Locator {
    return this.page.getByTestId(`company-lead-fit-${leadId}`);
  }

  async openCardByIndex(index: number): Promise<void> {
    const card = this.cards().nth(index);
    await card.click();
    await expect(this.drawer).toBeVisible({ timeout: 5_000 });
  }

  async closeDrawer(): Promise<void> {
    // The drawer is dismissed by clicking the close icon button or pressing Esc.
    await this.page.keyboard.press('Escape');
    await expect(this.drawer).toBeHidden({ timeout: 5_000 });
  }
}
