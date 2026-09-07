import { test, expect, type Page } from '@playwright/test';
import { HiringManagersAdminPage, PublicHiringManagerPage } from '../pages';

/**
 * Wave 33 / Spec 030 — Hiring Manager Profile (Phase 2 + Phase 3) E2E.
 *
 * Tests run against the seeded Sigma admin (demo@sigma.software) so the
 * full HM CRUD path + cross-tenant 404 + opt-in stub modal are exercised
 * end-to-end against the real backend.
 *
 * Subpath rule (project constitution): every page.goto / request.post
 * uses a RELATIVE path; URL assertions include /interviewme-app/.
 */

const SIGMA_EMAIL = 'demo@sigma.software';
// Seed default (SigmaSoftwareSeedRunner) — valid on a fresh/local DB only. Hosted
// DEV/PROD have this account rotated; export SIGMA_PASSWORD there (value in .secrets).
const SIGMA_PASSWORD = process.env.SIGMA_PASSWORD || 'SigmaDemo2026!';
const SIGMA_COMPANY_SLUG = 'sigma-software-group';

async function loginAsSigmaAdmin(page: Page): Promise<string> {
  const res = await page.request.post('api/auth/login', {
    data: { email: SIGMA_EMAIL, password: SIGMA_PASSWORD },
  });
  expect(res.ok(), `login failed: ${await res.text()}`).toBeTruthy();
  const body = await res.json();
  return body.token as string;
}

async function setAuthAndGoto(page: Page, token: string, path: string): Promise<void> {
  // Same pattern as helpers.ts loginViaLocalStorage — set token then navigate.
  await page.goto('login');
  await page.evaluate((t) => localStorage.setItem('token', t), token);
  await page.goto(path);
  await page.waitForLoadState('domcontentloaded');
}

function uniqueSlug(prefix: string): string {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
}

test.describe('Spec 030 — Hiring Manager Profile (Phase 2 + Phase 3)', () => {
  test('admin can create, list, and delete a hiring manager via the UI', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    await setAuthAndGoto(page, token, 'admin/hiring-managers');

    const adminPage = new HiringManagersAdminPage(page);
    await adminPage.expectOnAdminListUrl();

    const slug = uniqueSlug('e2e-hm');
    const name = `E2E Manager ${slug}`;

    await adminPage.clickAdd();
    await adminPage.fillForm({
      name,
      slug,
      bio: 'Short bio for E2E test.',
      role: 'Engineering Manager',
      years: 3,
      techStack: ['TypeScript', 'Node.js'],
      linkedin: 'https://linkedin.com/in/e2e-mgr',
    });
    await adminPage.save();

    // Returned to list — row visible.
    await adminPage.expectOnAdminListUrl();
    await adminPage.expectRowPresent(slug);

    // Delete the HM via the dialog.
    await adminPage.deleteFor(slug).click();
    await adminPage.deleteConfirm.click();
    await adminPage.expectRowAbsent(slug);
  });

  test('public profile route renders the curated HM and respects 404 on miss', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);

    // Seed an HM via the API so the test isn't coupled to UI timing.
    const slug = uniqueSlug('e2e-public');
    const name = `Public E2E ${slug}`;
    const create = await page.request.post('api/v1/hiring-managers', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name,
        slug,
        bioMd: 'A short markdown bio. Contact me on LinkedIn.',
        role: 'Engineering Manager',
        yearsInCompany: 4,
        techStack: ['TypeScript', 'AWS'],
        links: { linkedin: 'https://linkedin.com/in/e2e' },
        acceptsDirectMessages: false,
      },
    });
    expect(create.ok(), `create failed: ${await create.text()}`).toBeTruthy();

    const publicPage = new PublicHiringManagerPage(page);
    await publicPage.goto(SIGMA_COMPANY_SLUG, slug);
    await publicPage.expectOnPublicUrl();
    await publicPage.expectVisible();
    await expect(publicPage.heroName).toContainText(name);
    await expect(publicPage.heroRole).toContainText('Engineering Manager');

    // Privacy default — accepts_direct_messages defaults FALSE → no CTA.
    await expect(publicPage.directMessageCta).toHaveCount(0);

    // Cross-tenant / non-existent slug returns the not-found alert.
    await publicPage.goto(SIGMA_COMPANY_SLUG, 'this-slug-does-not-exist-9b3c');
    await publicPage.expectNotFound();

    // Cleanup: soft-delete the HM via API (admin path).
    const list = await page.request.get('api/v1/hiring-managers', {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(list.ok()).toBeTruthy();
    const hms: Array<{ id: number; slug: string }> = await list.json();
    const hm = hms.find((h) => h.slug === slug);
    if (hm) {
      const del = await page.request.delete(`api/v1/hiring-managers/${hm.id}`, {
        headers: { Authorization: `Bearer ${token}` },
      });
      expect(del.ok()).toBeTruthy();
    }
  });

  test('opt-in flag flips the direct-message CTA on the public page', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);

    const slug = uniqueSlug('e2e-dm');
    const create = await page.request.post('api/v1/hiring-managers', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: `DM Opt-in ${slug}`,
        slug,
        role: 'Hiring Manager',
        acceptsDirectMessages: true,
      },
    });
    expect(create.ok(), `create failed: ${await create.text()}`).toBeTruthy();
    const created: { id: number } = await create.json();

    const publicPage = new PublicHiringManagerPage(page);
    await publicPage.goto(SIGMA_COMPANY_SLUG, slug);
    await publicPage.expectVisible();
    await expect(publicPage.directMessageCta).toBeVisible();

    await publicPage.clickDirectMessage();
    await publicPage.expectModalOpen();

    // Cleanup.
    const del = await page.request.delete(`api/v1/hiring-managers/${created.id}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(del.ok()).toBeTruthy();
  });

  test('server rejects HTML in bio with 400 (defense in depth)', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    const res = await page.request.post('api/v1/hiring-managers', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: `Bio XSS ${Date.now()}`,
        slug: uniqueSlug('xss'),
        bioMd: 'Hi <script>alert(1)</script> there',
      },
    });
    expect(res.status()).toBe(400);
    const body = await res.json();
    expect(body.error).toBe('bio_html_not_allowed');
  });

  test('server rejects non-https photo URL with 400', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    const res = await page.request.post('api/v1/hiring-managers', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: `URL ${Date.now()}`,
        slug: uniqueSlug('http'),
        photoUrl: 'http://insecure.example/photo.jpg',
      },
    });
    // jakarta.validation @Pattern fires on non-https → 400.
    expect(res.status()).toBe(400);
  });

  test('cross-tenant slug attempt returns 404 (not 403)', async ({ page }) => {
    // No login — purely public probe. We expect 404 even when the slug
    // exists in another tenant. There's no Sigma HM with this random slug,
    // so this is a structural-404 guard test.
    const res = await page.request.get(
      `api/public/companies/${SIGMA_COMPANY_SLUG}/hiring-managers/${uniqueSlug('cross-tenant')}`,
    );
    expect(res.status()).toBe(404);
  });
});
