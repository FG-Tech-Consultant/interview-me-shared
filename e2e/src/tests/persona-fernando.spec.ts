import { test, expect } from '@playwright/test';
import { deleteAccountViaAPI } from '@utils/helpers';
import { generateValidCpf } from '../utils/cpf';
import fernandoData from '../fixtures/fernando-gomes-test-data.json';

test.describe('Fernando Gomes - Full Persona E2E', () => {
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
        email: fernandoData.email,
        password: fernandoData.password,
        tenantName: fernandoData.tenantName,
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
      data: fernandoData.profile,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    profileId = body.id;
    profileSlug = body.slug;
    expect(body.fullName).toBe(fernandoData.profile.fullName);
    expect(body.headline).toBe(fernandoData.profile.headline);
  });

  test('add education records', async ({ page }) => {
    for (const edu of fernandoData.education) {
      const resp = await page.request.post(`api/profiles/${profileId}/education`, {
        headers: { Authorization: `Bearer ${token}` },
        data: edu,
      });
      expect(resp.status()).toBe(201);
      const body = await resp.json();
      expect(body.institution).toBe(edu.institution);
      expect(body.degree).toBe(edu.degree);
    }
  });

  test('add job experiences', async ({ page }) => {
    for (const job of fernandoData.jobs) {
      const resp = await page.request.post(`api/profiles/${profileId}/job-experiences`, {
        headers: { Authorization: `Bearer ${token}` },
        data: job,
      });
      expect(resp.status()).toBe(201);
      const body = await resp.json();
      jobIds.push(body.id);
      expect(body.company).toBe(job.company);
      expect(body.role).toBe(job.role);
    }
  });

  test('create projects under jobs', async ({ page }) => {
    for (const project of fernandoData.projects) {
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
      expect(body.role).toBe(project.role);
    }
  });

  test('verify full profile via GET', async ({ page }) => {
    // Verify profile
    const profileResp = await page.request.get('api/profiles/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();
    expect(profile.fullName).toBe(fernandoData.profile.fullName);

    // Verify education
    const eduResp = await page.request.get(`api/profiles/${profileId}/education`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(eduResp.ok()).toBeTruthy();
    const edus = await eduResp.json();
    expect(edus.length).toBe(fernandoData.education.length);

    // Verify jobs
    const jobResp = await page.request.get(`api/profiles/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(jobResp.ok()).toBeTruthy();
    const jobs = await jobResp.json();
    expect(jobs.length).toBe(fernandoData.jobs.length);

    // Verify projects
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
    expect(body.fullName).toBe(fernandoData.profile.fullName);
  });

  test('recruiter asks about Java experience', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'What is the main technology stack and how many years of experience does this professional have with Java?' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
    expect(body.sessionToken).toBeTruthy();
  });

  test('recruiter asks about education background', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'Does this professional have a formal education? What university did they attend?' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
  });

  test('recruiter asks about tech lead experience and projects', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'Has this professional worked as a tech lead? Tell me about their projects and experience with microservices or legacy modernization.' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
  });

  test('recruiter asks about achievements and impact', async ({ page }) => {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: 'What concrete results and achievements has this professional delivered? Any metrics on reduced incidents or improved systems?' },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    const body = await resp.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
  });
});
