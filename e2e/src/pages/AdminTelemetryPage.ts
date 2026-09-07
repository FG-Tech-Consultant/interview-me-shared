import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Spec 049 — admin LLM telemetry & cost analytics dashboard (/admin/telemetry).
 *
 * Platform-ADMIN only. Locators favour `data-testid` here because the page is a
 * dense grid of numeric tiles whose visible text is data-dependent — role/text
 * selectors would bind to values that legitimately change between runs.
 */
export class AdminTelemetryPage {
  readonly page: Page;

  readonly root: Locator;
  readonly heading: Locator;

  // Disclaimers
  readonly estimateNote: Locator;
  readonly unpricedWarning: Locator;

  // KPI tiles
  readonly totalCostKpi: Locator;
  readonly conversationsKpi: Locator;
  readonly costPerConversationKpi: Locator;
  readonly costPerQuestionKpi: Locator;
  readonly totalTokensKpi: Locator;
  readonly tokensPerConversationKpi: Locator;

  // Panels & tables
  readonly distribution: Locator;
  readonly mostExpensive: Locator;
  readonly cheapest: Locator;
  readonly byModelTable: Locator;
  readonly byKindTable: Locator;
  readonly conversationsTable: Locator;

  // Controls
  readonly periodGroup: Locator;
  readonly kindFilter: Locator;
  readonly modelFilter: Locator;
  readonly exportCsvButton: Locator;
  readonly refreshButton: Locator;

  readonly detailDialog: Locator;

  constructor(page: Page) {
    this.page = page;

    this.root = page.getByTestId('telemetry-page');
    this.heading = page.getByRole('heading', { level: 4 });

    this.estimateNote = page.getByTestId('telemetry-estimate-note');
    this.unpricedWarning = page.getByTestId('telemetry-unpriced-warning');

    this.totalCostKpi = page.getByTestId('kpi-total-cost');
    this.conversationsKpi = page.getByTestId('kpi-conversations');
    this.costPerConversationKpi = page.getByTestId('kpi-cost-per-conversation');
    this.costPerQuestionKpi = page.getByTestId('kpi-cost-per-question');
    this.totalTokensKpi = page.getByTestId('kpi-total-tokens');
    this.tokensPerConversationKpi = page.getByTestId('kpi-tokens-per-conversation');

    this.distribution = page.getByTestId('telemetry-distribution');
    this.mostExpensive = page.getByTestId('telemetry-most-expensive');
    this.cheapest = page.getByTestId('telemetry-cheapest');
    this.byModelTable = page.getByTestId('telemetry-by-model');
    this.byKindTable = page.getByTestId('telemetry-by-kind');
    this.conversationsTable = page.getByTestId('telemetry-conversations');

    this.periodGroup = page.getByTestId('telemetry-period');
    this.kindFilter = page.getByTestId('telemetry-filter-kind');
    this.modelFilter = page.getByTestId('telemetry-filter-model');
    this.exportCsvButton = page.getByTestId('telemetry-export-csv');
    this.refreshButton = page.getByTestId('telemetry-refresh');

    this.detailDialog = page.getByTestId('telemetry-detail-dialog');
  }

  async goto(): Promise<void> {
    await this.page.goto('admin/telemetry');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async selectPeriod(days: 7 | 30 | 90 | 365): Promise<void> {
    await this.page.getByTestId(`telemetry-period-${days}`).click();
  }

  /** Opens the drill-down for a conversation row by session id. */
  async openConversation(sessionId: number): Promise<void> {
    await this.page.getByTestId(`telemetry-conversation-${sessionId}`).click();
    await expect(this.detailDialog).toBeVisible();
  }

  async expectPageLoaded(): Promise<void> {
    await expect(this.root).toBeVisible({ timeout: 30_000 });
    await expect(this.totalCostKpi).toBeVisible();
  }

  /** The estimate caveat is a product requirement, not decoration — pin it. */
  async expectEstimateDisclaimerVisible(): Promise<void> {
    await expect(this.estimateNote).toBeVisible();
  }

  async expectKpisVisible(): Promise<void> {
    await expect(this.totalCostKpi).toBeVisible();
    await expect(this.conversationsKpi).toBeVisible();
    await expect(this.costPerConversationKpi).toBeVisible();
    await expect(this.costPerQuestionKpi).toBeVisible();
    await expect(this.totalTokensKpi).toBeVisible();
    await expect(this.tokensPerConversationKpi).toBeVisible();
  }

  async expectBreakdownsVisible(): Promise<void> {
    await expect(this.distribution).toBeVisible();
    await expect(this.byModelTable).toBeVisible();
    await expect(this.byKindTable).toBeVisible();
    await expect(this.conversationsTable).toBeVisible();
  }
}
