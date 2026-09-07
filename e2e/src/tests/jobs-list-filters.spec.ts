import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  setAuthAndNavigate,
  waitForPageReady,
} from '../utils/helpers';

/**
 * 2026-05-06 UX polish — JobPostingListPage quick-filter chips.
 *
 * Asserts:
 *   - Skills column was removed; Location / Level / Model columns are shown.
 *   - Quick-filter chip groups (Status / Work model / Level) filter the
 *     table client-side.
 *   - Multiple selections combine AND across groups
 *     (e.g. "Remote" + "Senior" only matches Remote+Senior jobs).
 *   - Filter state survives a navigation away and back via sessionStorage.
 *
 * Each test uses a fresh COMPANY_ADMIN tenant so the listing starts clean.
 */

test.describe('Job postings list — quick filters', () => {
  test('chip filters narrow the table; Remote + Senior intersect AND-style', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'jobs-filters');
    const stamp = `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;

    // Three distinct jobs covering varying work model + level combinations.
    const remoteSenior = await createJobPostingViaAPI(request, admin.token, {
      title: `Remote Senior Engineer ${stamp}`,
      workModel: 'REMOTE',
      experienceLevel: 'SENIOR',
    });
    const onsiteJunior = await createJobPostingViaAPI(request, admin.token, {
      title: `Onsite Junior Dev ${stamp}`,
      workModel: 'ONSITE',
      experienceLevel: 'JUNIOR',
    });
    const remoteJunior = await createJobPostingViaAPI(request, admin.token, {
      title: `Remote Junior Dev ${stamp}`,
      workModel: 'REMOTE',
      experienceLevel: 'JUNIOR',
    });

    await setAuthAndNavigate(page, admin.token, 'company/jobs');

    // All three rows visible by default.
    await expect(page.getByTestId(`job-row-${remoteSenior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${onsiteJunior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${remoteJunior.id}`)).toBeVisible();

    // Skills header is gone; new columns are present.
    const headers = page.locator('thead th');
    await expect(headers).toContainText(['Title', 'Location', 'Level', 'Model', 'Status']);
    await expect(headers).not.toContainText(['Skills']);

    // Click "Remote" chip → only the two REMOTE jobs remain.
    await page.getByTestId('filter-workModel-REMOTE').click();
    await expect(page.getByTestId(`job-row-${remoteSenior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${remoteJunior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${onsiteJunior.id}`)).toHaveCount(0);

    // Click "Senior" chip → AND-combine with "Remote": only remoteSenior left.
    await page.getByTestId('filter-level-SENIOR').click();
    await expect(page.getByTestId(`job-row-${remoteSenior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${remoteJunior.id}`)).toHaveCount(0);
    await expect(page.getByTestId(`job-row-${onsiteJunior.id}`)).toHaveCount(0);

    // Clear filters → all three back.
    await page.getByTestId('filter-clear-all').click();
    await expect(page.getByTestId(`job-row-${remoteSenior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${onsiteJunior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${remoteJunior.id}`)).toBeVisible();
  });

  test('filter state persists in sessionStorage across navigation', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'jobs-filters-persist');
    const stamp = `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;

    const remoteSenior = await createJobPostingViaAPI(request, admin.token, {
      title: `Remote Senior ${stamp}`,
      workModel: 'REMOTE',
      experienceLevel: 'SENIOR',
    });
    const onsiteJunior = await createJobPostingViaAPI(request, admin.token, {
      title: `Onsite Junior ${stamp}`,
      workModel: 'ONSITE',
      experienceLevel: 'JUNIOR',
    });

    await setAuthAndNavigate(page, admin.token, 'company/jobs');

    // Apply Remote filter.
    await page.getByTestId('filter-workModel-REMOTE').click();
    await expect(page.getByTestId(`job-row-${remoteSenior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${onsiteJunior.id}`)).toHaveCount(0);

    // Navigate away to Dashboard and back to the listing.
    await page.goto('dashboard');
    await waitForPageReady(page);
    await page.goto('company/jobs');
    await waitForPageReady(page);

    // Filter state survived: chip is still active and onsite job is hidden.
    const remoteChip = page.getByTestId('filter-workModel-REMOTE');
    await expect(remoteChip).toBeVisible();
    await expect(page.getByTestId(`job-row-${remoteSenior.id}`)).toBeVisible();
    await expect(page.getByTestId(`job-row-${onsiteJunior.id}`)).toHaveCount(0);

    // sessionStorage carries the canonical key.
    const stored = await page.evaluate(() =>
      window.sessionStorage.getItem('jobs-list-filters')
    );
    expect(stored).toBeTruthy();
    expect(JSON.parse(stored as string)).toMatchObject({
      workModel: ['REMOTE'],
    });
  });
});
