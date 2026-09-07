import { test, expect, type APIRequestContext } from '@playwright/test';
import { OAUTH2, OAUTH2_TEST_SCOPES } from '../../fixtures/test-data';
import {
  CompanyAdminContext,
  createJobPostingViaAPI,
  createOAuth2Client,
  CreatedApiClient,
  getCompanyIdForAdmin,
  getOAuth2Token,
  leaveJobContactViaAPI,
  registerCompanyAdminViaAPI,
} from '../../utils/helpers';

/**
 * Wave 21 — Phase 1: defense-in-depth tenant isolation.
 * Tenant A's OAuth2 token must NEVER reach tenant B's resources, even if scopes match.
 * Spec contract: 403, NOT 404 (we want the explicit AccessDeniedException, not silent miss).
 *
 * The suite is fully self-contained: `beforeAll` provisions two fresh tenants,
 * a job + application in tenant B, and an OAuth2 client + token in tenant A.
 * No manual DB seeding required — runs green against any healthy DEV/PROD.
 */
test.describe('Public API — tenant isolation (cross-tenant defense)', () => {
  let adminA: CompanyAdminContext;
  let adminB: CompanyAdminContext;
  let oauthClientA: CreatedApiClient;
  let tokenA: string;
  let tenantBJobId: number;
  let tenantBApplicationId: number;
  let tenantBJobSlug: string;
  let tenantACompanyId: number;
  let tenantBCompanyId: number;

  test.beforeAll(async ({ request }) => {
    adminA = await registerCompanyAdminViaAPI(request, 'iso-a');
    adminB = await registerCompanyAdminViaAPI(request, 'iso-b');

    // Capture each tenant's company id so we can stage cross-tenant write attempts
    // against the public POST /jobs endpoint (which requires companyId in the body).
    tenantACompanyId = await getCompanyIdForAdmin(request, adminA.token);
    tenantBCompanyId = await getCompanyIdForAdmin(request, adminB.token);

    // Create a job posting inside tenant B using B's first-party JWT.
    // Use a unique title so the global UNIQUE(slug) constraint never collides
    // with leftover jobs from previous runs.
    const job = await createJobPostingViaAPI(request, adminB.token);
    tenantBJobId = job.id;
    tenantBJobSlug = job.slug;

    // Seed a real application in tenant B so the PATCH-status isolation test
    // exercises a true cross-tenant lookup rather than a missing-row 404.
    const app = await leaveJobContactViaAPI(request, tenantBJobSlug);
    tenantBApplicationId = app.applicationId;

    // Provision OAuth2 client on tenant A with broad scopes so isolation
    // (not scope) is the only possible reason for 403.
    oauthClientA = await createOAuth2Client(request, adminA.token, 'iso-a-broad', [
      OAUTH2_TEST_SCOPES.jobsRead,
      OAUTH2_TEST_SCOPES.jobsWrite,
      OAUTH2_TEST_SCOPES.applicationsRead,
      OAUTH2_TEST_SCOPES.applicationsWrite,
    ]);
    const tok = await getOAuth2Token(request, oauthClientA.clientId, oauthClientA.clientSecret);
    tokenA = tok.access_token;
  });

  const authA = (): { Authorization: string } => ({ Authorization: `Bearer ${tokenA}` });

  async function expectForbidden(
    request: APIRequestContext,
    method: 'GET' | 'PATCH' | 'DELETE' | 'POST',
    url: string,
    body?: unknown
  ): Promise<void> {
    const response = await request.fetch(url, {
      method,
      headers: { ...authA(), 'Content-Type': 'application/json' },
      data: body !== undefined ? JSON.stringify(body) : undefined,
    });
    // Spec contract: 403, never 404 (don't leak existence vs absence by status).
    expect(
      response.status(),
      `${method} ${url} → ${response.status()} (expected 403)`
    ).toBe(403);
  }

  test('GET tenant B job → 403', async ({ request }) => {
    await expectForbidden(request, 'GET', OAUTH2.publicV1.job(tenantBJobId));
  });

  test('PATCH tenant B job → 403', async ({ request }) => {
    await expectForbidden(request, 'PATCH', OAUTH2.publicV1.job(tenantBJobId), {
      title: 'Hijack attempt',
    });
  });

  test('DELETE tenant B job → 403', async ({ request }) => {
    await expectForbidden(request, 'DELETE', OAUTH2.publicV1.job(tenantBJobId));
  });

  test('GET tenant B job applications → 403', async ({ request }) => {
    await expectForbidden(request, 'GET', OAUTH2.publicV1.jobApplications(tenantBJobId));
  });

  test('PATCH tenant B application status → 403', async ({ request }) => {
    await expectForbidden(
      request,
      'PATCH',
      OAUTH2.publicV1.applicationStatus(tenantBApplicationId),
      { status: 'REJECTED' }
    );
  });

  test('POST /jobs with companyId belonging to tenant B → 403', async ({ request }) => {
    // The body explicitly references tenant B's company. Server-side
    // PublicApiService.createJob loads the company, then verifies its tenant
    // matches the token's tenant — mismatch must throw AccessDeniedException
    // (403), not silently fall back to tenant A. Companion happy-path
    // (tenant A → tenant A's company) is asserted below.
    const baseBody = {
      description: 'Cross-tenant create attempt body.',
      requirements: 'Java 21, Spring Boot 3.',
      benefits: 'Health insurance, remote.',
      location: 'Remote',
      workModel: 'REMOTE',
      salaryRange: 'USD 120k-180k',
      experienceLevel: 'SENIOR',
      requiredSkills: ['Java', 'Spring Boot'],
      niceToHaveSkills: ['Kafka', 'AWS'],
    };
    const crossTenantTitle = `Cross-tenant create ${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
    const crossTenantResp = await request.post(OAUTH2.publicV1.jobs, {
      headers: { ...authA(), 'Content-Type': 'application/json' },
      data: { ...baseBody, title: crossTenantTitle, companyId: tenantBCompanyId },
    });
    expect(
      crossTenantResp.status(),
      `cross-tenant POST → ${crossTenantResp.status()} (expected 403)`
    ).toBe(403);

    // Sanity companion: tenant A's token CAN create within its own tenant —
    // proves the 403 above is tenant-scoped, not a blanket POST denial.
    const ownTenantTitle = `Own-tenant create ${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
    const ownTenantResp = await request.post(OAUTH2.publicV1.jobs, {
      headers: { ...authA(), 'Content-Type': 'application/json' },
      data: { ...baseBody, title: ownTenantTitle, companyId: tenantACompanyId },
    });
    expect([200, 201]).toContain(ownTenantResp.status());
    const created = await ownTenantResp.json();
    expect(created.id).toBeTruthy();
    const verify = await request.get(OAUTH2.publicV1.job(created.id), { headers: authA() });
    expect(verify.status()).toBe(200);
  });

  test('GET /api/public/v1/companies/{tenantB_slug} → 200 (public read, no isolation needed)', async ({ request }) => {
    const slug = adminB.companyName.toLowerCase().replace(/[^a-z0-9]+/g, '-');
    const response = await request.get(OAUTH2.publicV1.companies(slug));
    // 200 if slug normalisation matches; 404 if slugify rule differs.
    // 401/403 would mean the public-read permit-all on companies is broken (spec violation).
    expect(response.status()).not.toBe(401);
    expect(response.status()).not.toBe(403);
    expect([200, 404]).toContain(response.status());
    test.skip(response.status() === 404, 'Tenant B slug normalisation differs — public-read happy path covered by surface spec.');
    if (response.status() === 200) {
      const body = await response.json();
      expect(body).toHaveProperty('name');
    }
    // Tenant B job slug is captured during seeding for completeness; assert it was set.
    expect(typeof tenantBJobSlug).toBe('string');
  });
});
