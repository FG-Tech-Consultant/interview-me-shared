import { test, expect } from '@playwright/test';
import path from 'path';
import { API, ROUTES, TEST_USER } from '../fixtures/test-data';
import { LinkedInAnalyzerPage } from '../pages/LinkedInAnalyzerPage';
import {
  registerViaAPI,
  setAuthAndNavigate,
  deleteAccountViaAPI,
  uniqueEmail,
} from '../utils/helpers';

/**
 * LinkedIn Profile Analyzer – E2E Tests
 *
 * Self-contained flow: register → create profile → upload PDF → verify analysis.
 * Analysis requires AI/LLM so tests handle potential timeouts and failures gracefully.
 */

const FIXTURE_PDF = path.resolve(
  __dirname,
  '../fixtures/test-linkedin-profile.pdf'
);

test.describe('LinkedIn Analyzer', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(120_000);

  let token: string;
  let profileId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('linkedin-analyzer');
    token = await registerViaAPI(page, email, TEST_USER.password, 'LinkedIn Analyzer Test');
    tokens.push(token);

    // Create a profile (required before analysis)
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Analyzer Test User',
        headline: 'Testing LinkedIn Analyzer',
        summary: 'E2E test user for LinkedIn analyzer feature',
        location: 'Test City',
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

  test('page loads with title and upload area', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinAnalyzer);

    const analyzerPage = new LinkedInAnalyzerPage(page);
    await analyzerPage.expectLoaded();
    await analyzerPage.expectUploadAreaVisible();
  });

  test('upload area accepts PDF file and shows file info', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinAnalyzer);

    const analyzerPage = new LinkedInAnalyzerPage(page);
    await analyzerPage.expectLoaded();

    // Upload the test PDF
    await analyzerPage.uploadFile(FIXTURE_PDF);

    // File name should appear after selection
    await expect(page.getByText('test-linkedin-profile.pdf')).toBeVisible();

    // Analyze button should be visible
    await expect(analyzerPage.analyzeButton).toBeVisible();

    // Clear button should be visible
    await expect(analyzerPage.clearButton).toBeVisible();
  });

  test('clear button resets the upload area', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinAnalyzer);

    const analyzerPage = new LinkedInAnalyzerPage(page);
    await analyzerPage.expectLoaded();

    // Upload a file
    await analyzerPage.uploadFile(FIXTURE_PDF);
    await expect(page.getByText('test-linkedin-profile.pdf')).toBeVisible();

    // Click clear
    await analyzerPage.clearButton.click();

    // Upload area should show drop zone again
    await analyzerPage.expectUploadAreaVisible();
  });

  test('upload PDF via API and start analysis', async ({ page }) => {
    const fs = await import('fs');
    const fileBuffer = fs.readFileSync(FIXTURE_PDF);

    const response = await page.request.post(`${API.linkedin}/analyze`, {
      headers: { Authorization: `Bearer ${token}` },
      multipart: {
        file: {
          name: 'test-linkedin-profile.pdf',
          mimeType: 'application/pdf',
          buffer: fileBuffer,
        },
        profileId: String(profileId),
      },
      timeout: 60_000,
    });

    // Analysis may fail if AI/LLM is unavailable or slow
    test.skip(!response.ok(), 'LinkedIn analysis API unavailable or timed out');
    const body = await response.json();

    // Should return an analysis ID and status
    expect(body.analysisId).toBeTruthy();
    expect(body.status).toBeTruthy();
    expect(['PENDING', 'IN_PROGRESS', 'COMPLETED', 'FAILED']).toContain(body.status);
  });

  test('analysis history API returns records after analysis', async ({ page }) => {
    const response = await page.request.get(`${API.linkedin}/analyses`, {
      headers: { Authorization: `Bearer ${token}` },
      params: { profileId: String(profileId), page: '0', size: '10' },
    });

    expect(response.ok()).toBeTruthy();
    const body = await response.json();

    expect(body.content).toBeDefined();
    expect(Array.isArray(body.content)).toBe(true);
    expect(body.content.length).toBeGreaterThan(0);

    const latest = body.content[0];
    expect(latest.id).toBeTruthy();
    expect(latest.status).toBeTruthy();
    expect(latest.pdfFilename).toBeTruthy();
  });

  test('analysis result shows score or handles AI failure', async ({ page }) => {
    // Get the latest analysis
    const historyResp = await page.request.get(`${API.linkedin}/analyses`, {
      headers: { Authorization: `Bearer ${token}` },
      params: { profileId: String(profileId), page: '0', size: '10' },
    });
    const history = await historyResp.json();
    const analysisId = history.content[0].id;

    // Poll for completion (AI may take time)
    let analysis;
    for (let i = 0; i < 20; i++) {
      const resp = await page.request.get(`${API.linkedin}/analyses/${analysisId}`, {
        headers: { Authorization: `Bearer ${token}` },
      });
      expect(resp.ok()).toBeTruthy();
      analysis = await resp.json();

      if (analysis.status === 'COMPLETED' || analysis.status === 'FAILED') {
        break;
      }
      await page.waitForTimeout(3000);
    }

    if (analysis.status === 'COMPLETED') {
      // Verify score and sections
      expect(analysis.overallScore).toBeGreaterThanOrEqual(0);
      expect(analysis.overallScore).toBeLessThanOrEqual(100);
      expect(analysis.sections).toBeDefined();
      expect(analysis.sections.length).toBeGreaterThan(0);

      // Each section should have a name and score
      for (const section of analysis.sections) {
        expect(section.sectionName).toBeTruthy();
        expect(section.sectionScore).toBeGreaterThanOrEqual(0);
        expect(section.sectionScore).toBeLessThanOrEqual(100);
      }
    } else {
      // AI is unavailable - skip but don't fail
      test.skip(true, `Analysis ended with status ${analysis.status} - AI may be unavailable`);
    }
  });

  test('UI displays analysis results when completed', async ({ page }) => {
    // Check if we have a completed analysis
    const historyResp = await page.request.get(`${API.linkedin}/analyses`, {
      headers: { Authorization: `Bearer ${token}` },
      params: { profileId: String(profileId), page: '0', size: '10' },
    });
    const history = await historyResp.json();
    const completedAnalysis = history.content.find(
      (a: { status: string }) => a.status === 'COMPLETED'
    );

    if (!completedAnalysis) {
      test.skip(true, 'No completed analysis available - AI may be unavailable');
      return;
    }

    await setAuthAndNavigate(page, token, ROUTES.linkedinAnalyzer);

    const analyzerPage = new LinkedInAnalyzerPage(page);
    await analyzerPage.expectLoaded();

    // History should be visible since we have analyses
    await analyzerPage.expectHistoryVisible();

    // Click on the completed analysis to view details
    const viewButton = page.locator('table tbody tr').first().getByRole('button');
    await viewButton.click();

    // Should show results
    await analyzerPage.expectResultsVisible();

    // Verify "out of 100" text
    await expect(page.getByText('out of 100')).toBeVisible();
  });

  test('analysis history shows in UI after analysis', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinAnalyzer);

    const analyzerPage = new LinkedInAnalyzerPage(page);
    await analyzerPage.expectLoaded();

    // Wait for history data to load
    await page.waitForLoadState('networkidle');

    // History section should be visible
    await analyzerPage.expectHistoryVisible();

    // Table should have at least one row
    const historyRows = page.locator('table tbody tr');
    await expect(historyRows.first()).toBeVisible();

    // Should show status chip
    const statusChip = page.locator('table').getByText(/COMPLETED|PENDING|IN_PROGRESS|FAILED/);
    await expect(statusChip.first()).toBeVisible();
  });
});
