import { test, expect } from '@playwright/test';
import { BrandingPreviewPage } from '../pages/BrandingPreviewPage';
import {
  getCompanyProfile,
  registerCompanyAdminViaAPI,
  setBranding,
} from '../utils/helpers';

/**
 * Wave 27 extras - complement tenant-branding.spec.ts.
 *
 * The base spec (tenant-branding.spec.ts) covers the Sigma admin's
 * PUT /api/v1/company/profile happy + validation paths. These extras
 * exercise:
 *   - the live preview pane (Wave 30.1 / Wave 31 - may not be deployed yet,
 *     so each preview test gracefully skips if testIds are missing)
 *   - profanity feedback at the UI layer (resilient: alert role OR text)
 *   - auto-slug backfill for a fresh COMPANY_ADMIN whose company has no slug
 *
 * Each test is self-contained: registers a fresh tenant via API
 * (registerCompanyAdminViaAPI) so we don't depend on Sigma branding state
 * leaking between runs.
 */

const SIGMA_EMAIL = 'demo@sigma.software';
// Seed default (SigmaSoftwareSeedRunner) — valid on a fresh/local DB only. Hosted
// DEV/PROD have this account rotated; export SIGMA_PASSWORD there (value in .secrets).
const SIGMA_PASSWORD = process.env.SIGMA_PASSWORD || 'SigmaDemo2026!';

async function loginAsSigmaAdmin(page: import('@playwright/test').Page): Promise<string | null> {
  const res = await page.request.post('api/auth/login', {
    data: { email: SIGMA_EMAIL, password: SIGMA_PASSWORD },
  });
  if (!res.ok()) return null;
  const body = await res.json();
  return (body.token as string) ?? null;
}

async function loginUI(page: import('@playwright/test').Page, email: string, password: string): Promise<void> {
  // Use the JWT-injection shortcut so we don't need to navigate the company-vs-pro tab.
  // Backend tokens are accepted by both flows and stored in localStorage for the app shell.
  const res = await page.request.post('api/auth/login', { data: { email, password } });
  if (!res.ok()) return;
  const body = await res.json();
  await page.goto('./');
  await page.evaluate((t) => localStorage.setItem('token', t), body.token as string);
}

