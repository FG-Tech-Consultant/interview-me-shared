import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  registerViaAPI,
  createJobPostingViaAPI,
  getCompanyProfile,
  uniqueEmail,
} from '../utils/helpers';
import { PublicJobPage } from '../pages';

/**
 * Bug fix 2026-05-09 — when a logged-in candidate visits a public job page
 * and clicks Apply, the JobApplyDialog used to only offer Register / Login
 * (the existing session was discarded). The application was never created
 * and the recruiter was never notified.
 *
 * The fix introduces LoggedInApplyOption, mounted at the top of
 * JobApplyDialog, which calls POST /api/v1/jobs/{slug}/apply directly when
 * a USER-role JWT is present. This spec covers:
 *   1. Authenticated USER → CTA visible → click → 201 + applied=new banner.
 *   2. Re-clicking on the same job → idempotent → applied=existing banner.
 *   3. Anonymous visitor → CTA hidden → only Register / Login options.
 *   4. COMPANY_ADMIN → CTA hidden (no candidate profile to apply with).
 *
 * Self-contained: registers its own COMPANY_ADMIN tenant + USER candidate
 * via API helpers, runs in the `flow` project (own storage state).
 */

test.describe('Bug fix — logged-in candidate apply on public job page', () => {
  test.use({ storageState: { cookies: [], origins: [] } });

  test('USER role sees "Apply with my profile" CTA and submits successfully', async ({
    page,
    request,
  }) => {
    // Seed: COMPANY_ADMIN + ACTIVE job posting in their tenant.
    const admin = await registerCompanyAdminViaAPI(request, 'apply-loggedin-ok');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `Logged-in Apply Job ${Date.now()}`,
      status: 'ACTIVE',
    });

    // Register a candidate (USER role).
    const candidateEmail = uniqueEmail('candidate');
    const candidatePassword = 'TestPassword123!';
    const candidateToken = await registerViaAPI(
      page,
      candidateEmail,
      candidatePassword,
      `candidate-tenant-${Date.now()}`,
    );

    // Plant the JWT in localStorage *before* navigating to the public job page,
    // so LoggedInApplyOption's /auth/me probe sees the candidate session.
    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), candidateToken);

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();

    // Click apply → dialog opens → CTA appears for the authed candidate.
    await pub.applyTopCta.click();
    await expect(pub.applyDialog).toBeVisible();
    await expect(pub.applyWithProfileCta).toBeVisible({ timeout: 10_000 });

    // Capture the apply POST so we can assert backend recognised the session.
    const applyPromise = page.waitForResponse(
      (resp) =>
        resp.url().includes(`/api/v1/jobs/${job.slug}/apply`) &&
        resp.request().method() === 'POST',
    );
    await pub.applyWithProfileCta.click();
    const applyResp = await applyPromise;
    expect(applyResp.status()).toBe(201);
    const body = await applyResp.json();
    expect(body.id, 'applicationId must be returned').toBeTruthy();
    expect(body.alreadyExisted).toBe(false);
    expect(body.source).toBe('DIRECT');

    // UI should land on the same job with applied=new banner.
    await expect(page).toHaveURL(/\/interviewme-app\/jobs\/.*\?applied=new/);
    await expect(pub.applyAppliedBanner).toBeVisible();
  });

  test('re-applying is idempotent (alreadyExisted=true, applied=existing banner)', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'apply-loggedin-dup');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `Dup Apply Job ${Date.now()}`,
      status: 'ACTIVE',
    });

    const candidateEmail = uniqueEmail('candidate-dup');
    const candidateToken = await registerViaAPI(
      page,
      candidateEmail,
      'TestPassword123!',
      `dup-tenant-${Date.now()}`,
    );

    // First apply via the API directly so we can isolate the UI test to the
    // re-apply path.
    const firstApply = await page.request.post(`api/v1/jobs/${job.slug}/apply`, {
      headers: { Authorization: `Bearer ${candidateToken}` },
    });
    expect(firstApply.status()).toBe(201);

    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), candidateToken);

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();

    await pub.applyTopCta.click();
    await expect(pub.applyDialog).toBeVisible();
    await expect(pub.applyWithProfileCta).toBeVisible({ timeout: 10_000 });

    const applyPromise = page.waitForResponse(
      (resp) =>
        resp.url().includes(`/api/v1/jobs/${job.slug}/apply`) &&
        resp.request().method() === 'POST',
    );
    await pub.applyWithProfileCta.click();
    const applyResp = await applyPromise;
    // Idempotent: backend returns 200 + alreadyExisted=true.
    expect(applyResp.status()).toBe(200);
    const body = await applyResp.json();
    expect(body.alreadyExisted).toBe(true);

    await expect(page).toHaveURL(/\/interviewme-app\/jobs\/.*\?applied=existing/);
  });

  test('anonymous visitor does NOT see the logged-in CTA (only register/login)', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'apply-loggedin-anon');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `Anon View Job ${Date.now()}`,
      status: 'ACTIVE',
    });

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();
    await pub.applyTopCta.click();
    await expect(pub.applyDialog).toBeVisible();

    // The legacy register/login CTAs must remain visible.
    await expect(page.getByTestId('job-apply-register')).toBeVisible();
    await expect(page.getByTestId('job-apply-login')).toBeVisible();
    // The logged-in CTA must NOT appear.
    await expect(pub.applyWithProfileCta).toHaveCount(0);
  });

  test('COMPANY_ADMIN visitor does NOT see the logged-in CTA', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'apply-loggedin-co');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `Company View Job ${Date.now()}`,
      status: 'ACTIVE',
    });

    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), admin.token);

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();
    await pub.applyTopCta.click();
    await expect(pub.applyDialog).toBeVisible();

    // COMPANY_ADMIN: legacy CTAs visible (the dialog still renders), logged-in
    // candidate CTA hidden because they have no candidate profile.
    await expect(pub.applyWithProfileCta).toHaveCount(0);
    await expect(page.getByTestId('job-apply-register')).toBeVisible();
  });
});
