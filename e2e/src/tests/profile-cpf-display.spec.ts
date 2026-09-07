import { test, expect } from '@playwright/test';
import { ProfilePage } from '../pages';
import {
  loginViaAPI,
  registerViaAPI,
  setAuthAndNavigate,
  uniqueEmail,
} from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';

/**
 * 2026-05-06 PM feedback (Profile Info CPF surface) — these tests
 * cover three contracts:
 *   1. A user with a CPF on file sees it formatted and read-only with
 *      a green "valid" status icon.
 *   2. A user without a CPF (legacy / pre-CPF-gate signups) sees a
 *      yellow warning + a link to /account/complete-profile.
 *   3. The PUT /api/profiles/{id} endpoint silently ignores any
 *      attempt to mutate the cpf field via the request body — server
 *      side immutability proof.
 */
test.describe('Profile Info — CPF display + immutability', () => {
  test('user with CPF sees formatted, read-only field with valid status', async ({ page }) => {
    const email = uniqueEmail('cpf-valid');
    const password = 'TestPassword123!';
    const tenantName = `CPF Display Test ${Date.now()}`;
    const cpf = generateValidCpf();

    const token = await registerViaAPI(page, email, password, tenantName, cpf);
    test.skip(!token, 'register failed — backend may be down');

    // Create a profile via API so the editor has something to render.
    const createResp = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'CPF Display QA',
        headline: 'Profile editor CPF surface QA',
      },
    });
    expect(createResp.ok(), `profile create failed: ${createResp.status()}`).toBeTruthy();

    await setAuthAndNavigate(page, token, 'profile');

    const profilePage = new ProfilePage(page);
    await profilePage.expectPageLoaded();

    // CPF persisted as digits-only — the BE formats to 123.456.789-00.
    const expectedFormatted = `${cpf.slice(0, 3)}.${cpf.slice(3, 6)}.${cpf.slice(6, 9)}-${cpf.slice(9)}`;
    await profilePage.expectCpfValidAndReadOnly(expectedFormatted);
  });

  test('legacy user without CPF sees missing-CPF warning + complete-profile link', async ({ page }) => {
    // Registration requires a CPF, so a "legacy" user can't be created
    // via the public API. We mock GET /api/profiles/me to return cpf=null
    // — which is exactly what the BE returns for a pre-CPF-gate user.
    // This is a FE-rendering contract test; the BE null path is covered
    // by the unit test on ProfileMapper.toResponseWithCpf.
    const email = uniqueEmail('cpf-missing');
    const password = 'TestPassword123!';
    const tenantName = `CPF Missing Test ${Date.now()}`;
    const cpf = generateValidCpf();
    const token = await registerViaAPI(page, email, password, tenantName, cpf);
    test.skip(!token, 'register failed — backend may be down');

    const createResp = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: { fullName: 'Legacy CPF QA' },
    });
    expect(createResp.ok(), `profile create failed: ${createResp.status()}`).toBeTruthy();
    const created = await createResp.json();

    // Intercept the profile-fetch and strip the cpf to simulate a
    // legacy user. The interceptor only fires for the editor's
    // useCurrentProfile query.
    await page.route('**/api/profiles/me', async (route) => {
      const response = await route.fetch();
      const body = await response.json();
      body.cpf = null;
      await route.fulfill({
        status: response.status(),
        headers: response.headers(),
        body: JSON.stringify(body),
      });
    });
    // Also patch the by-id read in case the editor uses it.
    await page.route(`**/api/profiles/${created.id}`, async (route) => {
      const response = await route.fetch();
      const body = await response.json();
      body.cpf = null;
      await route.fulfill({
        status: response.status(),
        headers: response.headers(),
        body: JSON.stringify(body),
      });
    });
    // /auth/me CPF surface (commit 4eed6c7) — the editor reads CPF from
    // /auth/me first when no Profile exists, so a legacy-user simulation
    // also needs cpf=null on this endpoint, otherwise the editor falls
    // back to the User-row CPF and never renders the missing warning.
    //
    // We deliberately keep cpfRequired=false even though cpf=null — the
    // RequireCpf route guard would otherwise redirect to /account/complete-
    // profile and we'd never reach the editor. This simulates the (now
    // historic) "legacy user past the gate without a CPF" state.
    await page.route('**/api/auth/me', async (route) => {
      const response = await route.fetch();
      const body = await response.json();
      body.cpf = null;
      body.cpfRequired = false;
      await route.fulfill({
        status: response.status(),
        headers: response.headers(),
        body: JSON.stringify(body),
      });
    });

    await setAuthAndNavigate(page, token, 'profile');

    const profilePage = new ProfilePage(page);
    await profilePage.expectPageLoaded();
    await profilePage.expectCpfMissing();

    // The link points at the (forthcoming) /account/complete-profile
    // page which the Gap A agent ships in parallel. We assert the
    // href ends with the canonical subpath-aware URL.
    const href = await profilePage.cpfCompleteLink.getAttribute('href');
    expect(href).toContain('/interviewme-app/account/complete-profile');
  });

  test('user with CPF but no Profile row yet — editor reads CPF from /auth/me, not 404 /profiles/me', async ({ page }) => {
    // 2026-05-07 bug fix — Fernando reported: "eu entrei com google, dei
    // meu cpf mas no perfil ficou 'CPF nao cadastrado Clique aqui para
    // completar'". Reproduces the case where /api/profiles/me returns
    // 404 (no profile row yet) but the User row carries the CPF.
    // Pre-fix: ProfileForm read profile?.cpf only and rendered "missing".
    // Post-fix: ProfileForm reads /auth/me.cpf which is authoritative.
    const email = uniqueEmail('cpf-no-profile');
    const password = 'TestPassword123!';
    const tenantName = `CPF No Profile Test ${Date.now()}`;
    const cpf = generateValidCpf();

    const token = await registerViaAPI(page, email, password, tenantName, cpf);
    test.skip(!token, 'register failed — backend may be down');

    // Intentionally do NOT create a Profile via the API — this is the
    // exact state a Google-signup user is in right after the CPF gate
    // (User row carries CPF, Profile row does not exist).

    // Sanity check the precondition: /auth/me reports cpfRequired=false
    // AND the formatted cpf, while /api/profiles/me returns 404.
    const meResp = await page.request.get('api/auth/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(meResp.ok()).toBeTruthy();
    const meBody = await meResp.json();
    expect(meBody.cpfRequired).toBe(false);
    const expectedFormatted = `${cpf.slice(0, 3)}.${cpf.slice(3, 6)}.${cpf.slice(6, 9)}-${cpf.slice(9)}`;
    expect(meBody.cpf).toBe(expectedFormatted);

    const profileMeResp = await page.request.get('api/profiles/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileMeResp.status()).toBe(404);

    // Open the editor — ProfileForm must read the CPF from /auth/me and
    // render the "valid" status, NOT "missing".
    await setAuthAndNavigate(page, token, 'profile');

    const profilePage = new ProfilePage(page);
    await profilePage.expectPageLoaded();
    await profilePage.expectCpfValidAndReadOnly(expectedFormatted);
  });

  test('PUT /api/profiles/{id} silently ignores cpf in body — server-side immutability', async ({ page }) => {
    const email = uniqueEmail('cpf-immutable');
    const password = 'TestPassword123!';
    const tenantName = `CPF Immutable Test ${Date.now()}`;
    const originalCpf = generateValidCpf();

    const token = await registerViaAPI(page, email, password, tenantName, originalCpf);
    test.skip(!token, 'register failed — backend may be down');

    // Create a baseline profile.
    const createResp = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: { fullName: 'Immutability QA' },
    });
    expect(createResp.ok(), `profile create failed: ${createResp.status()}`).toBeTruthy();
    const created = await createResp.json();
    expect(created.cpf).toBeTruthy();
    const cpfBefore = created.cpf;

    // Attempt to mutate cpf via PUT — Jackson drops the unknown field
    // silently because UpdateProfileRequest has no cpf component, and
    // the service layer never copies cpf onto the User entity.
    const otherCpf = generateValidCpf();
    const updateResp = await page.request.put(`api/profiles/${created.id}`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Immutability QA Updated',
        version: created.version,
        cpf: otherCpf, // hostile field — must be ignored
      },
    });
    expect(updateResp.ok(), `update failed: ${updateResp.status()}`).toBeTruthy();
    const updated = await updateResp.json();

    // The response CPF must equal the original (formatted) — the PUT
    // must never overwrite the User.cpf column.
    expect(updated.cpf).toBe(cpfBefore);

    // Confirm via a fresh GET (separate transaction).
    const refetch = await page.request.get(`api/profiles/${created.id}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(refetch.ok()).toBeTruthy();
    const refetched = await refetch.json();
    expect(refetched.cpf).toBe(cpfBefore);
  });
});