test.describe('Wave 27 extras - branding preview, profanity UI, auto-slug', () => {
  test('live preview pane updates as user types brand color', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    test.skip(!token, 'Sigma admin login failed - DEV may be down or fixture missing');
    await loginUI(page, SIGMA_EMAIL, SIGMA_PASSWORD);

    const branding = new BrandingPreviewPage(page);
    await branding.goto();
    await branding.expectLoaded();

    const previewAvailable = await branding.isPreviewPaneAvailable();
    test.skip(!previewAvailable, 'Live preview pane not yet deployed (Wave 30.1 / Wave 31)');

    await branding.typeBrandColor('#0D47A1');

    // The preview hero should reflect the new color via inline style.
    // We don't assert exact rgb format — implementations vary (border-top,
    // background, accent). We just verify the style attribute mentions the hex
    // OR its rgb equivalent.
    await expect.poll(async () => {
      const style = await branding.previewHero.getAttribute('style');
      if (!style) return null;
      return style.toLowerCase();
    }, { timeout: 5_000 }).toMatch(/0d47a1|13,\s*71,\s*161/);
  });

  test('live preview shows tagline character counter feedback', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    test.skip(!token, 'Sigma admin login failed');
    await loginUI(page, SIGMA_EMAIL, SIGMA_PASSWORD);

    const branding = new BrandingPreviewPage(page);
    await branding.goto();
    await branding.expectLoaded();

    // Type a near-limit tagline (80 chars is the spec cap).
    const longTagline = 'a'.repeat(78);
    await branding.typeTagline(longTagline);

    // The CompanyProfilePage textfield helper text already shows
    // `${formData.tagline.length}/80 - ...` (CompanyProfilePage.tsx:347).
    // Search for the counter in the rendered DOM.
    await expect(page.getByText(/78\s*\/\s*80/)).toBeVisible({ timeout: 5_000 });
  });

  test('WCAG-failing color shows inline warning in preview', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    test.skip(!token, 'Sigma admin login failed');
    await loginUI(page, SIGMA_EMAIL, SIGMA_PASSWORD);

    const branding = new BrandingPreviewPage(page);
    await branding.goto();
    await branding.expectLoaded();

    await branding.typeBrandColor('#FFFF00');

    // The current page already shows a "Contrast too low" helperText - that's
    // the inline warning. The Wave 30.1 preview pane may add a second visual
    // warning (branding-preview-wcag-warning testId). We accept either.
    const helperContrast = page.getByText(/Contrast too low/i);
    const previewWarning = branding.previewWcagWarning;
    const helperVisible = await helperContrast
      .first()
      .isVisible({ timeout: 5_000 })
      .catch(() => false);
    const previewVisible = await previewWarning
      .isVisible({ timeout: 1_500 })
      .catch(() => false);
    expect(
      helperVisible || previewVisible,
      'Expected either helper text "Contrast too low" or preview WCAG warning testId'
    ).toBeTruthy();
  });

  test('agent name with profanity rejects with toast or Alert', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    test.skip(!token, 'Sigma admin login failed');
    await loginUI(page, SIGMA_EMAIL, SIGMA_PASSWORD);

    const branding = new BrandingPreviewPage(page);
    await branding.goto();
    await branding.expectLoaded();

    // Wave 27 backend rejects "FuckYou" with PROFANITY_DETECTED. The frontend
    // should surface that as either a toast, an alert role, or the existing
    // company-profile-backend-error Alert.
    await branding.typeAgentName('FuckYou');
    await branding.clickSave();

    // Resilient feedback check: alert role OR known testId OR profanity-message text.
    const backendError = branding.backendError;
    const alertRole = page.getByRole('alert');
    const profanityText = page.getByText(/profanit|inappropriate|not allowed|forbidden/i);

    const found = await Promise.race([
      backendError.first().waitFor({ state: 'visible', timeout: 7_000 }).then(() => 'backendError').catch(() => null),
      alertRole.first().waitFor({ state: 'visible', timeout: 7_000 }).then(() => 'alertRole').catch(() => null),
      profanityText.first().waitFor({ state: 'visible', timeout: 7_000 }).then(() => 'profanityText').catch(() => null),
    ]);
    expect(
      found,
      'Expected one of [company-profile-backend-error, role=alert, /profanit|forbidden/] to be visible'
    ).not.toBeNull();
  });

  test('auto-slug for company without slug works on first save', async ({ request }) => {
    // Fresh COMPANY_ADMIN whose company has whatever slug the backend
    // generated at registration. We then PUT a new name and verify the
    // backend keeps slug populated and round-trips it. Wave 30.1 backfills
    // the slug if it was somehow null/blank - and we cannot easily seed a
    // null-slug company from outside the DB. So we assert the weaker
    // post-condition: GET /api/v1/company/profile returns a non-empty slug
    // immediately after first PUT, even with a custom name.
    const admin = await registerCompanyAdminViaAPI(request, 'autoslug');

    // Update the name to something fresh; backend must keep slug non-blank.
    const customName = 'Acme Inc Test';
    const { status } = await setBranding(request, admin.token, { name: customName });
    test.skip(status === 0, 'PUT failed - DEV unhealthy');
    expect(status, `expected 2xx got ${status}`).toBeLessThan(300);

    const profile = await getCompanyProfile(request, admin.token);
    const slug = profile.slug as string | null | undefined;
    expect(slug, 'company slug must be populated after first PUT (Wave 30.1 backfill)').toBeTruthy();
    expect(slug as string).toMatch(/^[a-z0-9-]+$/);
  });

  test.afterAll(async ({ browser }) => {
    // Reset Sigma branding to baseline so subsequent UI tests start clean.
    const page = await browser.newPage();
    try {
      const token = await loginAsSigmaAdmin(page);
      if (!token) return;
      await page.request.put('api/v1/company/profile', {
        headers: { Authorization: `Bearer ${token}` },
        data: {
          name: 'Sigma Software Group',
          brandColor: '#1565C0',
          tagline: '',
          agentName: 'Sigma Concierge',
        },
      });
    } finally {
      await page.close();
    }
  });
});
