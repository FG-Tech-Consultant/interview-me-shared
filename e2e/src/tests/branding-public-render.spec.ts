import { test, expect, type BrowserContext } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
  createJobPostingViaAPI,
  getCompanyProfile,
} from '../utils/helpers';
import { CustomizeBrandingDialog } from '../pages/CustomizeBrandingDialog';
import { PublicJobPage } from '../pages/PublicJobPage';

/**
 * End-to-end branding round-trip: COMPANY_ADMIN customizes the brand color
 * via the dialog → an anonymous visitor on the public job page sees that
 * brand reflected in the JobFitFromProfileBanner.
 *
 * This complements `branding-deep-render.spec.ts` (which seeds branding
 * directly via the PUT /company/profile API). This spec exercises the *UI*
 * path that real customers take — saving through CustomizeBrandingDialog —
 * so that any regression in the dialog→backend→public-render chain is
 * caught even if the API helper continues to work.
 *
 * The banner styling pre-fix was hard-coded MUI `success` / green; post-fix
 * it derives from `theme.palette.primary` via BrandedThemeProvider. We
 * assert the rendered borderLeft color contains the brand RGB fragment.
 */

const BRAND_HEX = '#0D47A1'; // R=13, G=71, B=161 — brand-blue
const BRAND_RGB_FRAGMENT = '13, 71, 161';
const DEFAULT_GREEN_RGB_FRAGMENT = /rgb\(\s*46,\s*125,\s*50/; // MUI success.main

test.describe('Branding round-trip — dialog Save → public job render', () => {
  test('admin saves brand via dialog → anonymous public job page reflects brand on JobFitFromProfileBanner', async ({
    page,
    request,
    browser,
  }) => {
    // 1) Register company admin + authed page.
    const admin = await registerCompanyAdminViaAPI(request, 'brand-public');
    test.skip(!admin.token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    // 2) Save the brand color through the actual dialog UI (not the
    // PUT helper). This is the customer-facing path.
    const dialog = new CustomizeBrandingDialog(page);
    await dialog.open();
    await dialog.fillBrandColor(BRAND_HEX);
    await expect(dialog.brandColorHex).toHaveValue(BRAND_HEX);
    await expect(dialog.saveButton).toBeEnabled();
    await dialog.save();
    await dialog.expectClosed();

    // 3) Resolve the company slug + create a job to view publicly. We use
    // the API for the job posting because the JobCreateWizard is out of
    // scope for this spec — the goal is to exercise the public RENDER, not
    // job authoring.
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    expect(companySlug, 'company slug must be populated').toBeTruthy();

    const job = await createJobPostingViaAPI(request, admin.token);
    expect(job.slug).toBeTruthy();

    // 4) Visit the public job page in a FRESH, anonymous browser context
    // — this guarantees no leftover JWT / storage state and proves the
    // brand color is served via the public API, not via the admin token.
    const anonContext: BrowserContext = await browser.newContext();
    const anonPage = await anonContext.newPage();
    try {
      const publicJob = new PublicJobPage(anonPage);
      await publicJob.goto(companySlug, job.slug);
      await publicJob.expectLoaded();
      await publicJob.expectFitBannerVisible();

      // 5) Assert the JobFitFromProfileBanner picks up the brand. Banner is
      // wrapped in BrandedThemeProvider on the public job page; its
      // borderLeft and bg tint derive from theme.palette.primary.
      const fitBorder = await publicJob.fitBanner.evaluate(
        (el) => window.getComputedStyle(el).borderLeftColor,
      );
      expect(
        fitBorder,
        'JobFitFromProfileBanner borderLeft must reflect saved brand color',
      ).toContain(BRAND_RGB_FRAGMENT);

      const fitBg = await publicJob.fitBanner.evaluate(
        (el) => window.getComputedStyle(el).backgroundColor,
      );
      expect(
        fitBg,
        'JobFitFromProfileBanner background must be tinted with the brand color',
      ).toContain(BRAND_RGB_FRAGMENT);

      // 6) Negative assertion — the banner MUST NOT be using the legacy
      // hardcoded MUI `success.main` palette. This is the v1.58.x leak
      // signature that motivated the brand-aware refactor; if a future
      // change re-introduces a green hardcode, this catches it directly.
      expect(
        fitBorder,
        'JobFitFromProfileBanner must not fall back to default MUI success.main green',
      ).not.toMatch(DEFAULT_GREEN_RGB_FRAGMENT);
      expect(fitBg).not.toMatch(DEFAULT_GREEN_RGB_FRAGMENT);
    } finally {
      await anonContext.close();
    }
  });
});
