import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for the COMPANY_ADMIN job postings list at
 * `/interviewme-app/company/jobs`.
 *
 * Backed by data-testids defined in
 * `frontend/src/pages/JobPostingListPage.tsx`:
 *   - `jobs-quick-filters`         — quick-filter chip group container
 *   - `filter-{group}-{value}`     — individual filter chip
 *                                    (groups: status / workModel / level)
 *   - `filter-clear-all`           — reset chip filters
 *   - `filter-result-count`        — "X of Y" caption
 *   - `filter-empty-state`         — table empty-state copy
 *   - `job-row-{id}`               — per-job table row
 *   - `linkedin-draft-row-{id}`    — LinkedIn draft icon (status=ACTIVE)
 *   - `job-metrics-{id}`           — engagement chips block in row
 *   - `job-metrics-visits-{id}`    — visits chip
 *   - `job-metrics-interviews-{id}`— interviews chip
 *   - `job-metrics-applications-{id}` — applications chip
 *
 * The "Create Job" button has no data-testid (PR opportunity), so this POM
 * exposes it via accessible role+name.
 */
export class JobsListPage {
  readonly page: Page;

  readonly heading: Locator;
  readonly createBtn: Locator;
  readonly tableHeaders: Locator;
  readonly emptyState: Locator;
  readonly quickFilters: Locator;
  readonly clearAllBtn: Locator;
  readonly resultCount: Locator;
  readonly filterEmptyState: Locator;

  // Filter group accessors
  readonly statusChip: (value: string) => Locator;
  readonly workModelChip: (value: string) => Locator;
  readonly levelChip: (value: string) => Locator;

  // Per-row accessors
  readonly row: (id: number) => Locator;
  readonly metricsBlock: (id: number) => Locator;
  readonly metricsVisits: (id: number) => Locator;
  readonly metricsInterviews: (id: number) => Locator;
  readonly metricsApplications: (id: number) => Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: /job postings/i });
    this.createBtn = page.getByRole('button', { name: /^create job$/i });
    this.tableHeaders = page.locator('thead th');
    this.emptyState = page.getByText(/no job postings yet/i);
    this.quickFilters = page.getByTestId('jobs-quick-filters');
    this.clearAllBtn = page.getByTestId('filter-clear-all');
    this.resultCount = page.getByTestId('filter-result-count');
    this.filterEmptyState = page.getByTestId('filter-empty-state');

    this.statusChip = (v: string) => page.getByTestId(`filter-status-${v}`);
    this.workModelChip = (v: string) => page.getByTestId(`filter-workModel-${v}`);
    this.levelChip = (v: string) => page.getByTestId(`filter-level-${v}`);

    this.row = (id: number) => page.getByTestId(`job-row-${id}`);
    this.metricsBlock = (id: number) => page.getByTestId(`job-metrics-${id}`);
    this.metricsVisits = (id: number) => page.getByTestId(`job-metrics-visits-${id}`);
    this.metricsInterviews = (id: number) => page.getByTestId(`job-metrics-interviews-${id}`);
    this.metricsApplications = (id: number) =>
      page.getByTestId(`job-metrics-applications-${id}`);
  }

  async goto(): Promise<void> {
    await this.page.goto('company/jobs');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectLoaded(): Promise<void> {
    await expect(this.heading).toBeVisible();
  }

  async expectRowVisible(id: number): Promise<void> {
    await expect(this.row(id)).toBeVisible();
  }

  async expectRowAbsent(id: number): Promise<void> {
    await expect(this.row(id)).toHaveCount(0);
  }

  async clickCreate(): Promise<void> {
    await this.createBtn.click();
  }
}
