import { test, expect } from '@playwright/test';
import { TEST_EDUCATION_REAL, TEST_JOB_REAL, API } from '@fixtures/test-data';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';

test.describe('Public Career Assistant Chat', () => {
  test.describe.configure({ mode: 'serial' });
  // LLM responses can be slow with Ollama
  test.setTimeout(600_000); // 10 minutes

  let token: string;
  let profileSlug: string;
  let sessionToken: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('public-chat');
    token = await registerViaAPI(page, email, 'TestPassword123x', 'Chat Test Tenant');
    tokens.push(token);

    // Create profile
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Chat Test Professional',
        headline: 'Senior Software Engineer with 10+ years experience',
        summary: 'Full-stack engineer specializing in Java, Spring Boot, and distributed systems.',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();
    const profileId = profile.id;
    profileSlug = profile.slug;

    // Add education
    const eduResp = await page.request.post(`${API.profiles}/${profileId}/education`, {
      headers: { Authorization: `Bearer ${token}` },
      data: TEST_EDUCATION_REAL,
    });
    expect(eduResp.status()).toBe(201);

    // Add job experience
    const jobResp = await page.request.post(`${API.profiles}/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
      data: TEST_JOB_REAL,
    });
    expect(jobResp.status()).toBe(201);
    const job = await jobResp.json();

    // Add a project under the job
    const projResp = await page.request.post(`api/v1/jobs/${job.id}/projects`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        title: 'Payment Gateway Modernization',
        context: 'Migrated legacy payment processing from Spring 2.x to Spring 3.x',
        role: 'Tech Lead',
        teamSize: 4,
        techStack: ['Java', 'Spring Boot', 'PostgreSQL'],
        architectureType: 'Microservices',
        visibility: 'public',
      },
    });
    expect(projResp.status()).toBe(201);

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('send first message to career assistant (no auth required)', async ({ page }) => {
    const response = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      // NO Authorization header - this is a public endpoint
      data: {
        message: 'What are the main skills and experience of this professional?',
      },
      timeout: 600_000,
    });

    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
    expect(body.sessionToken).toBeTruthy();
    expect(body.messageId).toBeTruthy();

    // Save session token for follow-up
    sessionToken = body.sessionToken;
  });

  test('send follow-up message using session token', async ({ page }) => {
    test.skip(!sessionToken, 'No session token from previous test');

    const response = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: {
        message: 'Can you tell me more about their recent projects?',
        sessionToken: sessionToken,
      },
      timeout: 600_000,
    });

    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    expect(body.message).toBeTruthy();
    expect(body.message.length).toBeGreaterThan(10);
    // Same session token should be returned
    expect(body.sessionToken).toBe(sessionToken);
  });
});
