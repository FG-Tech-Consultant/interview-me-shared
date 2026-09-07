import { test, expect } from '@playwright/test';
import { TEST_EDUCATION_REAL, TEST_JOB_REAL, API } from '@fixtures/test-data';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';

test.describe('Profile Education & Job Experience CRUD', () => {
  test.describe.configure({ mode: 'serial' });

  let token: string;
  let profileId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('profile-assoc');
    token = await registerViaAPI(page, email, 'TestPassword123!', 'Profile Assoc Tenant');
    tokens.push(token);

    // Create a profile first
    const profileResp = await page.request.post(`${API.profiles}`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Profile Assoc Test User',
        headline: 'Testing Education & Job Experience',
      },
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

  test('create education record via API', async ({ page }) => {
    const response = await page.request.post(`${API.profiles}/${profileId}/education`, {
      headers: { Authorization: `Bearer ${token}` },
      data: TEST_EDUCATION_REAL,
    });

    expect(response.status()).toBe(201);
    const body = await response.json();
    expect(body.institution).toBe(TEST_EDUCATION_REAL.institution);
    expect(body.degree).toBe(TEST_EDUCATION_REAL.degree);
    expect(body.startDate).toBe(TEST_EDUCATION_REAL.startDate);
    expect(body.endDate).toBe(TEST_EDUCATION_REAL.endDate);
    expect(body.notes).toBe(TEST_EDUCATION_REAL.notes);
    expect(body.id).toBeTruthy();
  });

  test('retrieve education records via API', async ({ page }) => {
    const response = await page.request.get(`${API.profiles}/${profileId}/education`, {
      headers: { Authorization: `Bearer ${token}` },
    });

    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    expect(body.length).toBeGreaterThanOrEqual(1);

    const edu = body.find((e: any) => e.institution === TEST_EDUCATION_REAL.institution);
    expect(edu).toBeTruthy();
    expect(edu.degree).toBe(TEST_EDUCATION_REAL.degree);
  });

  test('create job experience via API', async ({ page }) => {
    const response = await page.request.post(`${API.profiles}/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
      data: TEST_JOB_REAL,
    });

    expect(response.status()).toBe(201);
    const body = await response.json();
    expect(body.company).toBe(TEST_JOB_REAL.company);
    expect(body.role).toBe(TEST_JOB_REAL.role);
    expect(body.location).toBe(TEST_JOB_REAL.location);
    expect(body.startDate).toBe(TEST_JOB_REAL.startDate);
    expect(body.isCurrent).toBe(true);
    expect(body.employmentType).toBe(TEST_JOB_REAL.employmentType);
    expect(body.responsibilities).toBe(TEST_JOB_REAL.responsibilities);
    expect(body.achievements).toBe(TEST_JOB_REAL.achievements);
    expect(body.id).toBeTruthy();
  });

  test('retrieve job experiences via API', async ({ page }) => {
    const response = await page.request.get(`${API.profiles}/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
    });

    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    expect(body.length).toBeGreaterThanOrEqual(1);

    const job = body.find((j: any) => j.company === TEST_JOB_REAL.company);
    expect(job).toBeTruthy();
    expect(job.role).toBe(TEST_JOB_REAL.role);
    expect(job.isCurrent).toBe(true);
  });
});
