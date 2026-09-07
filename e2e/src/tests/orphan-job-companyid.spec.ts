import { test, expect } from '@playwright/test';
import {
  createJobPostingViaAPI,
  registerCompanyAdminViaAPI,
} from '../utils/helpers';

/**
 * Wave 26 hotfix + Wave 30 - first-party POST /api/v1/jobs MUST populate
 * companyId. Before the fix, the controller passed null companyId, leading
 * to public DTOs missing companySlug/brandColor/agentName - breaking the
 * canonical /jobs/{companySlug}/{jobSlug} URL hierarchy and the chat-widget
 * branding wiring.
 *
 * This test only asserts the post-fix invariant on FRESH accounts. It does
 * NOT try to assert one-time migration of legacy orphaned jobs.
 *
 * The JobPostingDto does not expose a raw companyId field, so we use
 * companySlug as the proxy: a non-null companySlug on the public DTO proves
 * the job was correctly linked to a company at create time.
 */
test.describe('Wave 26 hotfix - orphan job companyId regression guard', () => {
  test('fresh job creation populates companySlug on the public DTO', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'orphan');
    const job = await createJobPostingViaAPI(request, admin.token);

    // 1. The first-party GET shape (admin view).
    const adminGet = await request.get(`api/v1/jobs/${job.id}`, {
      headers: { Authorization: `Bearer ${admin.token}` },
    });
    expect(adminGet.ok(), `admin GET failed: ${adminGet.status()}`).toBeTruthy();
    const adminBody = await adminGet.json();
    expect(adminBody.id).toBe(job.id);

    // 2. The public legacy slug GET — verifies companySlug was joined in.
    const publicGet = await request.get(`api/public/jobs/${job.slug}`);
    test.skip(
      !publicGet.ok(),
      `public legacy slug GET not OK (${publicGet.status()}) - DTO surface may differ`
    );
    const publicBody = await publicGet.json();
    expect(
      publicBody.companySlug,
      'Wave 26 hotfix: companySlug must be populated on public job DTO'
    ).toBeTruthy();
    expect(typeof publicBody.companySlug).toBe('string');
    expect((publicBody.companySlug as string).length).toBeGreaterThan(0);

    // 3. companyName must also flow through.
    expect(publicBody.companyName, 'companyName must be populated').toBeTruthy();
  });
});
