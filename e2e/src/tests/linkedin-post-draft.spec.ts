import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
  createJobPostingViaAPI,
} from '../utils/helpers';

/**
 * Wave 36 / Spec 034 — LinkedIn post draft generator dialog.
 *
 * Recruiter clicks the LinkedIn icon next to an ACTIVE job → dialog opens
 * with auto-filled jobUrl + recruiter's email + tone/length/language toggles.
 * "Generate" hits POST /api/v1/jobs/{id}/ai/linkedin-post-draft (2 coins).
 *
 * The actual LLM call hits the platform proxy (claude-proxy), which costs a
 * round-trip and may flake under DEV load, so we keep these tests focused on
 * the UX surface (dialog open/close, form validation, button gating) and only
 * smoke-trigger the generate endpoint when wallet has balance.
 */
test.describe('Wave 36 — LinkedIn post draft dialog', () => {
  test('LinkedIn icon button opens dialog with auto-filled job URL + email', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w36-open');
    test.skip(!admin.token, 'register failed — DEV may be down');

    // Create an ACTIVE job so the LinkedIn button renders.
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: 'Senior Backend (W36 e2e)',
      description: 'Test job for LinkedIn draft dialog rendering.',
      status: 'ACTIVE',
    });
    test.skip(!job?.id, 'job creation failed');

    await setAuthAndNavigate(page, admin.token, 'company/jobs');
    await page.waitForLoadState('domcontentloaded');

    const liBtn = page.getByTestId(`linkedin-draft-row-${job.id}`);
    await expect(liBtn).toBeVisible();
    await liBtn.click();

    const dialog = page.getByTestId('linkedin-post-draft-dialog');
    await expect(dialog).toBeVisible();
    await expect(dialog.getByTestId('linkedin-draft-contact-email')).toBeVisible();
    await expect(dialog.getByTestId('linkedin-draft-job-url')).toBeVisible();
    await expect(dialog.getByTestId('linkedin-draft-tone')).toBeVisible();
    await expect(dialog.getByTestId('linkedin-draft-length')).toBeVisible();
    await expect(dialog.getByTestId('linkedin-draft-language')).toBeVisible();

    // jobUrl should be auto-populated with a URL containing the job slug
    const jobUrl = await dialog.getByTestId('linkedin-draft-job-url').locator('input').inputValue();
    expect(jobUrl).toContain(job.slug);

    // contactEmail should default to the admin's login email
    const email = await dialog
      .getByTestId('linkedin-draft-contact-email')
      .locator('input')
      .inputValue();
    expect(email).toBe(admin.email);

    // Generate button is enabled when email + URL are present
    await expect(dialog.getByTestId('linkedin-draft-generate')).toBeEnabled();

    // Cancel closes
    await dialog.getByTestId('linkedin-draft-cancel').click();
    await expect(dialog).toBeHidden();
  });

  test('Generate button is disabled when email is invalid', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w36-invalid');
    test.skip(!admin.token, 'register failed');

    const job = await createJobPostingViaAPI(request, admin.token, {
      title: 'Validation Test (W36)',
      description: 'Email validation gating',
      status: 'ACTIVE',
    });
    test.skip(!job?.id, 'job creation failed');

    await setAuthAndNavigate(page, admin.token, 'company/jobs');
    await page.getByTestId(`linkedin-draft-row-${job.id}`).click();
    const dialog = page.getByTestId('linkedin-post-draft-dialog');
    await expect(dialog).toBeVisible();

    // Clear email + Generate gets disabled
    const emailField = dialog.getByTestId('linkedin-draft-contact-email').locator('input');
    await emailField.fill('not-an-email');
    await expect(dialog.getByTestId('linkedin-draft-generate')).toBeDisabled();

    // Restore valid email + button re-enables
    await emailField.fill('valid@example.com');
    await expect(dialog.getByTestId('linkedin-draft-generate')).toBeEnabled();
  });

  test('LinkedIn icon does NOT render for DRAFT (non-ACTIVE) jobs', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w36-draft');
    test.skip(!admin.token, 'register failed');

    const job = await createJobPostingViaAPI(request, admin.token, {
      title: 'Draft Job (W36)',
      description: 'CTA must be hidden for DRAFT status',
      status: 'DRAFT',
    });
    test.skip(!job?.id, 'job creation failed');

    await setAuthAndNavigate(page, admin.token, 'company/jobs');
    await page.waitForLoadState('domcontentloaded');

    // Button should not be present for DRAFT jobs.
    const liBtn = page.getByTestId(`linkedin-draft-row-${job.id}`);
    await expect(liBtn).toHaveCount(0);
  });
});
