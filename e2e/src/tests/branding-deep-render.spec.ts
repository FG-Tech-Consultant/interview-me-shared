import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  setBranding,
  getCompanyProfile,
} from '../utils/helpers';

/**
 * Wave 30.3 — brand color deep-render verification.
 *
 * Wave 27 only applied brandColor to a few accents (chat header, hero borderTop).
 * Wave 30.3 wraps PublicJobPage and PublicCompanyPage in a BrandedThemeProvider,
 * tints the body bg with rgba(brand, 0.06), and adds borderLeft accents on
 * section headings.
 *
 * These tests verify the rendered DOM picks up brandColor across surfaces
 * beyond the original Wave 27 accents.
 */

const TEST_BRAND = '#0D47A1'; // R=13, G=71, B=161
const TINT_RGB_FRAGMENT = '13, 71, 161';

test.describe('Wave 30.3 — brand color deep-render', () => {
  test('PublicJobPage body bg + section heading accent reflect brandColor', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'brand-deep-job');
    const { status } = await setBranding(request, admin.token, { brandColor: TEST_BRAND });
    test.skip(status === 0, 'PUT branding failed — DEV may be down');
    expect(status).toBeLessThan(300);

    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    expect(companySlug, 'company slug must be populated').toBeTruthy();

    const job = await createJobPostingViaAPI(request, admin.token);
    expect(job.slug).toBeTruthy();

    await page.goto(`jobs/${companySlug}/${job.slug}`);
    await page.waitForLoadState('domcontentloaded');

    const body = page.getByTestId('public-job-body');
    await expect(body).toBeVisible({ timeout: 10_000 });

    const bodyBg = await body.evaluate((el) => window.getComputedStyle(el).backgroundColor);
    expect(bodyBg, 'body bg should be tinted with brandColor RGB').toContain(TINT_RGB_FRAGMENT);

    const headingAccent = page.getByTestId('public-job-section-description');
    await expect(headingAccent).toBeVisible();
    const borderLeft = await headingAccent.evaluate((el) => window.getComputedStyle(el).borderLeftColor);
    expect(borderLeft, 'section heading borderLeft should be brandColor').toContain(TINT_RGB_FRAGMENT);

    // "Tem conta no Interview Me?" banner (JobFitFromProfileBanner) — anonymous
    // visitor sees this on every public job page. Its borderLeft + bg tint must
    // derive from theme.palette.primary, NOT the hardcoded MUI success/green.
    const fitBanner = page.getByTestId('job-fit-from-profile-banner');
    await expect(fitBanner).toBeVisible();
    const fitBannerBorder = await fitBanner.evaluate((el) => window.getComputedStyle(el).borderLeftColor);
    expect(fitBannerBorder, 'JobFitFromProfileBanner borderLeft should be brandColor').toContain(TINT_RGB_FRAGMENT);
    const fitBannerBg = await fitBanner.evaluate((el) => window.getComputedStyle(el).backgroundColor);
    expect(fitBannerBg, 'JobFitFromProfileBanner bg should be tinted with brandColor').toContain(TINT_RGB_FRAGMENT);
  });

  test('PublicCompanyPage body bg + about section accent reflect brandColor', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'brand-deep-co');
    const { status } = await setBranding(request, admin.token, {
      brandColor: TEST_BRAND,
      description: 'A company description so the about section is rendered.',
    });
    test.skip(status === 0, 'PUT branding failed');
    expect(status).toBeLessThan(300);

    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    expect(companySlug).toBeTruthy();

    await page.goto(`companies/${companySlug}`);
    await page.waitForLoadState('domcontentloaded');

    const body = page.getByTestId('public-company-body');
    await expect(body).toBeVisible({ timeout: 10_000 });
    const bodyBg = await body.evaluate((el) => window.getComputedStyle(el).backgroundColor);
    expect(bodyBg).toContain(TINT_RGB_FRAGMENT);

    const aboutHeading = page.getByTestId('public-company-section-about');
    await expect(aboutHeading).toBeVisible();
    const borderLeft = await aboutHeading.evaluate((el) => window.getComputedStyle(el).borderLeftColor);
    expect(borderLeft).toContain(TINT_RGB_FRAGMENT);
  });

  test('graceful fallback: when brandColor is null, body bg is grey #f5f5f5 and no accent', async ({ page, request }) => {
    // Register an admin and explicitly clear brandColor (null) so the page renders
    // without branding. The fallback bgcolor should be '#f5f5f5' and section
    // headings should NOT have a borderLeft.
    const admin = await registerCompanyAdminViaAPI(request, 'brand-deep-null');
    const { status } = await setBranding(request, admin.token, { brandColor: null });
    test.skip(status === 0, 'PUT branding failed');
    expect(status).toBeLessThan(300);

    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;

    const job = await createJobPostingViaAPI(request, admin.token);

    await page.goto(`jobs/${companySlug}/${job.slug}`);
    await page.waitForLoadState('domcontentloaded');

    const body = page.getByTestId('public-job-body');
    await expect(body).toBeVisible({ timeout: 10_000 });
    const bodyBg = await body.evaluate((el) => window.getComputedStyle(el).backgroundColor);
    // '#f5f5f5' resolves to rgb(245, 245, 245) computed.
    expect(bodyBg).toMatch(/rgb\(\s*245,\s*245,\s*245\s*\)/);

    const headingAccent = page.getByTestId('public-job-section-description');
    await expect(headingAccent).toBeVisible();
    const borderLeftWidth = await headingAccent.evaluate((el) => window.getComputedStyle(el).borderLeftWidth);
    // Without brand color, no borderLeft (computed default is '0px' or empty).
    expect(['0px', '', 'medium']).toContain(borderLeftWidth);
  });
});
