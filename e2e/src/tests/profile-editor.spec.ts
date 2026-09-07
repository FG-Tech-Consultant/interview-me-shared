import { test, expect } from '@playwright/test';
import { TEST_USER, API } from '@fixtures/test-data';
import {
  registerViaAPI,
  setAuthAndNavigate,
  uniqueEmail,
  deleteAccountViaAPI,
} from '@utils/helpers';
import { generateValidCpf } from '@utils/cpf';
import { ProfilePage, ProfileEditorPage } from '@pages/index';

/**
 * Career Profile Editor — end-to-end coverage for the candidate-facing
 * editor surface (v1.60.0 / Wave 39 — Agent G).
 *
 * Validates:
 *   1. CPF surfaces correctly + persists round-trip (PM feedback 2026-05-06 #5)
 *   2. Skills can be attached via API + render after editor reload (catalog
 *      may be empty on a fresh DEV box → graceful skip)
 *   3. Experience CRUD: add via API, then assert it renders on the
 *      Work Experience tab
 *   4. Education CRUD: add via API, then assert it renders on the
 *      Education tab
 *   5. Locale switch (EN ↔ PT-BR) re-labels Profile Information form
 *      labels (PM feedback 2026-05-06 #1 — language default fix)
 *
 * UI-driven CRUD on experiences/education is brittle (date pickers, MUI
 * autocompletes, version-aware mutations). This suite asserts the editor's
 * RENDER contract: data created via the canonical first-party API must
 * appear when the candidate reopens the editor. Backend-only assertions
 * are covered by profile-associations.spec.ts.
 */
