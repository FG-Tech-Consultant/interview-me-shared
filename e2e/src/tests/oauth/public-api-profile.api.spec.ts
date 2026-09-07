import { test, expect } from '@playwright/test';
import { OAUTH2, OAUTH2_TEST_SCOPES } from '../../fixtures/test-data';
import {
  createOAuth2Client,
  getOAuth2Token,
  registerCompanyAdminViaAPI,
} from '../../utils/helpers';

/**
 * Wave 21 — Phase 1: /api/public/v1/profile/me semantics.
 * profile/me references the *user* — meaningless for a client_credentials token
 * (which has no user). The contract is to 403 with a hint that a user-delegated
 * grant (Authorization Code + PKCE, Phase 4) is required.
 */
test.describe('/api/public/v1/profile/me — grant-type semantics', () => {
  test('client_credentials → /profile/me returns 403 with "user-delegated grant" hint', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'profile-me-cc');
    const client = await createOAuth2Client(request, admin.token, 'profile-me-cc', [
      OAUTH2_TEST_SCOPES.profileRead,
    ]);
    const tok = await getOAuth2Token(request, client.clientId, client.clientSecret);

    const response = await request.get(OAUTH2.publicV1.profileMe, {
      headers: { Authorization: `Bearer ${tok.access_token}` },
    });
    expect(response.status()).toBe(403);

    const body = await response.json().catch(async () => {
      const text = await response.text();
      return { detail: text };
    });
    const blob = JSON.stringify(body).toLowerCase();
    // Spec contract: response should explain that a user-delegated grant is needed.
    expect(
      /user-delegated|user delegated|authorization_code|pkce|requires user/.test(blob),
      `expected hint about user-delegated grant in ProblemDetail, got: ${blob.slice(0, 240)}`
    ).toBeTruthy();
  });

  // PKCE / Authorization Code coverage lands in Phase 4. Mark the placeholder.
  test.skip('user-delegated token → /profile/me returns the caller profile (PKCE — Phase 4)', async () => {
    // TODO(Phase 4): once Authorization Code + PKCE flow ships, exchange a code with
    // verifier, decode the access_token to confirm sub=user:<id> and user_id present,
    // then GET /api/public/v1/profile/me and assert it returns the caller's profile
    // (and PUT updates it). Tracked in OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md Phase 4.
  });
});
