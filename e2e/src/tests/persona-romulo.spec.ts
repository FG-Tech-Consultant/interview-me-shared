import { test, expect } from '@playwright/test';
import { deleteAccountViaAPI } from '@utils/helpers';
import { generateValidCpf } from '../utils/cpf';
import romuloData from '../fixtures/romulo-arantes-test-data.json';

test.describe('Romulo Arantes - Full Persona E2E', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(600_000); // 10 min for Ollama responses

  let token: string;
  let profileId: number;
  let profileSlug: string;
  const jobIds: number[] = [];
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();

    // Register
    const regResp = await page.request.post('api/auth/register', {
      data: {
        termsAccepted: true,
        email: romuloData.email,
        password: romuloData.password,
        tenantName: romuloData.tenantName,
        cpf: generateValidCpf(),
      },
    });
    expect(regResp.ok()).toBeTruthy();
    token = (await regResp.json()).token;
    tokens.push(token);

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('create profile', async ({ page }) => {
    const resp = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: romuloData.profile,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    profileId = body.id;
    profileSlug = body.slug;
    expect(body.fullName).toBe(romuloData.profile.fullName);
    expect(body.headline).toBe(romuloData.profile.headline);
  });

  test('add education records', async ({ page }) => {
    for (const edu of romuloData.education) {
      const resp = await page.request.post(`api/profiles/${profileId}/education`, {
        headers: { Authorization: `Bearer ${token}` },
        data: edu,
      });
      expect(resp.status()).toBe(201);
      const body = await resp.json();
      expect(body.institution).toBe(edu.institution);
    }
  });

  test('add job experiences', async ({ page }) => {
    for (const job of romuloData.jobs) {
      const resp = await page.request.post(`api/profiles/${profileId}/job-experiences`, {
        headers: { Authorization: `Bearer ${token}` },
        data: job,
      });
      expect(resp.status()).toBe(201);
      const body = await resp.json();
      jobIds.push(body.id);
      expect(body.company).toBe(job.company);
    }
  });

  test('create projects under jobs', async ({ page }) => {
    for (const project of romuloData.projects) {
      const jobId = jobIds[project.jobIndex];
      expect(jobId).toBeTruthy();
      const { jobIndex, ...projectData } = project;
      const resp = await page.request.post(`api/v1/jobs/${jobId}/projects`, {
        headers: { Authorization: `Bearer ${token}` },
        data: projectData,
      });
      expect(resp.status()).toBe(201);
      const body = await resp.json();
      expect(body.title).toBe(project.title);
    }
  });

  test('verify full profile via GET', async ({ page }) => {
    // Verify profile
    const profileResp = await page.request.get('api/profiles/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();
    expect(profile.fullName).toBe(romuloData.profile.fullName);

    // Verify education
    const eduResp = await page.request.get(`api/profiles/${profileId}/education`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(eduResp.ok()).toBeTruthy();
    const edus = await eduResp.json();
    expect(edus.length).toBe(romuloData.education.length);

    // Verify jobs
    const jobResp = await page.request.get(`api/profiles/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(jobResp.ok()).toBeTruthy();
    const jobs = await jobResp.json();
    expect(jobs.length).toBe(romuloData.jobs.length);

    // Verify projects for each job
    for (const jobId of jobIds) {
      const projResp = await page.request.get(`api/v1/jobs/${jobId}/projects`, {
        headers: { Authorization: `Bearer ${token}` },
      });
      expect(projResp.ok()).toBeTruthy();
    }
  });

  test('access public profile via slug', async ({ page }) => {
    const resp = await page.request.get(`api/public/profiles/${profileSlug}`);
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.fullName).toBe(romuloData.profile.fullName);
  });

  test('recruiter asks about React and frontend experience', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'What frontend technologies does this developer specialize in? How many years of experience with React?' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
    expect(body.sessionToken).toBeTruthy();
  });

  test('recruiter asks about education and background', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'What is the educational background of this developer? Where did they study?' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
  });

  test('recruiter asks about work at Nubank and design systems', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'Tell me about their experience at Nubank. Have they worked with design systems or component libraries?' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
  });

  test('recruiter asks about performance optimization achievements', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'What concrete performance improvements has this developer achieved? Any metrics on bundle size reduction or page load improvements?' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
  });
});