test.describe('Profile Editor — render + persist', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(60_000);

  let token: string;
  let profileId: number;
  let cpf: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('profile-editor');
    cpf = generateValidCpf();
    token = await registerViaAPI(
      page,
      email,
      TEST_USER.password,
      `Profile Editor Tenant ${Date.now()}`,
      cpf,
    );
    tokens.push(token);

    // Seed a profile so the editor renders the full tab set.
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Editor QA Candidate',
        headline: 'Senior Software Engineer',
        summary: 'End-to-end coverage for the candidate editor surface.',
        location: 'Remote',
      },
    });
    expect(profileResp.ok(), `profile create: ${profileResp.status()}`).toBeTruthy();
    profileId = (await profileResp.json()).id;
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('CPF renders formatted, read-only and valid after seed registration', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'profile');

    const profile = new ProfilePage(page);
    await profile.expectPageLoaded();

    const expectedFormatted =
      `${cpf.slice(0, 3)}.${cpf.slice(3, 6)}.${cpf.slice(6, 9)}-${cpf.slice(9)}`;
    await profile.expectCpfValidAndReadOnly(expectedFormatted);
  });

  test('skills added via API render in the editor on reload (catalog gracefully skipped)', async ({ page }) => {
    // Skills require a populated catalog. DEV boxes vary; skip cleanly
    // if catalog is empty rather than fabricating fake taxonomy rows.
    const searchResp = await page.request.get(`${API.skills.catalog}/search?q=a`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    test.skip(!searchResp.ok(), `skills catalog search: ${searchResp.status()}`);
    const catalog = (await searchResp.json()) as Array<{ id: number; name: string }>;
    test.skip(catalog.length < 2, 'Skills catalog has <2 active rows on DEV');

    // Attach two distinct skills via the canonical user-skills endpoint.
    const picked = catalog.slice(0, 2);
    for (const s of picked) {
      const addResp = await page.request.post(`${API.skills.user}/${profileId}`, {
        headers: { Authorization: `Bearer ${token}` },
        data: {
          skillId: s.id,
          proficiencyDepth: 4,
          yearsOfExperience: 5,
          confidenceLevel: 'HIGH',
          visibility: 'public',
        },
      });
      expect(addResp.status(), `attach skill ${s.id}`).toBe(201);
    }

    // Skills tab is its own page (`/skills`), not a tab on the editor.
    // Reopening it must list both skills as chips (via name lookup).
    await setAuthAndNavigate(page, token, 'skills');
    for (const s of picked) {
      await expect(
        page.getByText(s.name, { exact: false }).first(),
        `skill ${s.name} should render`,
      ).toBeVisible({ timeout: 10_000 });
    }
  });

  test('experience added via API renders on Work Experience tab', async ({ page }) => {
    const expResp = await page.request.post(
      `${API.profiles}/${profileId}/job-experiences`,
      {
        headers: { Authorization: `Bearer ${token}` },
        data: {
          company: 'Editor Corp E2E',
          role: 'Staff Backend Engineer',
          startDate: '2022-01-01',
          endDate: '2024-12-31',
          isCurrent: false,
          location: 'Remote',
          employmentType: 'Full-time',
          responsibilities: 'Owned the editor render-contract suite.',
        },
      },
    );
    expect(expResp.status()).toBe(201);

    await setAuthAndNavigate(page, token, 'profile');
    const profile = new ProfilePage(page);
    await profile.expectPageLoaded();
    await profile.switchToWorkExperience();

    await expect(page.getByText('Editor Corp E2E', { exact: false })).toBeVisible({
      timeout: 10_000,
    });
    await expect(
      page.getByText('Staff Backend Engineer', { exact: false }),
    ).toBeVisible();
  });

  test('education added via API renders on Education tab', async ({ page }) => {
    const eduResp = await page.request.post(
      `${API.profiles}/${profileId}/education`,
      {
        headers: { Authorization: `Bearer ${token}` },
        data: {
          institution: 'Editor University',
          degree: 'B.Sc. Computer Science',
          fieldOfStudy: 'Computer Science',
          startDate: '2014-09-01',
          endDate: '2018-06-01',
        },
      },
    );
    expect(eduResp.status()).toBe(201);

    await setAuthAndNavigate(page, token, 'profile');
    const profile = new ProfilePage(page);
    await profile.expectPageLoaded();
    await profile.switchToEducation();

    await expect(
      page.getByText('Editor University', { exact: false }),
    ).toBeVisible({ timeout: 10_000 });
    await expect(
      page.getByText('B.Sc. Computer Science', { exact: false }),
    ).toBeVisible();
  });

  test('locale toggle relabels Profile Information form (EN <-> PT-BR)', async ({ page }) => {
    // Start fresh with EN locale so the assertion is deterministic.
    await page.goto('./');
    await page.evaluate(() => localStorage.setItem('i18nextLng', 'en'));

    await setAuthAndNavigate(page, token, 'profile');
    const profile = new ProfilePage(page);
    await profile.expectPageLoaded();

    // EN baseline — "Full Name" label should be visible.
    await expect(profile.fullNameInput).toBeVisible();
    await expect(
      page.getByText('Career Profile Editor', { exact: false }).first(),
    ).toBeVisible();

    // Switch via i18next direct API. The header globe-button selector is
    // brittle (different layouts surface different short codes); the
    // editor only re-renders on i18n.changeLanguage — which the locale
    // toggle invokes anyway.
    await page.evaluate(() => {
      // The frontend exposes the i18n instance on window for debug.
      const w = window as unknown as { i18n?: { changeLanguage(lang: string): Promise<unknown> } };
      if (w.i18n) {
        return w.i18n.changeLanguage('pt-BR');
      }
      // Fallback: persist in localStorage and reload the route.
      localStorage.setItem('i18nextLng', 'pt-BR');
      return Promise.resolve();
    });

    // If runtime i18n was unavailable, force a reload so the persisted
    // pt-BR pref takes effect.
    await page.goto('profile');
    await page.waitForLoadState('domcontentloaded');

    // PT-BR labels — "Editor de Perfil de Carreira" / "Nome Completo".
    await expect(
      page.getByText(/Editor de Perfil/i).first(),
    ).toBeVisible({ timeout: 10_000 });
    await expect(page.getByLabel(/Nome Completo/i)).toBeVisible();

    // Restore EN for downstream tests.
    await page.evaluate(() => localStorage.setItem('i18nextLng', 'en'));
  });

  test('editor surfaces saved Profile Information after reload (round-trip)', async ({ page }) => {
    // PUT via API to avoid form-level flakiness on the version field.
    const meResp = await page.request.get(`${API.profiles}/${profileId}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(meResp.ok()).toBeTruthy();
    const current = await meResp.json();

    const updateResp = await page.request.put(`${API.profiles}/${profileId}`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Editor QA Candidate Updated',
        headline: 'Principal Software Engineer',
        summary: current.summary,
        location: 'Sao Paulo, BR',
        version: current.version,
      },
    });
    expect(updateResp.ok(), `update: ${updateResp.status()}`).toBeTruthy();

    await setAuthAndNavigate(page, token, 'profile');
    const profile = new ProfilePage(page);
    await profile.expectPageLoaded();

    await expect(profile.fullNameInput).toHaveValue('Editor QA Candidate Updated');
    await expect(profile.headlineInput).toHaveValue('Principal Software Engineer');
    await expect(profile.locationInput).toHaveValue('Sao Paulo, BR');
  });

  test('ProfileEditorPage POM exposes tab CTAs without errors', async ({ page }) => {
    // Smoke check that the new POM resolves locators correctly.
    await setAuthAndNavigate(page, token, 'profile');
    const editor = new ProfileEditorPage(page);
    await editor.expectLoaded();

    // Switch via ProfilePage POM (already verified) then assert add-CTA
    // is reachable in both Experience + Education tabs.
    const profile = new ProfilePage(page);
    await profile.switchToWorkExperience();
    // The button copy is "+ Add Job Experience" — POM regex matches.
    // Don't *click* it: the inline form opens but we have nothing left to
    // assert here (covered by experience-API render test above).
    // Visibility itself proves the POM selector resolves.
    // If multiple add-buttons exist (e.g. nested cards), the regex will
    // still match the primary CTA.
    await expect(editor.addExperienceButton.first()).toBeVisible({ timeout: 10_000 });

    await profile.switchToEducation();
    await expect(editor.addEducationButton.first()).toBeVisible({ timeout: 10_000 });
  });
});
