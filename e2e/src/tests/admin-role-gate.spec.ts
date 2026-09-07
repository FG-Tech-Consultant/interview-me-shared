import { test, expect } from '@playwright/test';
import {
  registerViaAPI,
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
  uniqueEmail,
} from '../utils/helpers';

/**
 * Security hotfix — frontend role gate for /admin/* routes.
 *
 * Backend correctly returns 403 from every /admin/* API for non-admin
 * roles, but the SPA used to render the entire page shell anyway, leaking
 * navigation chrome and "AI Prompts" headers to non-admin tenants. The
 * RequireAdmin gate added in src/frontend/src/components/RequireAdmin.tsx
 * forces a redirect to /dashboard for any role that is not COMPANY_ADMIN
 * (or platform ADMIN).
 *
 * These tests pin both sides of the gate so the leak cannot regress.
 *
 * **2026-05-06 premium-feature gate:** /admin/ai-prompts is now also
 * gated behind a feature flag (default OFF). Even COMPANY_ADMIN bounces
 * to /dashboard when the flag is off. The "happy path" test only runs
 * when `E2E_FEATURE_AI_PROMPTS_OVERRIDE=true` is set on the runner.
 */

const FEATURE_ON = process.env.E2E_FEATURE_AI_PROMPTS_OVERRIDE === 'true';

test.describe('admin role gate — RequireAdmin', () => {
  test('non-admin user is redirected away from /admin/ai-prompts', async ({ page }) => {
    const email = uniqueEmail('rolegate-user');
    const token = await registerViaAPI(
      page,
      email,
      'TestPassword123!',
      `RoleGate Tenant ${Date.now()}`
    );
    test.skip(!token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, token, 'admin/ai-prompts');

    // The router should bounce a non-admin to /dashboard. Whether the
    // bounce comes from RequireAdmin or AiPromptsGate (when the feature
    // is off) is irrelevant — toHaveURL is the contract.
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);

    // Negative assertion: the admin-only AI prompts list MUST NOT render.
    await expect(page.getByTestId('ai-prompts-list')).toHaveCount(0);
  });

  test('COMPANY_ADMIN with feature off is bounced to /dashboard', async ({ page, request }) => {
    test.skip(FEATURE_ON, 'flag is on for this environment — see ON-block test');
    const admin = await registerCompanyAdminViaAPI(request, 'rolegate-admin-flagoff');
    test.skip(!admin.token, 'company-admin register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'admin/ai-prompts');

    // Premium feature flag gate fires before the role gate would
    // accept the COMPANY_ADMIN — same /dashboard URL contract.
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);
    await expect(page.getByTestId('ai-prompts-list')).toHaveCount(0);
  });

  test('COMPANY_ADMIN with feature on stays on /admin/ai-prompts and sees the slot list', async ({ page, request }) => {
    test.skip(!FEATURE_ON, 'set E2E_FEATURE_AI_PROMPTS_OVERRIDE=true to enable');
    const admin = await registerCompanyAdminViaAPI(request, 'rolegate-admin');
    test.skip(!admin.token, 'company-admin register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'admin/ai-prompts');

    await expect(page).toHaveURL(/\/interviewme-app\/admin\/ai-prompts/);
    await expect(page.getByTestId('ai-prompts-list')).toBeVisible();
  });
});
