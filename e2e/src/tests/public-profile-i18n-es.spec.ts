import { test, expect, type Page } from '@playwright/test';
import { LanguageSelector, LegalPage, PublicProfileViewPage } from '@pages/index';
import { I18N_COPY } from '@fixtures/test-data';
import { uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';
import { generateValidCpf } from '@utils/cpf';

/**
 * Spanish (es) as third UI language.
 *
 * Covers:
 * 1. The language menu offers English, Português (Brasil) and Español
 * 2. Picking Español switches public profile copy and the trigger shows "ES"
 * 3. ?lang=es and ?lang=es-MX both force Spanish
 * 4. A browser on es-MX with no stored preference lands in Spanish (detector mapping)
 * 5. With Spanish active, API calls carry Accept-Language: es (backend contract)
 * 6. Legal terms page renders the Spanish heading and version line
 *
 * Data: one throwaway candidate with a public profile (deleted in afterAll).
 * No chat message is sent, so no LLM tokens are consumed.
 */

const TEST_PASSWORD = 'TestPassword123x';
const FULL_NAME = 'i18n ES Test User';

let token: string;
let profileSlug: string;

async function seedProfile(page: Page): Promise<void> {
  const regResp = await page.request.post('api/auth/register', {
    data: { termsAccepted: true, email: uniqueEmail('i18n-es'), password: TEST_PASSWORD, tenantName: 'i18n ES Tenant', cpf: generateValidCpf() },
  });
  test.skip(!regResp.ok(), `Registration unavailable: ${regResp.status()}`);
  token = (await regResp.json()).token;
  const auth = { Authorization: `Bearer ${token}` };

  const profileResp = await page.request.post('api/profiles', {
    headers: auth,
    data: { fullName: FULL_NAME, headline: 'Software Engineer', summary: 'Testing Spanish on public profiles.', location: 'Remote' },
  });
  expect(profileResp.ok(), `Profile creation failed: ${profileResp.status()}`).toBeTruthy();
  const profile = await profileResp.json();
  profileSlug = profile.slug;

  const searchResp = await page.request.get('api/v1/skills/catalog/search?q=Java', { headers: auth });
  const skills = await searchResp.json();
  if (skills.length > 0) {
    const skillResp = await page.request.post(`api/v1/skills/user/${profile.id}`, {
      headers: auth,
      data: { skillId: skills[0].id, proficiencyDepth: 4, yearsOfExperience: 5, confidenceLevel: 'HIGH', visibility: 'public' },
    });
    expect(skillResp.status()).toBe(201);
  }
  const jobResp = await page.request.post(`api/profiles/${profile.id}/job-experiences`, {
    headers: auth,
    data: { company: 'Test Corp', role: 'Software Engineer', startDate: '2020-01-01', endDate: '2023-06-30', isCurrent: false, location: 'Remote', employmentType: 'Full-time', visibility: 'public' },
  });
  expect(jobResp.status()).toBe(201);
  const eduResp = await page.request.post(`api/profiles/${profile.id}/education`, {
    headers: auth,
    data: { degree: 'B.Sc. Computer Science', institution: 'Test University', fieldOfStudy: 'Computer Science', startDate: '2015-01-01', endDate: '2019-12-31', visibility: 'public' },
  });
  expect(eduResp.status()).toBe(201);
}

test.describe('Spanish (es) UI language', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(60_000);

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    await seedProfile(page);
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    if (!token) return;
    const page = await browser.newPage();
    await deleteAccountViaAPI(page, token);
    await page.close();
  });

  test('language menu offers Español and switches public profile copy', async ({ page }) => {
    const selector = new LanguageSelector(page);
    const profile = new PublicProfileViewPage(page);
    await selector.presetStoredLocale('en');
    await profile.goto(profileSlug);
    await profile.expectLoaded(FULL_NAME);
    await profile.expectCopy(I18N_COPY.en);

    await selector.open('en');
    await selector.expectOffersAllLocales();
    await selector.option('es').click();

    await profile.expectCopy(I18N_COPY.es);
    await selector.expectActive('es');
  });

  for (const lang of ['es', 'es-MX']) {
    test(`?lang=${lang} forces Spanish over a stored English preference`, async ({ page }) => {
      const selector = new LanguageSelector(page);
      const profile = new PublicProfileViewPage(page);
      await selector.presetStoredLocale('en');
      await profile.goto(profileSlug, lang);
      await profile.expectLoaded(FULL_NAME);
      await profile.expectCopy(I18N_COPY.es);
      await selector.expectActive('es');
    });
  }

  test('API requests carry Accept-Language: es when Spanish is active', async ({ page }) => {
    const selector = new LanguageSelector(page);
    const profile = new PublicProfileViewPage(page);
    await selector.presetStoredLocale('es');
    const apiRequest = await profile.gotoCapturingApiRequest(profileSlug);
    expect(apiRequest.headers()['accept-language']).toBe('es');
  });

  test('legal terms page renders in Spanish', async ({ page }) => {
    const legal = new LegalPage(page);
    await legal.switchLanguageInit('es');
    await legal.gotoTerms();
    await expect(legal.termsRoot).toBeVisible();
    await legal.expectTermsHeading(I18N_COPY.es.termsTitle);
    await expect(page.getByText(I18N_COPY.es.termsVersionLine)).toBeVisible();
  });

  test('es-MX browser without a stored preference lands in Spanish', async ({ browser }) => {
    // Fresh context = empty localStorage; the test runner still applies baseURL.
    const context = await browser.newContext({ locale: 'es-MX' });
    const page = await context.newPage();
    const selector = new LanguageSelector(page);
    const profile = new PublicProfileViewPage(page);
    await profile.goto(profileSlug);
    await profile.expectLoaded(FULL_NAME);
    await profile.expectCopy(I18N_COPY.es);
    await selector.expectActive('es');
    await context.close();
  });
});
