import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for /m/:companySlug/:hmSlug (spec 030 — public Hiring Manager
 * profile page).
 *
 * Subpath rule: relative paths only. URL assertions match the
 * `/interviewme-app/m/...` shape.
 */
export class PublicHiringManagerPage {
  readonly page: Page;
  readonly body: Locator;
  readonly hero: Locator;
  readonly heroName: Locator;
  readonly heroRole: Locator;
  readonly bio: Locator;
  readonly links: Locator;
  readonly openJobs: Locator;
  readonly notFound: Locator;
  readonly directMessageCta: Locator;
  readonly directMessageModal: Locator;

  constructor(page: Page) {
    this.page = page;
    this.body = page.getByTestId('public-hm-body');
    this.hero = page.getByTestId('public-hm-hero');
    this.heroName = page.getByTestId('public-hm-name');
    this.heroRole = page.getByTestId('public-hm-role');
    this.bio = page.getByTestId('public-hm-bio');
    this.links = page.getByTestId('public-hm-links');
    this.openJobs = page.getByTestId('public-hm-open-jobs');
    this.notFound = page.getByTestId('public-hm-not-found');
    this.directMessageCta = page.getByTestId('hm-direct-message-cta');
    this.directMessageModal = page.getByTestId('hm-direct-message-modal');
  }

  async goto(companySlug: string, hmSlug: string): Promise<void> {
    await this.page.goto(`m/${companySlug}/${hmSlug}`);
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectVisible(): Promise<void> {
    await expect(this.body).toBeVisible();
    await expect(this.hero).toBeVisible();
  }

  async expectNotFound(): Promise<void> {
    await expect(this.notFound).toBeVisible();
  }

  async clickDirectMessage(): Promise<void> {
    await this.directMessageCta.click();
  }

  async expectModalOpen(): Promise<void> {
    await expect(this.directMessageModal).toBeVisible();
  }

  async expectOnPublicUrl(): Promise<void> {
    await expect(this.page).toHaveURL(/\/interviewme-app\/m\/.+\/.+/);
  }

  openJobLink(slug: string): Locator {
    return this.page.getByTestId(`public-hm-open-job-${slug}`);
  }
}
