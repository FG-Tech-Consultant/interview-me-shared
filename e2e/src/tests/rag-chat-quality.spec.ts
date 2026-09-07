import { test, expect } from '@playwright/test';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI } from '@utils/helpers';
import fernandoData from '../fixtures/fernando-gomes-test-data.json';
import ragTestsData from '../fixtures/rag-tests-data.json';

/**
 * RAG Chat Quality Tests - Data-Driven
 *
 * Tests that the public career assistant chat can answer
 * real-world recruiter questions about a fully loaded profile.
 *
 * Test cases are defined in rag-tests-data.json for easy extension.
 * Uses Fernando Gomes persona data with all content types:
 * profile summary, education, jobs, projects, stories, and skills.
 */
test.describe('RAG Chat Quality - Fernando Gomes', () => {
  test.setTimeout(600_000); // 10 min for Ollama responses

  let token: string;
  let profileId: number;
  let profileSlug: string;
  const jobIds: number[] = [];
  const projectIds: number[] = [];
  const tokens: string[] = [];

  // Generous timeout for setup API calls that trigger Ollama embeddings
  const API_TIMEOUT = 120_000;

  test.beforeAll(async ({ browser }, testInfo) => {
    testInfo.setTimeout(900_000); // 15 min for setup with Ollama embeddings (cold start ~40s + ~55 embeddings)
    const page = await browser.newPage();

    // 1. Register
    const email = uniqueEmail('rag-chat');
    const tenantName = `RAG Chat Test ${Date.now()}`;
    token = await registerViaAPI(page, email, 'TestPassword123x', tenantName);
    tokens.push(token);
    const headers = { Authorization: `Bearer ${token}` };

    // 2. Create profile with full summary (retry once on 500 from slug collision)
    let profileResp = await page.request.post('api/profiles', {
      headers,
      data: fernandoData.profile,
      timeout: API_TIMEOUT,
    });
    if (profileResp.status() === 500) {
      console.log('Profile creation returned 500 (likely slug collision), retrying...');
      await page.waitForTimeout(1000);
      profileResp = await page.request.post('api/profiles', {
        headers,
        data: fernandoData.profile,
        timeout: API_TIMEOUT,
      });
    }
    if (!profileResp.ok()) {
      const errBody = await profileResp.text();
      console.log(`Profile creation failed: status=${profileResp.status()} body=${errBody}`);
    }
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();
    profileId = profile.id;
    profileSlug = profile.slug;

    // 3. Add education
    for (const edu of fernandoData.education) {
      const resp = await page.request.post(`api/profiles/${profileId}/education`, {
        headers,
        data: edu,
        timeout: API_TIMEOUT,
      });
      expect(resp.status()).toBe(201);
    }

    // 4. Add job experiences
    for (const job of fernandoData.jobs) {
      const resp = await page.request.post(`api/profiles/${profileId}/job-experiences`, {
        headers,
        data: job,
        timeout: API_TIMEOUT,
      });
      expect(resp.status()).toBe(201);
      const body = await resp.json();
      jobIds.push(body.id);
    }

    // 5. Add projects under jobs
    for (const project of fernandoData.projects) {
      const jobId = jobIds[project.jobIndex];
      expect(jobId).toBeTruthy();
      const { jobIndex, ...projectData } = project;
      const resp = await page.request.post(`api/v1/jobs/${jobId}/projects`, {
        headers,
        data: projectData,
        timeout: API_TIMEOUT,
      });
      expect(resp.status()).toBe(201);
      const body = await resp.json();
      projectIds.push(body.id);
    }

    // 6. Add stories under projects
    for (const story of fernandoData.stories) {
      const projectId = projectIds[story.projectIndex];
      expect(projectId).toBeTruthy();
      const { projectIndex, ...storyData } = story;
      const resp = await page.request.post(`api/v1/projects/${projectId}/stories`, {
        headers,
        data: storyData,
        timeout: API_TIMEOUT,
      });
      expect(resp.status()).toBe(201);
    }

    // 7. Add skills (search catalog for each skill name)
    let skillsAdded = 0;
    for (const skill of fernandoData.skills) {
      const searchResp = await page.request.get(
        `api/v1/skills/catalog/search?q=${encodeURIComponent(skill.name)}`,
        { headers, timeout: API_TIMEOUT }
      );
      if (!searchResp.ok()) continue;
      const catalogSkills = await searchResp.json();
      const match = catalogSkills.find(
        (s: any) => s.name.toLowerCase() === skill.name.toLowerCase()
      ) || catalogSkills[0];
      if (!match) continue;

      const resp = await page.request.post(`api/v1/skills/user/${profileId}`, {
        headers,
        data: {
          skillId: match.id,
          proficiencyDepth: skill.proficiencyDepth,
          yearsOfExperience: skill.yearsOfExperience,
          confidenceLevel: skill.confidenceLevel,
          visibility: 'public',
        },
        timeout: API_TIMEOUT,
      });
      if (resp.status() === 201) skillsAdded++;
    }
    console.log(`Setup complete: ${fernandoData.jobs.length} jobs, ${fernandoData.projects.length} projects, ${fernandoData.stories.length} stories, ${skillsAdded} skills added`);

    // Wait for embeddings to be generated
    await page.waitForTimeout(5000);
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  // Helper to send chat message
  async function askChat(page: any, question: string) {
    const resp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: { message: question },
      timeout: 600_000,
    });
    expect(resp.ok()).toBeTruthy();
    return resp.json();
  }

  // Case-insensitive keyword check
  function countMatches(text: string, keywords: string[]): { matched: string[]; missed: string[] } {
    const lower = text.toLowerCase();
    const matched = keywords.filter(kw => lower.includes(kw.toLowerCase()));
    const missed = keywords.filter(kw => !lower.includes(kw.toLowerCase()));
    return { matched, missed };
  }

  // Generate test cases from the JSON fixture
  for (const tc of ragTestsData.tests) {
    test(`[${tc.id}] ${tc.description}`, async ({ page }) => {
      const body = await askChat(page, tc.question);
      expect(body.message).toBeTruthy();
      expect(body.message.length).toBeGreaterThan(20);

      const { matched, missed } = countMatches(body.message, tc.expectedKeywords);
      const minRequired = tc.minMatchCount || 1;

      console.log(`\n=== ${tc.id} ===`);
      console.log(`Question: ${tc.question}`);
      console.log(`Answer: ${body.message}`);
      console.log(`Keywords matched: [${matched.join(', ')}] (${matched.length}/${tc.expectedKeywords.length})`);
      if (missed.length > 0) {
        console.log(`Keywords missed: [${missed.join(', ')}]`);
      }
      console.log(`Required: ${minRequired}, Got: ${matched.length}`);

      expect(
        matched.length,
        `Expected at least ${minRequired} keywords from [${tc.expectedKeywords.join(', ')}] in response, but only found [${matched.join(', ')}]. Full response:\n${body.message}`
      ).toBeGreaterThanOrEqual(minRequired);
    });
  }
});
