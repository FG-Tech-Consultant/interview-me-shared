import { test, expect } from '@playwright/test';
import { TEST_SKILL_ADD, API } from '@fixtures/test-data';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';

test.describe('Skills CRUD', () => {
  test.describe.configure({ mode: 'serial' });

  let token: string;
  let profileId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('skills-crud');
    token = await registerViaAPI(page, email, 'TestPassword123x', 'Skills Test Tenant');
    tokens.push(token);

    // Create profile
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: { fullName: 'Skills Test User', headline: 'Testing Skills' },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profileBody = await profileResp.json();
    profileId = profileBody.id;
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('search skill catalog', async ({ page }) => {
    const response = await page.request.get(`${API.skills.catalog}/search?q=Java`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(response.ok()).toBeTruthy();
    const skills = await response.json();
    // Catalog may be empty - that's OK
    expect(Array.isArray(skills)).toBeTruthy();
  });

  test('add skill to profile when catalog has skills', async ({ page }) => {
    // Search for any skill
    const searchResp = await page.request.get(`${API.skills.catalog}/search?q=a`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    const skills = await searchResp.json();

    if (skills.length === 0) {
      test.skip(true, 'No skills in catalog - skipping add test');
      return;
    }

    const skillId = skills[0].id;
    const response = await page.request.post(`${API.skills.user}/${profileId}`, {
      headers: { Authorization: `Bearer ${token}` },
      data: { skillId, ...TEST_SKILL_ADD },
    });

    expect(response.status()).toBe(201);
    const body = await response.json();
    expect(body.id).toBeTruthy();
    expect(body.skill).toBeTruthy();
    expect(body.proficiencyDepth).toBe(TEST_SKILL_ADD.proficiencyDepth);
    expect(body.yearsOfExperience).toBe(TEST_SKILL_ADD.yearsOfExperience);
  });

  test('retrieve user skills by profile', async ({ page }) => {
    const response = await page.request.get(`${API.skills.user}/${profileId}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    // Response is a map of category -> skills[]
    expect(typeof body).toBe('object');
  });

  test('user skills list starts empty for new profile', async ({ browser }) => {
    // Create a completely fresh user to verify empty state
    const page = await browser.newPage();
    const freshEmail = uniqueEmail('skills-crud');
    const freshToken = await registerViaAPI(page, freshEmail, 'TestPassword123x', 'Fresh Skills Tenant');
    tokens.push(freshToken);

    // Create fresh profile
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${freshToken}` },
      data: { fullName: 'Fresh Skills User', headline: 'Empty Skills' },
    });
    const freshProfile = await profileResp.json();

    // Get skills - should be empty
    const response = await page.request.get(`${API.skills.user}/${freshProfile.id}`, {
      headers: { Authorization: `Bearer ${freshToken}` },
    });
    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    // Empty map means no skills
    expect(Object.keys(body).length).toBe(0);
    await page.close();
  });
});
