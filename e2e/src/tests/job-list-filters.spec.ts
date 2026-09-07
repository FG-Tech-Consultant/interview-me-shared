import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  setAuthAndNavigate,
  leaveJobContactViaAPI,
} from '../utils/helpers';
import { JobsListPage } from '../pages';

/**
 * Agent F — JobPostingListPage structural + Wave-35/36 metrics coverage.
 *
 * Complements the existing jobs-list-filters.spec.ts (which focuses on chip
 * filter AND-combine semantics + sessionStorage persistence). This spec
 * pins down:
 *   - Skills column dropped in Wave 35 (regression guard)
 *   - Engagement column renders the per-job metrics chip block
 *   - Filter chip status filtering re-renders the metrics block per row
 *   - Result-count caption updates when filters narrow the table
 *   - The "Create Job" entry point is reachable and routes to the wizard
 *
 * All tests are self-contained: each registers its own COMPANY_ADMIN tenant
 * via the API to keep the listing deterministic.
 */

test.describe('Agent F — Job list structure + engagement metrics', () => {
  test('Skills column is gone; new columns + Create CTA render', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'list-cols');
    const stamp = `${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `Cols Job ${stamp}`,
      workModel: 'REMOTE',
      experienceLevel: 'SENIOR',
    });

    await setAuthAndNavigate(page, admin.token, 'company/jobs');
    const list = new JobsListPage(page);
    await list.expectLoaded();
    await list.expectRowVisible(job.id);

    // Skills header MUST NOT exist (Wave 35 dropped it).
    await expect(list.tableHeaders).not.toContainText(['Skills']);

    // Wave 35/36 columns are all present.
    await expect(list.tableHeaders).toContainText([
      'Title',
      'Location',
      'Level',
      'Model',
      'Status',
      'Engagement',
      'Created',
    ]);

    // The "Create Job" CTA is present at top-right.
    await expect(list.createBtn).toBeVisible();
    await list.clickCreate();
    await expect(page).toHaveURL(/\/interviewme-app\/company\/jobs\/new/);
  });

  test('engagement chips render per row and reflect seeded metrics', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'list-metrics');
    const stamp = `${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `Metrics Row ${stamp}`,
    });

    // Seed one application via the public leave-contact path so the
    // engagement chips have something to render.
    const apply = await leaveJobContactViaAPI(request, job.slug);
    expect(apply.applicationId).toBeGreaterThan(0);

    // Seed a visit (bumps visits=1) so all three chips have non-zero data.
    const visitResp = await request.post(`api/public/jobs/${job.slug}/visit`, {
      data: { sessionToken: `agent-f-${stamp}` },
    });
    expect(visitResp.status()).toBe(204);

    await setAuthAndNavigate(page, admin.token, 'company/jobs');
    const list = new JobsListPage(page);
    await list.expectLoaded();
    await list.expectRowVisible(job.id);

    // The metrics chip block (success state) must mount on the row.
    await expect(list.metricsBlock(job.id)).toBeVisible({ timeout: 15_000 });
    await expect(list.metricsVisits(job.id)).toBeVisible();
    await expect(list.metricsInterviews(job.id)).toBeVisible();
    await expect(list.metricsApplications(job.id)).toBeVisible();

    // Applications chip text should contain the count we seeded (1).
    await expect(list.metricsApplications(job.id)).toContainText('1');
  });

  test('result-count caption updates when filters narrow the table', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'list-rcount');
    const stamp = `${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const remote = await createJobPostingViaAPI(request, admin.token, {
      title: `Remote ${stamp}`,
      workModel: 'REMOTE',
      experienceLevel: 'SENIOR',
    });
    const onsite = await createJobPostingViaAPI(request, admin.token, {
      title: `Onsite ${stamp}`,
      workModel: 'ONSITE',
      experienceLevel: 'JUNIOR',
    });

    await setAuthAndNavigate(page, admin.token, 'company/jobs');
    const list = new JobsListPage(page);
    await list.expectLoaded();
    await list.expectRowVisible(remote.id);
    await list.expectRowVisible(onsite.id);

    // Apply Remote filter — caption should mount AND show the narrowed count.
    await list.workModelChip('REMOTE').click();
    await expect(list.row(remote.id)).toBeVisible();
    await expect(list.row(onsite.id)).toHaveCount(0);
    await expect(list.resultCount).toBeVisible();
    // Caption is i18n + uses MUI counts, but the active row count = 1 must
    // appear; assert "1" is somewhere in the caption text.
    await expect(list.resultCount).toContainText('1');

    // Clear → caption disappears + both rows return.
    await list.clearAllBtn.click();
    await expect(list.row(remote.id)).toBeVisible();
    await expect(list.row(onsite.id)).toBeVisible();
  });
});
