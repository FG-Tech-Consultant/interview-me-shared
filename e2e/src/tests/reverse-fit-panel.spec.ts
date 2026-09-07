import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  getCompanyProfile,
} from '../utils/helpers';
import { PublicJobPage } from '../pages';

/**
 * Agent F — Reverse Fit / TransparencyPanel extended coverage.
 *
 * The existing reverse-fit-score.spec.ts pins:
 *   1) panel hidden for all-null jobs (disclosedFieldCount < 6)
 *   2) panel renders with score + 5 categories at ≥6 disclosed fields
 *   3) preview-transparency endpoint = 100 with full disclosure
 *
 * This spec extends:
 *   A) the "Transparent" chip surfaces when score ≥ 80 (publish path)
 *   B) all 5 category accordions render their per-category breakdown
 *   C) panel score and chip stay consistent — chip iff score >= 80
 *
 * Test data is calibrated to land above the 80 threshold by populating
 * the salary triple + equity pair + work regime + team size + primary
 * stack (≥3 items) + interview stage count + interview hours + takehome.
 */

test.describe('Agent F — Reverse Fit panel publish-side coverage', () => {
  test.use({ storageState: { cookies: [], origins: [] } });

  test('Transparent chip + 5 category breakdown render at full disclosure', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'rfs-publish-full');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    expect(companySlug).toBeTruthy();

    const job = await createJobPostingViaAPI(request, admin.token);

    // Push the job into "fully disclosed" land — replicates the 100% case
    // from the preview-transparency spec but persisted on a real job.
    const updateRes = await request.put(`api/v1/jobs/${job.id}`, {
      headers: { Authorization: `Bearer ${admin.token}` },
      data: {
        salaryMin: 50_000,
        salaryMax: 80_000,
        salaryCurrency: 'USD',
        salaryPublish: true,
        equityPctMin: 0.0,
        equityPctMax: 1.0,
        signingBonusDisclosed: true,
        signingBonusAmount: 5000,
        workRegime: 'REMOTE',
        timezoneOverlapHours: 4,
        travelPercent: 10,
        teamSize: 8,
        asyncSync: 'ASYNC_FIRST',
        oncallExpectation: 'BUSINESS_HOURS',
        engPmRatio: '5:1',
        engProductRatio: '8:1',
        primaryStack: ['TypeScript', 'React', 'PostgreSQL', 'Docker'],
        interviewStagesCount: 3,
        interviewTotalHoursEstimate: 4.5,
        takehome: true,
        takehomeHours: 4,
      },
    });
    test.skip(
      !updateRes.ok(),
      `PUT job failed: ${updateRes.status()} — backend may not yet expose spec-029 fields`,
    );

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();

    // Panel mounts.
    await expect(pub.transparencyPanel).toBeVisible({ timeout: 10_000 });

    // Score caption visible and shaped like "<int>%".
    await expect(pub.transparencyScore).toBeVisible();
    const scoreText = (await pub.transparencyScore.textContent()) ?? '';
    expect(scoreText).toMatch(/\d+%/);
    const scoreNum = Number(scoreText.replace(/[^\d]/g, ''));
    expect(scoreNum).toBeGreaterThanOrEqual(80);

    // Transparent chip surfaces when score >= 80 (THRESHOLD = 80 in
    // backend TransparencyWeights).
    await expect(pub.transparencyTransparentChip).toBeVisible();

    // All 5 category accordions render.
    for (const cat of [
      'compensation',
      'regime',
      'culture',
      'stack',
      'process',
    ] as const) {
      await expect(
        page.getByTestId(`transparency-panel-cat-${cat}`),
      ).toBeVisible();
    }
  });

  test('Transparent chip is HIDDEN when score < 80 even if panel renders', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'rfs-below-thresh');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;

    const job = await createJobPostingViaAPI(request, admin.token);

    // Sub-threshold disclosure — covers ≥6 fields so the panel mounts but
    // the score should sit below 80% (no salary triple = 20 pts missing).
    const updateRes = await request.put(`api/v1/jobs/${job.id}`, {
      headers: { Authorization: `Bearer ${admin.token}` },
      data: {
        equityPctMin: 0.10,
        equityPctMax: 0.50,
        signingBonusDisclosed: false,
        workRegime: 'REMOTE',
        timezoneOverlapHours: 4,
        travelPercent: 10,
        teamSize: 5,
        asyncSync: 'ASYNC_FIRST',
        oncallExpectation: 'NONE',
        primaryStack: ['TypeScript', 'React', 'PostgreSQL'],
        interviewStagesCount: 3,
        interviewTotalHoursEstimate: 4.0,
        takehome: false,
      },
    });
    test.skip(
      !updateRes.ok(),
      `PUT job failed: ${updateRes.status()} — backend may not expose spec-029 fields`,
    );

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();

    await expect(pub.transparencyPanel).toBeVisible({ timeout: 10_000 });
    const scoreText = (await pub.transparencyScore.textContent()) ?? '';
    const scoreNum = Number(scoreText.replace(/[^\d]/g, ''));
    expect(scoreNum, `expected score below 80, got ${scoreText}`).toBeLessThan(80);
    await expect(pub.transparencyTransparentChip).toHaveCount(0);
  });
});
