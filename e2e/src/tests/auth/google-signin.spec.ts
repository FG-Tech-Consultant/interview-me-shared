import { test, expect } from '@playwright/test';

/**
 * Wave 26 (spec 018-google-oauth-signin) — E2E coverage for the Google
 * sign-in surface.
 *
 * <p>Notes on test scope:
 * <ul>
 *   <li>The full Google OAuth2 flow (consent screen → token exchange → JWKS
 *       validation) cannot be mocked end-to-end via Playwright because it
 *       requires intercepting redirects in our Spring Security chain. That
 *       coverage lives in backend integration tests.</li>
 *   <li>This file covers the FRONTEND-visible surface:
 *       <ul>
 *         <li>Google button visibility on /login and /register.</li>
 *         <li>Error banners surfaced from {@code ?google_error=...} query.</li>
 *         <li>The bounce page parses the URL fragment and stores the JWT.</li>
 *       </ul>
 *   </li>
 * </ul>
 */
test.describe('Wave 26 — Google sign-in (frontend surface)', () => {
  test('Login page renders Google button + auth divider', async ({ page }) => {
    await page.goto('login');
    await page.waitForLoadState('domcontentloaded');

    const button = page.getByTestId('login-google-button');
    await expect(button).toBeVisible();

    // The href must point at Spring's OIDC initiation endpoint under the subpath.
    const href = await button.getAttribute('href');
    expect(href).toMatch(/\/interviewme-app\/oauth2\/authorization\/google$/);

    await expect(page.getByTestId('auth-divider')).toBeVisible();
  });

  test('Register page renders Google button + auth divider', async ({ page }) => {
    await page.goto('register');
    await page.waitForLoadState('domcontentloaded');

    const button = page.getByTestId('register-google-button');
    await expect(button).toBeVisible();

    // Consent gate (v1.74.1): the Google anchor has no href until the terms
    // checkbox is accepted; accepting it wires up the OAuth initiation URL.
    await expect(button).not.toHaveAttribute('href', /oauth2/);
    await page.getByTestId('register-terms-checkbox').check();
    await expect(button).toHaveAttribute('href', /\/interviewme-app\/oauth2\/authorization\/google$/);

    await expect(page.getByTestId('auth-divider')).toBeVisible();
  });

  test('Login surfaces friendly alert when google_error=email_not_verified', async ({ page }) => {
    await page.goto('login?google_error=email_not_verified');
    await page.waitForLoadState('domcontentloaded');
    await expect(page.getByTestId('login-google-error-alert')).toBeVisible();
  });

  test('Login surfaces friendly alert when google_error=cancelled', async ({ page }) => {
    await page.goto('login?google_error=cancelled');
    await page.waitForLoadState('domcontentloaded');
    await expect(page.getByTestId('login-google-error-alert')).toBeVisible();
  });

  test('Bounce page parses JWT fragment and stores it in localStorage', async ({ page }) => {
    // Navigate directly to the bounce page with a synthetic JWT in the URL fragment.
    // The page should: (a) read the fragment, (b) write to localStorage, (c) navigate
    // to /dashboard. We can't actually verify dashboard load (requires backend auth),
    // but we can confirm the localStorage write before any redirect completes by
    // inspecting it after the navigate event.
    const fakeToken = 'eyJ.fake.payload';
    await page.goto(`auth/google/callback#token=${fakeToken}&role=USER`);

    // The page may redirect quickly; wait for either dashboard or an error
    // bounce to /login. Either way localStorage should have been set first.
    await page.waitForFunction(() => localStorage.getItem('token') !== null, undefined, { timeout: 5000 });
    const storedToken = await page.evaluate(() => localStorage.getItem('token'));
    expect(storedToken).toBe(fakeToken);

    // Cleanup so other tests don't inherit this fake token.
    await page.evaluate(() => localStorage.removeItem('token'));
  });

  test('Bounce page redirects to login error when fragment is missing', async ({ page }) => {
    await page.goto('auth/google/callback');
    // Without a token, redirect to /login?google_error=internal.
    await expect(page).toHaveURL(/\/interviewme-app\/login\?google_error=internal/);
  });
});
