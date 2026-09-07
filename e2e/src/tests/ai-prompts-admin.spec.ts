import { test, expect } from '@playwright/test';
import { registerCompanyAdminViaAPI, setAuthAndNavigate } from '../utils/helpers';

/**
 * Wave 35 / Spec 033 — admin-editable AI prompts page.
 *
 * /admin/ai-prompts shows a sidebar with 6 slots, a read-only platform
 * default, and an editable override (max 4096 chars). Save → PUT
 * /api/v1/ai-prompts/{slot}; Reset → DELETE.
 *
 * **2026-05-06 premium-feature gate:** the route is hidden + 403'd by
 * default. The build under test must have been compiled with
 * `VITE_FEATURE_AI_PROMPTS_OVERRIDE=true` AND deployed with
 * `INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED=true` for the
 * "feature on" tests to pass — set `E2E_FEATURE_AI_PROMPTS_OVERRIDE=true`
 * on the test runner to opt in.
 *
 * Default behaviour (DEV + PROD): the redirect-to-dashboard test runs
 * as the contract for the OFF state.
 */

const FEATURE_ON = process.env.E2E_FEATURE_AI_PROMPTS_OVERRIDE === 'true';

test.describe('Wave 35 — AI Prompts admin page (feature flag OFF — default)', () => {
  test.skip(FEATURE_ON, 'flag is on for this environment — see ON-block below');

  test('admin navigating to /admin/ai-prompts is bounced to /dashboard', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w35-flagoff');
    test.skip(!admin.token, 'company-admin register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'admin/ai-prompts');

    // The route guard redirects when the build-time flag is off, so
    // even a paid-up admin lands on /dashboard.
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);
    // Negative assertion — the slot list never renders.
    await expect(page.getByTestId('ai-prompts-list')).toHaveCount(0);
  });
});

test.describe('Wave 35 — AI Prompts admin page (feature flag ON)', () => {
  test.skip(!FEATURE_ON, 'set E2E_FEATURE_AI_PROMPTS_OVERRIDE=true to enable');

  test('admin can navigate to /admin/ai-prompts and see all 6 slots', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w35-list');
    test.skip(!admin.token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'admin/ai-prompts');
    await page.waitForLoadState('domcontentloaded');

    const list = page.getByTestId('ai-prompts-list');
    await expect(list).toBeVisible();

    // All 6 slots should render as buttons
    for (const slot of [
      'JOB_DESCRIPTION',
      'SALARY_EXPLAINER',
      'FIT_CHAT_PERSONA',
      'AGENT_DISAMBIGUATION',
      'LINKEDIN_POST_DRAFT',
      'COLD_OUTREACH',
    ]) {
      await expect(page.getByTestId(`ai-prompt-slot-${slot}`)).toBeVisible();
    }

    // Editor pane shows once a slot is auto-selected.
    const editor = page.getByTestId('ai-prompts-editor');
    await expect(editor).toBeVisible();
    await expect(editor.locator('[data-testid="ai-prompt-default"]')).toBeVisible();
    await expect(editor.locator('[data-testid="ai-prompt-editor"]')).toBeVisible();
  });

  test('save then reset round-trips a JOB_DESCRIPTION override', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w35-save');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'admin/ai-prompts');
    await page.waitForLoadState('domcontentloaded');

    // Make sure JOB_DESCRIPTION is selected
    await page.getByTestId('ai-prompt-slot-JOB_DESCRIPTION').click();

    // Replace the editor body — must keep the [DESCRIPTION]/[REQUIREMENTS]/[BENEFITS] tags
    // because the resolver validates them.
    const editor = page.getByTestId('ai-prompt-editor');
    const customPrompt = `Custom override for tests.\n\n[DESCRIPTION]body[/DESCRIPTION]\n[REQUIREMENTS]reqs[/REQUIREMENTS]\n[BENEFITS]bens[/BENEFITS]\n[SUGGESTED_SKILLS:a,b]\n[NICE_TO_HAVE:c,d]`;
    await editor.fill(customPrompt);

    const saveBtn = page.getByTestId('ai-prompt-save');
    await expect(saveBtn).toBeEnabled();
    await saveBtn.click();

    // After save, list refreshes — JOB_DESCRIPTION row should have "Custom" badge
    const slotRow = page.getByTestId('ai-prompt-slot-JOB_DESCRIPTION');
    await expect(slotRow.getByText(/Custom/i)).toBeVisible();

    // Reset → DELETE → row goes back to "Default" badge
    await page.getByTestId('ai-prompt-reset').click();
    await expect(slotRow.getByText(/Default/i)).toBeVisible();
  });
});
