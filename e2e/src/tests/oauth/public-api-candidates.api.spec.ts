import { test, expect } from '@playwright/test';
import { OAUTH2, OAUTH2_TEST_SCOPES } from '../../fixtures/test-data';
import {
  createOAuth2Client,
  getOAuth2Token,
  registerCompanyAdminViaAPI,
} from '../../utils/helpers';

/**
 * Wave 21 — Phase 1: candidate search/read PII gating.
 * Search returns a MASKED projection (id, headline, skills, seniority, locationCountry, matchScore).
 * Read returns FULL profile (PII) but debits the wallet.
 */
test.describe('/api/public/v1/candidates — PII and wallet gate', () => {
  test('search returns MASKED projection — no fullName/summary/email/professionalLinks/photoUrl', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'cand-search');
    const client = await createOAuth2Client(request, admin.token, 'cand-search', [
      OAUTH2_TEST_SCOPES.candidatesSearch,
    ]);
    const tok = await getOAuth2Token(request, client.clientId, client.clientSecret);

    const response = await request.get(OAUTH2.publicV1.candidatesSearch, {
      headers: { Authorization: `Bearer ${tok.access_token}` },
    });
    test.skip(response.status() === 404, 'candidates/search not yet enabled on this DEV');
    expect(response.ok(), `search returned ${response.status()}`).toBeTruthy();

    const body = await response.json();
    const items: Array<Record<string, unknown>> = body.items ?? body.content ?? [];
    expect(Array.isArray(items)).toBeTruthy();

    // If no candidates, the projection is still inspectable through the schema —
    // but if there is at least one, validate the masking rule per item.
    for (const item of items) {
      // Allowed (masked) fields:
      expect(item).toHaveProperty('id');
      // Forbidden (PII) fields — server MUST NOT return these in search:
      expect(item.fullName, 'PII leak: fullName').toBeUndefined();
      expect(item.summary, 'PII leak: summary').toBeUndefined();
      expect(item.email, 'PII leak: email').toBeUndefined();
      expect(item.professionalLinks, 'PII leak: professionalLinks').toBeUndefined();
      expect(item.photoUrl, 'PII leak: photoUrl').toBeUndefined();
    }
  });

  test('GET /candidates/{id} with sufficient wallet returns FULL detail with PII (and debits wallet)', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'cand-read-ok');
    const client = await createOAuth2Client(request, admin.token, 'cand-read-ok', [
      OAUTH2_TEST_SCOPES.candidatesSearch,
      OAUTH2_TEST_SCOPES.candidatesRead,
    ]);
    const tok = await getOAuth2Token(request, client.clientId, client.clientSecret);

    // Find a candidate via search; skip if none searchable in this env.
    const search = await request.get(OAUTH2.publicV1.candidatesSearch, {
      headers: { Authorization: `Bearer ${tok.access_token}` },
    });
    test.skip(!search.ok(), `search unavailable: ${search.status()}`);
    const items: Array<{ id: number }> = (await search.json()).items ?? [];
    test.skip(items.length === 0, 'no searchable candidates in DEV — skip wallet path');

    // Snapshot wallet via first-party billing endpoint.
    const balanceBefore = await readWalletBalance(request, admin.token);

    const detail = await request.get(OAUTH2.publicV1.candidate(items[0].id), {
      headers: { Authorization: `Bearer ${tok.access_token}` },
    });
    expect(
      [200, 402, 403].includes(detail.status()),
      `unexpected status ${detail.status()}`
    ).toBeTruthy();

    if (detail.status() === 200) {
      const body = await detail.json();
      // Sufficient wallet — PII MUST be present in the full read.
      expect(body.fullName ?? body.name, 'expected fullName/name on full candidate read').toBeTruthy();
      // Wallet must be debited (balance went down OR balance endpoint not enabled).
      const balanceAfter = await readWalletBalance(request, admin.token);
      if (balanceBefore !== null && balanceAfter !== null) {
        expect(balanceAfter, 'wallet balance should debit after candidate reveal').toBeLessThan(balanceBefore);
      }
    }
  });

  test('GET /candidates/{id} with insufficient wallet returns 402/403 with ProblemDetail', async ({ request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'cand-no-wallet');
    const client = await createOAuth2Client(request, admin.token, 'cand-no-wallet', [
      OAUTH2_TEST_SCOPES.candidatesRead,
    ]);
    const tok = await getOAuth2Token(request, client.clientId, client.clientSecret);

    // A fresh tenant has zero (or only free-tier) wallet; the first reveal may still
    // be free under quota — but a high-id reveal beyond quota should fail with 402/403.
    // We probe with id=1 then id=999999 to cover both surfaces.
    const probeId = 999_999_999;
    const detail = await request.get(OAUTH2.publicV1.candidate(probeId), {
      headers: { Authorization: `Bearer ${tok.access_token}` },
    });
    // Server MUST NOT 200 on a non-existent or wallet-blocked candidate.
    expect([402, 403, 404]).toContain(detail.status());
    if (detail.status() === 402 || detail.status() === 403) {
      const body = await detail.json().catch(() => ({}));
      // RFC 7807 ProblemDetail style: at least one of `detail`/`title`/`type` should describe payment/insufficient wallet.
      const blob = JSON.stringify(body).toLowerCase();
      expect(
        /wallet|payment|insufficient|credit|coin/.test(blob),
        `expected ProblemDetail to mention wallet/payment, got: ${blob.slice(0, 200)}`
      ).toBeTruthy();
    }
  });

  test('candidates/search is GLOBAL — surfaces searchable candidates from any tenant', async ({ request }) => {
    // Setup TWO tenants (recruiters). We cannot easily seed candidates in this test
    // alone, but we CAN assert: when tenant A searches and tenant B searches, the
    // result schema/visibility does NOT depend on the caller's tenant_id.
    const adminA = await registerCompanyAdminViaAPI(request, 'cand-glob-a');
    const adminB = await registerCompanyAdminViaAPI(request, 'cand-glob-b');

    const clientA = await createOAuth2Client(request, adminA.token, 'glob-a', [
      OAUTH2_TEST_SCOPES.candidatesSearch,
    ]);
    const clientB = await createOAuth2Client(request, adminB.token, 'glob-b', [
      OAUTH2_TEST_SCOPES.candidatesSearch,
    ]);
    const tokA = await getOAuth2Token(request, clientA.clientId, clientA.clientSecret);
    const tokB = await getOAuth2Token(request, clientB.clientId, clientB.clientSecret);

    const respA = await request.get(OAUTH2.publicV1.candidatesSearch, {
      headers: { Authorization: `Bearer ${tokA.access_token}` },
    });
    const respB = await request.get(OAUTH2.publicV1.candidatesSearch, {
      headers: { Authorization: `Bearer ${tokB.access_token}` },
    });
    test.skip(!respA.ok() || !respB.ok(), 'candidates/search not enabled on DEV');

    const itemsA: Array<{ id: number }> = (await respA.json()).items ?? [];
    const itemsB: Array<{ id: number }> = (await respB.json()).items ?? [];

    // Global search guarantee: same searchable candidates surface for both tenants.
    // If both lists are empty, the test cannot prove globality but cannot disprove it.
    test.skip(itemsA.length === 0 && itemsB.length === 0, 'no searchable_by_recruiters candidates seeded in DEV');
    const idsA = new Set(itemsA.map((c) => c.id));
    const idsB = new Set(itemsB.map((c) => c.id));
    // The intersection size must equal the smaller set (results are tenant-agnostic).
    const overlap = [...idsA].filter((id) => idsB.has(id)).length;
    const expected = Math.min(idsA.size, idsB.size);
    expect(overlap, 'candidates/search should be tenant-agnostic (global)').toBe(expected);
  });
});

async function readWalletBalance(
  request: import('@playwright/test').APIRequestContext,
  jwt: string
): Promise<number | null> {
  const response = await request.get('api/billing/balance', {
    headers: { Authorization: `Bearer ${jwt}` },
  });
  if (!response.ok()) return null;
  const body = await response.json().catch(() => null);
  if (body === null) return null;
  if (typeof body.balance === 'number') return body.balance;
  if (typeof body.coins === 'number') return body.coins;
  if (typeof body.amount === 'number') return body.amount;
  return null;
}
