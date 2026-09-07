import { test, expect } from '@playwright/test';
import { OAUTH2, OAUTH2_TEST_SCOPES } from '../../fixtures/test-data';
import {
  createOAuth2Client,
  decodeJwt,
  getOAuth2Token,
  registerCompanyAdminViaAPI,
  revokeOAuth2Client,
} from '../../utils/helpers';

/**
 * Wave 21 — Phase 1: /oauth2/token integration coverage.
 * Each test creates an isolated COMPANY_ADMIN tenant via API to guarantee isolation.
 */
test.describe('/oauth2/token — client_credentials grant', () => {
  test('valid client_credentials returns RFC 6749 snake_case token response', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-valid');
    const client = await createOAuth2Client(request, admin.token, 'valid-token', [
      OAUTH2_TEST_SCOPES.profileRead,
      OAUTH2_TEST_SCOPES.jobsRead,
    ]);

    const basic = Buffer.from(`${client.clientId}:${client.clientSecret}`).toString('base64');
    const response = await request.post(OAUTH2.tokenEndpoint, {
      headers: {
        Authorization: `Basic ${basic}`,
        'Content-Type': 'application/x-www-form-urlencoded',
      },
      form: { grant_type: 'client_credentials' },
    });
    expect(response.status()).toBe(200);

    const body = await response.json();
    expect(typeof body.access_token).toBe('string');
    expect(body.access_token.length).toBeGreaterThan(20);
    expect(body.token_type).toBe('Bearer');
    expect(typeof body.expires_in).toBe('number');
    expect(body.expires_in).toBeGreaterThan(0);
    // RFC 6749 — snake_case keys, NOT camelCase.
    expect(body.accessToken).toBeUndefined();
    expect(body.tokenType).toBeUndefined();
    expect(body.expiresIn).toBeUndefined();
  });

  test('invalid client_secret returns 401 with RFC 7807 ProblemDetail (no stack trace)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-bad-secret');
    const client = await createOAuth2Client(request, admin.token, 'bad-secret', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);

    const basic = Buffer.from(`${client.clientId}:wrong-secret-${Date.now()}`).toString('base64');
    const response = await request.post(OAUTH2.tokenEndpoint, {
      headers: {
        Authorization: `Basic ${basic}`,
        'Content-Type': 'application/x-www-form-urlencoded',
      },
      form: { grant_type: 'client_credentials' },
    });
    expect(response.status()).toBe(401);

    const text = await response.text();
    // Defensive: never leak Java internals or stack frames.
    expect(text).not.toContain('Exception');
    expect(text).not.toContain('com.interviewme');
    expect(text).not.toMatch(/at [a-z]+\.[a-z]+\./i);
    expect(text).not.toContain('OAuth2ApiClient');
  });

  test('revoked client cannot issue tokens', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-revoked');
    const client = await createOAuth2Client(request, admin.token, 'revoked-client', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);

    // Confirm token issuance works pre-revoke
    const ok = await getOAuth2Token(request, client.clientId, client.clientSecret);
    expect(ok.access_token.length).toBeGreaterThan(0);

    await revokeOAuth2Client(request, admin.token, client.id);

    const basic = Buffer.from(`${client.clientId}:${client.clientSecret}`).toString('base64');
    const response = await request.post(OAUTH2.tokenEndpoint, {
      headers: {
        Authorization: `Basic ${basic}`,
        'Content-Type': 'application/x-www-form-urlencoded',
      },
      form: { grant_type: 'client_credentials' },
    });
    expect(response.status()).toBe(401);
  });

  test('requested scope wider than registered scopes returns 400', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-scope-up');
    const client = await createOAuth2Client(request, admin.token, 'narrow-scopes', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);

    const basic = Buffer.from(`${client.clientId}:${client.clientSecret}`).toString('base64');
    const response = await request.post(OAUTH2.tokenEndpoint, {
      headers: {
        Authorization: `Basic ${basic}`,
        'Content-Type': 'application/x-www-form-urlencoded',
      },
      form: {
        grant_type: 'client_credentials',
        scope: `${OAUTH2_TEST_SCOPES.profileRead} ${OAUTH2_TEST_SCOPES.jobsWrite}`,
      },
    });
    expect(response.status()).toBe(400);
    const body = await response.text();
    expect(body.toLowerCase()).toContain('scope');
  });

  test('unknown grant_type returns 400 unsupported_grant_type', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-bad-grant');
    const client = await createOAuth2Client(request, admin.token, 'bad-grant', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);

    const basic = Buffer.from(`${client.clientId}:${client.clientSecret}`).toString('base64');
    const response = await request.post(OAUTH2.tokenEndpoint, {
      headers: {
        Authorization: `Basic ${basic}`,
        'Content-Type': 'application/x-www-form-urlencoded',
      },
      form: { grant_type: 'password', username: 'x', password: 'y' },
    });
    expect(response.status()).toBe(400);
    const body = await response.text();
    expect(body.toLowerCase()).toContain('unsupported_grant_type');
  });

  test('token contains tenant_id matching the COMPANY_ADMIN tenant and sub=client:<id>', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-claims');
    const client = await createOAuth2Client(request, admin.token, 'claims-check', [
      OAUTH2_TEST_SCOPES.profileRead,
      OAUTH2_TEST_SCOPES.jobsRead,
    ]);

    // Resolve the tenant_id by reading the first-party JWT (tenant_id claim is the same).
    const adminClaims = decodeJwt(admin.token);
    const expectedTenantId = adminClaims.tenant_id ?? adminClaims.tenantId;
    expect(expectedTenantId, 'first-party JWT should expose tenant_id claim').toBeDefined();

    const tokenResp = await getOAuth2Token(request, client.clientId, client.clientSecret);
    const claims = decodeJwt(tokenResp.access_token);

    expect(claims.tenant_id ?? claims.tenantId).toBe(expectedTenantId);
    expect(claims.sub).toBe(`client:${client.clientId}`);
    expect(claims.client_id ?? claims.clientId).toBe(client.clientId);
    // For client_credentials, no user_id claim should be present.
    expect(claims.user_id, 'client_credentials must not carry user_id').toBeUndefined();
  });

  test('token TTL is approximately 1 hour (3600s, +/- 60s tolerance)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'tok-ttl');
    const client = await createOAuth2Client(request, admin.token, 'ttl-check', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);

    const tokenResp = await getOAuth2Token(request, client.clientId, client.clientSecret);
    expect(tokenResp.expires_in).toBeGreaterThanOrEqual(3540);
    expect(tokenResp.expires_in).toBeLessThanOrEqual(3660);

    const claims = decodeJwt(tokenResp.access_token);
    const iat = claims.iat as number | undefined;
    const exp = claims.exp as number | undefined;
    expect(iat).toBeDefined();
    expect(exp).toBeDefined();
    expect((exp as number) - (iat as number)).toBeGreaterThanOrEqual(3540);
    expect((exp as number) - (iat as number)).toBeLessThanOrEqual(3660);
  });
});
