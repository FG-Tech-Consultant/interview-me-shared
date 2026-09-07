import { test, expect } from '@playwright/test';
import { OAUTH2, OAUTH2_TEST_SCOPES } from '../../fixtures/test-data';
import {
  createOAuth2Client,
  getOAuth2Token,
  registerCompanyAdminViaAPI,
} from '../../utils/helpers';

/**
 * Wave 21 — Phase 1: chain isolation between first-party JWT and OAuth2 resource server.
 * The two filter chains must not share filters — first-party tokens cannot reach
 * /api/public/v1/**, and OAuth2 tokens cannot reach /api/v1/**.
 */
test.describe('Public API surface — chain isolation', () => {
  test('first-party JWT cannot access /api/public/v1/jobs (resource server rejects with 401)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'chain-fp');
    const response = await request.get(OAUTH2.publicV1.jobs, {
      headers: { Authorization: `Bearer ${admin.token}` },
    });
    expect(response.status()).toBe(401);
  });

  test('OAuth2 access token cannot access first-party /api/v1/users/me (returns 401)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'chain-oa');
    const client = await createOAuth2Client(request, admin.token, 'cross-chain', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);
    const tokenResp = await getOAuth2Token(request, client.clientId, client.clientSecret);

    const response = await request.get('api/v1/users/me', {
      headers: { Authorization: `Bearer ${tokenResp.access_token}` },
    });
    expect(response.status()).toBe(401);
  });

  test('protected /api/public/v1/jobs without any token returns 401', async ({ request }) => {
    const response = await request.get(OAUTH2.publicV1.jobs);
    expect(response.status()).toBe(401);
  });

  test('legacy /api/public/jobs/{slug} (Wave 1) still serves unauthenticated public reads', async ({ request }) => {
    // We just need ANY known public job slug. We do not have one guaranteed in DEV
    // — gracefully skip when 404, but do NOT skip on 401 (that would be a regression).
    const response = await request.get('api/public/jobs/non-existent-test-slug');
    expect(response.status()).not.toBe(401);
    expect(response.status()).not.toBe(403);
    // Either 200 (unlikely without setup) or 404 — both are valid public unauth responses.
    expect([200, 404]).toContain(response.status());
  });

  test('legacy /api/public/companies/{slug} still serves unauthenticated public reads', async ({ request }) => {
    const response = await request.get('api/public/companies/non-existent-test-co');
    expect(response.status()).not.toBe(401);
    expect(response.status()).not.toBe(403);
    expect([200, 404]).toContain(response.status());
  });

  test('/oauth2/token does NOT require Authorization header (body credentials accepted)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-no-auth-hdr');
    const client = await createOAuth2Client(request, admin.token, 'body-credentials', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);

    const response = await request.post(OAUTH2.tokenEndpoint, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      form: {
        grant_type: 'client_credentials',
        client_id: client.clientId,
        client_secret: client.clientSecret,
      },
    });
    expect(response.status()).toBe(200);
    const body = await response.json();
    expect(body.access_token).toBeTruthy();
  });

  test('/api/public/v1/companies/{slug} is permit-all (no auth header required)', async ({ request }) => {
    const response = await request.get(OAUTH2.publicV1.companies('non-existent-co'));
    // 404 is the expected path; 401 would be a misconfiguration of the resource server chain.
    expect(response.status()).not.toBe(401);
    expect([200, 404]).toContain(response.status());
  });
});
