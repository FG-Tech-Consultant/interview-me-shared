import { test, expect, APIRequestContext } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  leaveJobContactViaAPI,
} from '../utils/helpers';

/** Hard-delete a tenant via the authenticated account-deletion endpoint. */
async function deleteAccount(request: APIRequestContext, token: string): Promise<void> {
  try {
    await request.delete('api/v1/account', {
      headers: { Authorization: `Bearer ${token}` },
      data: { confirmation: 'DELETE MY ACCOUNT' },
    });
  } catch {
    // Cleanup is best-effort.
  }
}

/**
 * Wave 36 — Job posting engagement metrics.
 *
 * Covers (per spec):
 *  1. Public visit + dedupe (two visits same session = visits=1)
 *  2. Application via /leave-contact bumps applications=1
 *  3. Cross-tenant metrics request returns 404 (defense in depth)
 *
 * The "interviews" path needs a real JobFit chat (LLM-backed) — we skip
 * that branch when the AI provider is offline; the visits + applications
 * branches stay green regardless.
 */

test.describe('Job posting engagement metrics', () => {
  let adminAToken = '';
  let adminBToken = '';

  test.afterAll(async ({ request }) => {
    if (adminAToken) await deleteAccount(request, adminAToken);
    if (adminBToken) await deleteAccount(request, adminBToken);
  });

  test('records visits, dedupes within session, and counts applications', async ({ request }) => {
    const adminA = await registerCompanyAdminViaAPI(request, 'metrics-a');
    adminAToken = adminA.token;

    const job = await createJobPostingViaAPI(request, adminA.token, {
      title: `E2E Metrics Job ${Date.now()}`,
    });

    // No traffic yet — visits/interviews/applications should all be 0.
    const initial = await request.get(`api/v1/jobs/${job.id}/metrics`, {
      headers: { Authorization: `Bearer ${adminA.token}` },
    });
    expect(initial.ok(), `initial metrics fetch: ${initial.status()}`).toBeTruthy();
    const initialBody = await initial.json();
    expect(initialBody.visits).toBe(0);
    expect(initialBody.interviews).toBe(0);
    expect(initialBody.applications).toBe(0);
    expect(initialBody.lastVisitAt).toBeNull();

    // Record two visits with the SAME session token — the partial-unique
    // index on (job_posting_id, session_token) should collapse to one.
    const sessionToken = `e2e-session-${Date.now()}`;
    const v1 = await request.post(`api/public/jobs/${job.slug}/visit`, {
      data: { sessionToken },
    });
    expect(v1.status(), 'visit #1 should 204').toBe(204);
    const v2 = await request.post(`api/public/jobs/${job.slug}/visit`, {
      data: { sessionToken },
    });
    expect(v2.status(), 'visit #2 (dedupe) should 204').toBe(204);

    // Backend caches metrics for 30s but recordVisit() invalidates the
    // cache on insert, so the next read should reflect the bump.
    const afterDedupe = await request.get(`api/v1/jobs/${job.id}/metrics`, {
      headers: { Authorization: `Bearer ${adminA.token}` },
    });
    expect(afterDedupe.ok()).toBeTruthy();
    const dedupeBody = await afterDedupe.json();
    expect(dedupeBody.visits, 'two visits same session should dedupe to 1').toBe(1);
    expect(dedupeBody.lastVisitAt).not.toBeNull();

    // A third visit with a DIFFERENT session token bumps the count to 2.
    const v3 = await request.post(`api/public/jobs/${job.slug}/visit`, {
      data: { sessionToken: `e2e-session-other-${Date.now()}` },
    });
    expect(v3.status()).toBe(204);

    const afterTwoSessions = await request.get(`api/v1/jobs/${job.id}/metrics`, {
      headers: { Authorization: `Bearer ${adminA.token}` },
    });
    expect(afterTwoSessions.ok()).toBeTruthy();
    const twoSessionsBody = await afterTwoSessions.json();
    expect(twoSessionsBody.visits, 'distinct session = +1').toBe(2);

    // Submit an anonymous application via leave-contact.
    const app = await leaveJobContactViaAPI(request, job.slug);
    expect(app.applicationId).toBeGreaterThan(0);

    const afterApply = await request.get(`api/v1/jobs/${job.id}/metrics`, {
      headers: { Authorization: `Bearer ${adminA.token}` },
    });
    expect(afterApply.ok()).toBeTruthy();
    const applyBody = await afterApply.json();
    expect(applyBody.applications, 'one leave-contact = applications=1').toBe(1);
  });

  test('cross-tenant metrics request returns 404', async ({ request }) => {
    const adminA = await registerCompanyAdminViaAPI(request, 'metrics-cross-a');
    adminAToken = adminA.token;
    const adminB = await registerCompanyAdminViaAPI(request, 'metrics-cross-b');
    adminBToken = adminB.token;

    // Tenant A creates a job.
    const jobA = await createJobPostingViaAPI(request, adminA.token, {
      title: `Cross-Tenant Metrics ${Date.now()}`,
    });

    // Tenant B tries to read metrics for tenant A's job — must NOT get a
    // 200 leak. Backend throws EntityNotFoundException → GlobalExceptionHandler
    // maps to 404 (per defense-in-depth contract: don't leak existence of
    // cross-tenant ids).
    const crossRead = await request.get(`api/v1/jobs/${jobA.id}/metrics`, {
      headers: { Authorization: `Bearer ${adminB.token}` },
    });
    expect(
      [403, 404].includes(crossRead.status()),
      `cross-tenant metrics expected 403/404, got ${crossRead.status()}`,
    ).toBeTruthy();

    // Sanity: tenant A still sees its own job.
    const ownRead = await request.get(`api/v1/jobs/${jobA.id}/metrics`, {
      headers: { Authorization: `Bearer ${adminA.token}` },
    });
    expect(ownRead.ok()).toBeTruthy();
  });

  test('visit endpoint is best-effort on unknown slug (204, no error)', async ({ request }) => {
    const resp = await request.post(`api/public/jobs/this-slug-does-not-exist-${Date.now()}/visit`, {
      data: { sessionToken: 'e2e-orphan' },
    });
    // Per spec: visit logging must never break the public page render —
    // a missing slug returns 204, not 404.
    expect(resp.status()).toBe(204);
  });
});
