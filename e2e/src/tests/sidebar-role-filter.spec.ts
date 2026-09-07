import { test, expect } from '@playwright/test';
import {
  registerViaAPI,
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
  uniqueEmail,
} from '../utils/helpers';

/**
 * UX leak fix — Sidebar admin-item role gate.
 *
 * The Sidebar's `companyNavItems` array previously rendered admin-only
 * entries (AI Prompts, Hiring Managers, Leads, Jobs, Company Profile,
 * API clients) for every authenticated user, regardless of role. The
 * routes themselves were already protected by RequireAdmin, so the
 * worst case was a redirect to /dashboard — but the leak still confused
 * non-admin viewers and exposed the existence of admin features.
 *
 * The fix tags each NavItem with an optional `requireRole` and filters
 * the list at render time. Loading state fails closed (admin items
 * stay hidden until the role probe resolves).
 *
 * These tests pin both sides:
 * 1. A regular USER (candidate-side baseNavItems) must NEVER see any of
 *    the company-admin-only labels in the sidebar.
 * 2. A COMPANY_ADMIN must see all of them — except `AI Prompts`, which
 *    is additionally gated by the premium feature flag
 *    `VITE_FEATURE_AI_PROMPTS_OVERRIDE` (see `ai-prompts-admin.spec.ts`
 *    for the env-gated test pattern this mirrors).
 *
 * **2026-05-06 premium-feature gate:** the AI Prompts sidebar entry is
 * hidden by default. The build under test must have been compiled with
 * `VITE_FEATURE_AI_PROMPTS_OVERRIDE=true` for the entry to render —
 * set `E2E_FEATURE_AI_PROMPTS_OVERRIDE=true` on the test runner to opt
 * into the "feature on" assertion.
 */

const FEATURE_AI_PROMPTS_ON = process.env.E2E_FEATURE_AI_PROMPTS_OVERRIDE === 'true';

test.describe('sidebar role filter — admin items hidden from non-admins', () => {
  test('regular USER sidebar excludes COMPANY_ADMIN-only entries', async ({ page }) => {
    const email = uniqueEmail('sidebar-user');
    const token = await registerViaAPI(
      page,
      email,
      'TestPassword123!',
      `Sidebar Tenant ${Date.now()}`
    );
    test.skip(!token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, token, 'dashboard');
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);

    // The regular-USER sidebar uses baseNavItems and must not contain
    // any of the COMPANY_ADMIN-only labels. Use first() + count==0 so
    // we are robust to the i18n locale (en or pt-BR active in DEV).
    const adminOnlyLabels = [
      // en + pt-BR for AI Prompts
      /^AI Prompts$/, /^Prompts de IA$/,
      // en + pt-BR for Hiring Managers
      /^Hiring Managers$/, /^Gestores$/,
      // en + pt-BR for Leads
      /^Leads$/,
      // en + pt-BR for Jobs
      /^Jobs$/, /^Vagas$/,
      // en + pt-BR for Company
      /^Company$/, /^Empresa$/,
    ];

    for (const label of adminOnlyLabels) {
      // Restrict scope to the sidebar drawer (MUI MuiDrawer-paper)
      // because the page body itself may legitimately mention these
      // words ("Jobs" appears in candidate experience labels, etc.).
      const sidebarLink = page
        .locator('.MuiDrawer-paper')
        .getByRole('button', { name: label });
      await expect(sidebarLink).toHaveCount(0);
    }

    // Sanity check: a known candidate-side item IS present.
    await expect(
      page.locator('.MuiDrawer-paper').getByRole('button', { name: /^Profile$|^Perfil$/ })
    ).toBeVisible();
  });

  test('COMPANY_ADMIN sidebar shows all admin entries (AI Prompts feature-OFF default)', async ({ page, request }) => {
    test.skip(FEATURE_AI_PROMPTS_ON, 'AI Prompts feature flag is ON for this run — covered by the next test');

    const admin = await registerCompanyAdminViaAPI(request, 'sidebar-admin');
    test.skip(!admin.token, 'company-admin register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'company/dashboard');
    await expect(page).toHaveURL(/\/interviewme-app\/company\/dashboard/);

    // All COMPANY_ADMIN-only labels must be present in the sidebar
    // EXCEPT AI Prompts (premium feature, hidden by default — see
    // ai-prompts-admin.spec.ts feature-flag block).
    const expected: RegExp[] = [
      /^Hiring Managers$|^Gestores$/,
      /^Leads$/,
      /^Jobs$|^Vagas$/,
      /^Company$|^Empresa$/,
    ];

    for (const label of expected) {
      const sidebarLink = page
        .locator('.MuiDrawer-paper')
        .getByRole('button', { name: label });
      await expect(sidebarLink.first()).toBeVisible();
    }

    // AI Prompts must NOT be visible while the feature flag is off.
    await expect(
      page.locator('.MuiDrawer-paper').getByRole('button', { name: /^AI Prompts$|^Prompts de IA$/ })
    ).toHaveCount(0);
  });

  test('COMPANY_ADMIN sidebar shows AI Prompts when feature flag is ON', async ({ page, request }) => {
    test.skip(!FEATURE_AI_PROMPTS_ON, 'set E2E_FEATURE_AI_PROMPTS_OVERRIDE=true to enable');

    const admin = await registerCompanyAdminViaAPI(request, 'sidebar-admin-flagon');
    test.skip(!admin.token, 'company-admin register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'company/dashboard');
    await expect(page).toHaveURL(/\/interviewme-app\/company\/dashboard/);

    // With the feature ON, the full set (including AI Prompts) must
    // render in the sidebar.
    const expected: RegExp[] = [
      /^AI Prompts$|^Prompts de IA$/,
      /^Hiring Managers$|^Gestores$/,
      /^Leads$/,
      /^Jobs$|^Vagas$/,
      /^Company$|^Empresa$/,
    ];

    for (const label of expected) {
      const sidebarLink = page
        .locator('.MuiDrawer-paper')
        .getByRole('button', { name: label });
      await expect(sidebarLink.first()).toBeVisible();
    }
  });
});
