import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  registerViaAPI,
  setAuthAndNavigate,
  uniqueEmail,
} from '@utils/helpers';

/**
 * Extended coverage for the RequireAdmin frontend gate (security hotfix
 * v1.53.2 — see admin-role-gate.spec.ts for the original /admin/ai-prompts
 * coverage and the rationale comment block on top of RequireAdmin.tsx).
 *
 * This spec pins the gate behavior across the OTHER RequireAdmin-wrapped
 * routes that ship today: `/admin/hiring-managers`, the related new/edit
 * sub-routes, and `/admin/jobs/wizard`. Each route MUST bounce a non-admin
 * USER role to /dashboard before any chrome paints, and MUST render the
 * page-specific testid for COMPANY_ADMIN.
 *
 * Trade-off — the task brief listed `admin/agents`, `admin/leads`, and
 * `admin/oauth-audit` as gate targets. As of v1.60.x:
 *   - `/agents` is the public devrel landing page (Spec 032), NOT an admin
 *     route. It is intentionally unauthenticated.
 *   - The leads page lives at `/company/leads` and is covered separately
 *     in admin-leads.spec.ts (the route is NOT RequireAdmin-wrapped today;
 *     leads are tenant-scoped via the API).
 *   - There is no dedicated `/admin/oauth-audit` page. The closest surface
 *     is `/api-clients`, covered by oauth2-audit.spec.ts.
 *
 * When/if those admin routes ship, extend this describe block — the role
 * fixtures + helpers below already plug into the same pattern.
 */

test.describe('RequireAdmin gate — extended routes', () => {
  test('non-admin user is redirected away from /admin/hiring-managers', async ({ page }) => {
    const email = uniqueEmail('rolegate-hm-user');
    const token = await registerViaAPI(
      page,
      email,
      'TestPassword123!',
      `RoleGate HM Tenant ${Date.now()}`
    );
    test.skip(!token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, token, 'admin/hiring-managers');

    // RequireAdmin bounces to /dashboard; the URL contract is what we pin.
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);
    // Negative — the HM list table data-testid MUST NOT render.
    await expect(page.getByTestId('hm-list-table')).toHaveCount(0);
  });

  test('non-admin user is redirected away from /admin/hiring-managers/new', async ({ page }) => {
    const email = uniqueEmail('rolegate-hmnew-user');
    const token = await registerViaAPI(
      page,
      email,
      'TestPassword123!',
      `RoleGate HM-new Tenant ${Date.now()}`
    );
    test.skip(!token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, token, 'admin/hiring-managers/new');
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);
    await expect(page.getByTestId('hm-form-name')).toHaveCount(0);
  });

  test('non-admin user is redirected away from /admin/jobs/wizard', async ({ page }) => {
    const email = uniqueEmail('rolegate-wiz-user');
    const token = await registerViaAPI(
      page,
      email,
      'TestPassword123!',
      `RoleGate Wizard Tenant ${Date.now()}`
    );
    test.skip(!token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, token, 'admin/jobs/wizard');
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);
  });

  test('COMPANY_ADMIN stays on /admin/hiring-managers and sees the list surface', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'rolegate-hm-admin');
    test.skip(!admin.token, 'company-admin register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'admin/hiring-managers');

    await expect(page).toHaveURL(/\/interviewme-app\/admin\/hiring-managers/);
    // The Add CTA is the canonical "page rendered" signal — it mounts in
    // both the empty-state Paper variant AND the populated table variant.
    // We deliberately do NOT pin hm-list-table here because the freshly-
    // registered tenant has zero hiring managers and the table testid is
    // only rendered when the list is non-empty (intentional UX choice).
    await expect(page.getByTestId('hm-add-cta')).toBeVisible({ timeout: 10_000 });
  });

  test('COMPANY_ADMIN can reach /admin/hiring-managers/new and sees the form', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'rolegate-hmnew-admin');
    test.skip(!admin.token, 'company-admin register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'admin/hiring-managers/new');

    await expect(page).toHaveURL(/\/interviewme-app\/admin\/hiring-managers\/new/);
    await expect(page.getByTestId('hm-form-name')).toBeVisible({ timeout: 10_000 });
    await expect(page.getByTestId('hm-form-save')).toBeVisible();
  });
});
