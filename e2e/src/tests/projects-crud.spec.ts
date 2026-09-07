import { test, expect } from '@playwright/test';
import { TEST_JOB_REAL, API } from '@fixtures/test-data';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';

const TEST_PROJECT = {
  title: 'Launcher project',
  context: 'The main legacy workflow app used to create and launch new card projects',
  role: 'Tech lead BE java',
  teamSize: 4,
  techStack: ['Java', 'Spring Boot', 'Angular'],
  architectureType: 'Monolith',
  visibility: 'public',
};

test.describe('Project CRUD under Job Experience', () => {
  test.describe.configure({ mode: 'serial' });

  let token: string;
  let profileId: number;
  let jobId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('projects-crud');
    token = await registerViaAPI(page, email, 'TestPassword123x', 'Projects Test Tenant');
    tokens.push(token);

    // Create profile
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: { fullName: 'Projects Test User', headline: 'Testing Projects' },
    });
    expect(profileResp.ok()).toBeTruthy();
    profileId = (await profileResp.json()).id;

    // Create job experience
    const jobResp = await page.request.post(`${API.profiles}/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
      data: TEST_JOB_REAL,
    });
    expect(jobResp.status()).toBe(201);
    jobId = (await jobResp.json()).id;

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('create project under job experience', async ({ page }) => {
    const response = await page.request.post(`api/v1/jobs/${jobId}/projects`, {
      headers: { Authorization: `Bearer ${token}` },
      data: TEST_PROJECT,
    });

    expect(response.status()).toBe(201);
    const body = await response.json();
    expect(body.id).toBeTruthy();
    expect(body.title).toBe(TEST_PROJECT.title);
    expect(body.context).toBe(TEST_PROJECT.context);
    expect(body.role).toBe(TEST_PROJECT.role);
    expect(body.teamSize).toBe(TEST_PROJECT.teamSize);
    expect(body.techStack).toEqual(TEST_PROJECT.techStack);
    expect(body.architectureType).toBe(TEST_PROJECT.architectureType);
    expect(body.visibility).toBe(TEST_PROJECT.visibility);
  });

  test('retrieve projects for job experience', async ({ page }) => {
    const response = await page.request.get(`api/v1/jobs/${jobId}/projects`, {
      headers: { Authorization: `Bearer ${token}` },
    });

    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    expect(body.length).toBeGreaterThanOrEqual(1);
    const project = body.find((p: any) => p.title === TEST_PROJECT.title);
    expect(project).toBeTruthy();
    expect(project.context).toBe(TEST_PROJECT.context);
  });
});
