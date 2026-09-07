import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Public job posting page (`/interviewme-app/jobs/{companySlug}/{jobSlug}`).
 *
 * Surfaces the job header, hiring manager card (when linked), JobFitFromProfileBanner
 * (the "Test my fit" CTA + post-score bucket-conditional CTAs), the JobFitChatWidget
 * launcher, and the apply dialog. Tests for the fit-test dialog auto-close +
 * bucket CTA wiring use this POM as their navigation entry point.
 */
export class PublicJobPage {
  readonly page: Page;
  readonly body: Locator;
  readonly title: Locator;
  readonly applyTopCta: Locator;
  readonly applyBottomCta: Locator;
  readonly applyDialog: Locator;
  // Bug fix 2026-05-09 — logged-in candidate "Apply with my profile" CTA
  // inside JobApplyDialog. Hidden for anonymous + COMPANY_ADMIN users.
  readonly applyWithProfileCta: Locator;
  readonly applyWithProfileBlock: Locator;
  readonly applyAppliedBanner: Locator;

  // JobFitFromProfileBanner surfaces (Wave 30.3 / v1.59.x)
  readonly fitBanner: Locator;
  readonly fitTestOpenButton: Locator;
  readonly fitScoreBadge: Locator;
  readonly fitBannerCtas: Locator;
  readonly fitBannerCtaPrimary: Locator;
  readonly fitBannerCtaSecondary: Locator;

  // Hero / metadata surfaces (Wave 33 + Spec 030)
  readonly header: Locator;
  readonly hero: Locator;
  readonly companyLogo: Locator;
  readonly companyLink: Locator;
  readonly companyTagline: Locator;
  readonly heroBanner: Locator;

  // Section locators
  readonly descriptionHeading: Locator;
  readonly requirementsHeading: Locator;
  readonly benefits: Locator;
  readonly hiringManagerCard: Locator;
  readonly hiringManagerCta: Locator;

  // Transparency panel
  readonly transparencyPanel: Locator;
  readonly transparencyScore: Locator;
  readonly transparencyTransparentChip: Locator;

  constructor(page: Page) {
    this.page = page;
    this.body = page.getByTestId('public-job-body');
    this.title = page.getByTestId('public-job-title');
    this.applyTopCta = page.getByTestId('public-job-apply-cta');
    this.applyBottomCta = page.getByTestId('public-job-apply-cta-bottom');
    this.applyDialog = page.getByTestId('job-apply-dialog');
    this.applyWithProfileCta = page.getByTestId('job-apply-with-profile-cta');
    this.applyWithProfileBlock = page.getByTestId('job-apply-with-profile-block');
    this.applyAppliedBanner = page.getByTestId('public-job-applied-banner');

    this.fitBanner = page.getByTestId('job-fit-from-profile-banner');
    this.fitTestOpenButton = page.getByTestId('job-fit-test-open');
    this.fitScoreBadge = page.getByTestId('job-fit-score-badge').first();
    this.fitBannerCtas = page.getByTestId('job-fit-banner-ctas');
    this.fitBannerCtaPrimary = page.getByTestId('job-fit-banner-cta-primary');
    this.fitBannerCtaSecondary = page.getByTestId('job-fit-banner-cta-secondary');

    this.header = page.getByTestId('public-job-header');
    this.hero = page.getByTestId('public-job-header');
    this.companyLogo = page.getByTestId('public-job-company-logo');
    this.companyLink = page.getByTestId('public-job-company-link');
    this.companyTagline = page.getByTestId('public-job-company-tagline');
    this.heroBanner = page.getByTestId('public-job-hero-banner');

    this.descriptionHeading = page.getByTestId('public-job-section-description');
    this.requirementsHeading = page.getByTestId('public-job-requirements');
    this.benefits = page.getByTestId('public-job-benefits');
    this.hiringManagerCard = page.getByTestId('job-hiring-manager-card');
    this.hiringManagerCta = page.getByTestId('job-hiring-manager-card-cta');

    this.transparencyPanel = page.getByTestId('transparency-panel');
    this.transparencyScore = page.getByTestId('transparency-panel-score');
    this.transparencyTransparentChip = page.getByTestId(
      'transparency-panel-transparent-chip',
    );
  }

  /**
   * Navigate to the canonical two-segment public job URL.
   * Both arguments are URL-safe slugs (lowercase, dash-separated).
   */
  async goto(companySlug: string, jobSlug: string): Promise<void> {
    await this.page.goto(`jobs/${companySlug}/${jobSlug}`);
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectLoaded(): Promise<void> {
    await expect(this.body).toBeVisible({ timeout: 10_000 });
    await expect(this.title).toBeVisible();
  }

  async expectFitBannerVisible(): Promise<void> {
    await expect(this.fitBanner).toBeVisible({ timeout: 10_000 });
    await expect(this.fitTestOpenButton).toBeVisible();
  }

  /** Click the "Test my fit" / "Fazer teste de fit" button to open the dialog. */
  async openFitTestDialog(): Promise<void> {
    await this.fitTestOpenButton.scrollIntoViewIfNeeded();
    await this.fitTestOpenButton.click();
  }

  /**
   * Returns the visible label of the open-fit-test button. Used to assert
   * pre-score "Test my fit" vs post-score "Test again" / "Testar novamente".
   */
  async openButtonLabel(): Promise<string> {
    return ((await this.fitTestOpenButton.textContent()) ?? '').trim();
  }

  async expectScoreBadgeVisible(): Promise<void> {
    // Banner re-renders the badge once the dialog auto-closes.
    await expect(this.fitScoreBadge).toBeVisible({ timeout: 10_000 });
  }

  async expectBannerCtasVisible(): Promise<void> {
    await expect(this.fitBannerCtas).toBeVisible({ timeout: 10_000 });
    await expect(this.fitBannerCtaPrimary).toBeVisible();
  }
}
