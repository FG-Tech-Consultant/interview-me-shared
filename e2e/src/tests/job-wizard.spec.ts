import { test, expect } from '@playwright/test';
import { JobCreateWizardPage } from '../pages/JobCreateWizardPage';
import {
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
} from '../utils/helpers';

/**
 * Wave 31 — Job Creation Wizard E2E.
 *
 * Spec: specs/023-job-wizard-and-salary
 *
 * Coverage:
 *   - Wizard route loads at /admin/jobs/wizard (explicit deep-link)
 *   - Wizard loads at /company/jobs/new (auto-routes from JobPostingFormPage)
 *   - Step 1: title + seed-context input + char counter
 *   - "Skip All & Generate" jumps to review step
 *   - Salary suggest endpoint surface — fallback alert renders gracefully
 *     when LLM is unavailable on the test environment
 *
 * Tests skip when the LLM proxy is offline; the wizard surface, navigation,
 * and form-validation behaviour are still asserted.
 */

test.describe('Wave 31 - Job Creation Wizard', () => {
  test('wizard loads at explicit /admin/jobs/wizard route', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'wiz-route');
    await setAuthAndNavigate(page, admin.token, 'admin/jobs/wizard');

    const wizard = new JobCreateWizardPage(page);
    await wizard.expectLoaded();

    // Stepper renders all 5 steps.
    for (let i = 1; i <= 5; i += 1) {
      await expect(wizard.stepLabel(i)).toBeVisible();
    }

    // Step 1 controls present.
    await expect(wizard.titleInput).toBeVisible();
    await expect(wizard.seedContextInput).toBeVisible();
    await expect(wizard.skipAllBtn).toBeVisible();
  });

  test('wizard auto-loads at /company/jobs/new (default flow)', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'wiz-default');
    await setAuthAndNavigate(page, admin.token, 'company/jobs/new');

    const wizard = new JobCreateWizardPage(page);
    await wizard.expectLoaded();
    await expect(wizard.skipAllBtn).toBeVisible();
  });

  test('step 1 — title is required to advance, seed counter caps at 2000', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'wiz-step1');
    await setAuthAndNavigate(page, admin.token, 'admin/jobs/wizard');

    const wizard = new JobCreateWizardPage(page);
    await wizard.expectLoaded();

    // Next disabled when title is blank.
    await expect(wizard.nextBtn).toBeDisabled();

    await wizard.fillTitle('Senior Backend Engineer');
    await expect(wizard.nextBtn).toBeEnabled();

    // Seed-context warn chip appears at >= 1800 chars.
    const longSeed = 'x'.repeat(1850);
    await wizard.fillSeed(longSeed);
    await expect(wizard.seedWarnChip).toBeVisible();

    // Hard cap at 2000.
    const overSeed = 'y'.repeat(2200);
    await wizard.fillSeed(overSeed);
    const value = await wizard.seedContextInput.inputValue();
    expect(value.length).toBeLessThanOrEqual(2000);
  });

  test('"Skip All & Generate" jumps to review step', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'wiz-skipall');
    await setAuthAndNavigate(page, admin.token, 'admin/jobs/wizard');

    const wizard = new JobCreateWizardPage(page);
    await wizard.expectLoaded();
    await wizard.fillTitle('Senior Backend Engineer');
    await wizard.clickSkipAll();

    // Review step renders the description editor.
    await expect(wizard.reviewDescription).toBeVisible({ timeout: 15_000 });
    await expect(wizard.publishBtn).toBeVisible();
  });

  test('navigation back/next preserves entered title', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'wiz-nav');
    await setAuthAndNavigate(page, admin.token, 'admin/jobs/wizard');

    const wizard = new JobCreateWizardPage(page);
    await wizard.expectLoaded();
    await wizard.fillTitle('Senior Frontend Engineer');
    await wizard.clickNext();

    // Back to step 1 should show the title preserved.
    await expect(wizard.backBtn).toBeVisible();
    await wizard.backBtn.click();
    await expect(wizard.titleInput).toHaveValue('Senior Frontend Engineer');
  });

  test('salary suggestion endpoint reachable (200 with LLM or graceful FALLBACK)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'wiz-salary-api');

    const response = await request.post('api/v1/jobs/suggest-salary', {
      headers: { Authorization: `Bearer ${admin.token}` },
      data: {
        roleFamily: 'Backend',
        seniority: 'Senior',
        countryIso2: 'BR',
        workModel: 'Remote',
      },
    });

    // The endpoint must respond 200 — the LLM may produce LLM or FALLBACK
    // source but the HTTP shape is stable.
    expect(
      response.status(),
      `expected 200 from /suggest-salary, got ${response.status()}`,
    ).toBe(200);

    const body = await response.json();
    expect(body).toHaveProperty('source');
    expect(['LLM', 'FALLBACK', 'INTERNAL_BENCHMARK']).toContain(body.source);
    expect(body).toHaveProperty('fromCache');
    expect(typeof body.fromCache).toBe('boolean');
  });
});
