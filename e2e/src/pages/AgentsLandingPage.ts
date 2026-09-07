import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for /agents (spec 032 — Smithery + agents landing).
 *
 * Subpath rule: `goto()` uses the relative path `agents` (no leading slash)
 * so Playwright resolves it against the configured baseURL which already
 * includes the `/interviewme-app/` prefix.
 */
export class AgentsLandingPage {
  readonly page: Page;
  readonly root: Locator;
  readonly heroSection: Locator;
  readonly heroTitle: Locator;
  readonly heroSubtitle: Locator;
  readonly heroCtaPrimary: Locator;
  readonly heroCtaSecondary: Locator;
  readonly whyUsSection: Locator;
  readonly whyUsCards: Locator;
  readonly toolsSection: Locator;
  readonly toolsTitle: Locator;
  readonly toolCards: Locator;
  readonly comingSoonBadges: Locator;
  readonly footer: Locator;
  readonly footerSmithery: Locator;
  readonly backLink: Locator;

  constructor(page: Page) {
    this.page = page;
    this.root = page.getByTestId('agents-page');
    this.heroSection = page.getByTestId('agents-hero');
    this.heroTitle = page.getByTestId('agents-hero-title');
    this.heroSubtitle = page.getByTestId('agents-hero-subtitle');
    this.heroCtaPrimary = page.getByTestId('agents-hero-cta-primary');
    this.heroCtaSecondary = page.getByTestId('agents-hero-cta-secondary');
    this.whyUsSection = page.getByTestId('agents-why-us');
    this.whyUsCards = page.locator('[data-testid^="agents-why-card-"]');
    this.toolsSection = page.getByTestId('agents-tools-list');
    this.toolsTitle = page.getByTestId('agents-tools-title');
    this.toolCards = page.locator('[data-testid^="agents-tool-card-"]');
    this.comingSoonBadges = page.locator(
      '[data-testid^="agents-tool-badge-coming-soon-"]',
    );
    this.footer = page.getByTestId('agents-footer');
    this.footerSmithery = page.getByTestId('agents-footer-smithery');
    this.backLink = page.getByTestId('agents-back-link');
  }

  async goto() {
    await this.page.goto('agents');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectPageLoaded() {
    await expect(this.root).toBeVisible();
    await expect(this.heroSection).toBeVisible();
    await expect(this.whyUsSection).toBeVisible();
    await expect(this.toolsSection).toBeVisible();
    await expect(this.footer).toBeVisible();
  }

  async expectAllSectionsRendered() {
    await expect(this.heroTitle).toBeVisible();
    await expect(this.heroCtaPrimary).toBeVisible();
    await expect(this.heroCtaSecondary).toBeVisible();
    await expect(this.whyUsCards).toHaveCount(3);
    await expect(this.toolsTitle).toBeVisible();
  }

  async expectToolCount(count: number) {
    await expect(this.toolCards).toHaveCount(count);
  }

  async expectComingSoonBadgesPresent() {
    // At least one tool ships with a "Coming soon" badge until backend ships.
    const badgeCount = await this.comingSoonBadges.count();
    expect(badgeCount).toBeGreaterThan(0);
  }

  toolCard(name: string): Locator {
    return this.page.getByTestId(`agents-tool-card-${name}`);
  }

  toolCta(name: string): Locator {
    return this.page.getByTestId(`agents-tool-cta-${name}`);
  }

  async expectMailtoBridge(toolName: string) {
    const cta = this.toolCta(toolName);
    await expect(cta).toBeVisible();
    const href = await cta.getAttribute('href');
    expect(href).toBeTruthy();
    expect(href).toMatch(/^mailto:tech\.fernando\.gomes@gmail\.com\?/);
    expect(href).toContain('subject=');
  }
}
