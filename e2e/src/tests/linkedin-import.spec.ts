import { test, expect } from '@playwright/test';
import path from 'path';
import { API, ROUTES, TEST_USER } from '../fixtures/test-data';
import { LinkedInImportPage } from '../pages/LinkedInImportPage';
import {
  registerViaAPI,
  setAuthAndNavigate,
  deleteAccountViaAPI,
  uniqueEmail,
} from '../utils/helpers';

/**
 * LinkedIn ZIP Data Import – E2E Tests
 *
 * Uses a SANITIZED LinkedIn export fixture (linkedin-export-sanitized.zip) —
 * only the 7 CSVs the importer reads, all owner-only. Never restore the full
 * export: it carried private DMs and 2.4k third-party contacts (LGPD).
 * Self-contained flow: register → create profile → import ZIP → verify.
 */

const FIXTURE_ZIP = path.resolve(
  __dirname,
  '../fixtures/linkedin-export-sanitized.zip'
);

test.describe('LinkedIn Import', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(120_000);

  let token: string;
  let profileId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('linkedin-import');
    token = await registerViaAPI(page, email, TEST_USER.password, 'LinkedIn Import Test');
    tokens.push(token);

    // Create a profile (required before import)
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Import Test User',
        headline: 'Testing LinkedIn Import',
        summary: 'E2E test user for LinkedIn import feature',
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

  test('page loads with instructions step', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();
    await importPage.expectStep0Visible();

    // Verify stepper has 4 steps
    const stepLabels = page.locator('.MuiStepLabel-label');
    await expect(stepLabels).toHaveCount(4);
    await expect(stepLabels.nth(0)).toContainText('Download Your Data');
    await expect(stepLabels.nth(1)).toContainText('Upload ZIP File');
    await expect(stepLabels.nth(2)).toContainText('Review & Import');
    await expect(stepLabels.nth(3)).toContainText('Result');
  });

  test('step 0 shows LinkedIn download instructions and link', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();

    // Verify instructions are present
    await expect(page.getByText(/Go to LinkedIn Settings/)).toBeVisible();
    await expect(page.getByText(/you MUST select ALL available fields/)).toBeVisible();
    await expect(page.getByText(/Request archive/)).toBeVisible();

    // Verify the LinkedIn download link
    const link = importPage.linkedinDownloadLink;
    await expect(link).toHaveAttribute('href', 'https://www.linkedin.com/mypreferences/d/download-my-data');
    await expect(link).toHaveAttribute('target', '_blank');

    // Verify warning about wait time
    await expect(page.getByText(/LinkedIn may take a few minutes to several hours/)).toBeVisible();
  });

  test('navigate from step 0 to step 1 and back', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();
    await importPage.expectStep0Visible();

    // Go to step 1
    await importPage.goToStep1();
    await importPage.expectStep1Visible();

    // Go back to step 0
    await importPage.backButton.click();
    await importPage.expectStep0Visible();
  });

  test('upload ZIP and see preview with parsed data', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();

    // Navigate to upload step
    await importPage.goToStep1();
    await importPage.expectStep1Visible();

    // Upload the fixture ZIP
    await importPage.uploadFile(FIXTURE_ZIP);

    // File name should appear
    await expect(page.getByText(/linkedin-export-sanitized/)).toBeVisible();

    // Click upload
    await importPage.clickUpload();

    // Should advance to step 2 - review
    await importPage.expectStep2Visible();

    // Verify profile preview shows Fernando's name
    await expect(page.getByText('Fernando Gomes')).toBeVisible();

    // Verify counts are shown (13 positions from the fixture)
    // The counts appear as cards in the main content area
    const main = page.getByRole('main');
    await expect(main.getByText('Jobs')).toBeVisible();
    await expect(main.getByText('Skills', { exact: true })).toBeVisible();
    await expect(main.getByText('Education', { exact: true })).toBeVisible();
  });

  test('upload ZIP via API and verify preview response', async ({ page }) => {
    // Test the API directly
    const fs = await import('fs');
    const fileBuffer = fs.readFileSync(FIXTURE_ZIP);

    const formData = new FormData();
    formData.append('file', new Blob([fileBuffer], { type: 'application/zip' }), 'test-export.zip');

    const response = await page.request.post(API.linkedinImport.upload, {
      headers: { Authorization: `Bearer ${token}` },
      multipart: {
        file: {
          name: 'test-export.zip',
          mimeType: 'application/zip',
          buffer: fileBuffer,
        },
      },
    });

    expect(response.ok()).toBeTruthy();
    const body = await response.json();

    // Verify preview structure
    expect(body.previewId).toBeTruthy();
    expect(body.counts).toBeDefined();
    expect(body.counts.jobs).toBeGreaterThan(0);
    expect(body.counts.skills).toBeGreaterThan(0);

    // Verify profile data was parsed
    expect(body.profilePreview).toBeDefined();
    expect(body.profilePreview.firstName).toContain('Fernando');
    expect(body.profilePreview.headline).toBeTruthy();
  });

  test('MERGE import completes successfully', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();

    // Navigate to upload step
    await importPage.goToStep1();
    await importPage.expectStep1Visible();

    // Upload ZIP
    await importPage.uploadFile(FIXTURE_ZIP);
    await importPage.clickUpload();

    // Wait for preview
    await importPage.expectStep2Visible();

    // Verify MERGE is selected by default
    await expect(importPage.mergeRadio).toBeChecked();

    // Verify merge info alert is shown
    await expect(page.getByText(/New items will be added/)).toBeVisible();

    // Confirm import
    await importPage.clickConfirm();

    // Should show success
    await importPage.expectImportSuccess();

    // Verify success message
    await expect(page.getByText('Successfully imported your LinkedIn data')).toBeVisible();

    // Verify imported counts chips are shown
    await expect(page.getByText(/jobs:/i).first()).toBeVisible();

    // View Profile button should be present
    await expect(importPage.viewProfileButton).toBeVisible();

    // Import Another button should be present
    await expect(importPage.importAnotherButton).toBeVisible();
  });

  test('import history is shown after successful import', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();

    // Wait for history to load
    await page.waitForLoadState('networkidle');

    // Import history should be visible
    await importPage.expectHistoryVisible();

    // Verify history table has at least one row
    const historyRows = page.locator('table tbody tr');
    await expect(historyRows.first()).toBeVisible();

    // Should show MERGE strategy chip
    await expect(page.locator('table').getByText('MERGE')).toBeVisible();

    // Should show COMPLETED status chip
    await expect(page.locator('table').getByText('COMPLETED')).toBeVisible();
  });

  test('verify imported data via profile API', async ({ page }) => {
    // Check profile now has jobs from LinkedIn import
    const profileResp = await page.request.get(`${API.profiles}/me`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profileBody = await profileResp.json();

    // Should have imported job experiences
    expect(profileBody.jobs?.length).toBeGreaterThan(0);

    // Should have InComm Payments (first job in the LinkedIn CSV)
    const incommJob = profileBody.jobs?.find(
      (j: { company: string }) => j.company === 'InComm Payments'
    );
    expect(incommJob).toBeTruthy();
    expect(incommJob.role).toBe('Senior Software Engineer');

    // Should have education
    expect(profileBody.education?.length).toBeGreaterThan(0);
  });

  test('verify imported skills via API', async ({ page }) => {
    const skillsResp = await page.request.get(`${API.skills.user}/${profileId}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(skillsResp.ok()).toBeTruthy();
    const skillsBody = await skillsResp.json();

    // Skills should have been imported
    // The response is grouped by category or is an array
    const allSkills = Array.isArray(skillsBody)
      ? skillsBody
      : Object.values(skillsBody).flat();

    expect(allSkills.length).toBeGreaterThan(0);
  });

  test('import history API returns records', async ({ page }) => {
    const historyResp = await page.request.get(API.linkedinImport.history, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(historyResp.ok()).toBeTruthy();
    const history = await historyResp.json();

    expect(Array.isArray(history)).toBe(true);
    expect(history.length).toBeGreaterThan(0);

    const latest = history[0];
    expect(latest.status).toBe('COMPLETED');
    expect(latest.strategy).toBe('MERGE');
    expect(latest.itemCounts).toBeDefined();
    expect(latest.itemCounts.jobs).toBeGreaterThan(0);
  });
});

test.describe('LinkedIn Import - OVERWRITE Strategy', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(120_000);

  let token: string;
  let profileId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('linkedin-overwrite');
    token = await registerViaAPI(page, email, TEST_USER.password, 'LinkedIn Overwrite Test');
    tokens.push(token);

    // Create a profile with existing data
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Overwrite Test User',
        headline: 'Existing Data User',
        summary: 'User with pre-existing data',
        location: 'Test City',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const body = await profileResp.json();
    profileId = body.id;

    // Add a pre-existing job
    await page.request.post(`${API.profiles}/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        company: 'Old Company',
        role: 'Old Role',
        startDate: '2020-01-01',
        isCurrent: false,
      },
    });

    // Add a pre-existing education
    await page.request.post(`${API.profiles}/${profileId}/education`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        institution: 'Old University',
        degree: 'Old Degree',
        startDate: '2015-01-01',
        endDate: '2019-01-01',
      },
    });

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('shows existing data warning', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();

    // Wait for profile data to load
    await page.waitForLoadState('networkidle');

    // Should show warning about existing data
    await expect(page.getByText(/You already have data in your profile/)).toBeVisible({ timeout: 15_000 });
  });

  test('OVERWRITE requires checkbox confirmation', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();

    // Navigate to upload
    await importPage.goToStep1();
    await importPage.uploadFile(FIXTURE_ZIP);
    await importPage.clickUpload();
    await importPage.expectStep2Visible();

    // Select OVERWRITE
    await importPage.selectOverwriteStrategy();

    // Should show overwrite warning
    await expect(page.getByText(/WARNING.*will DELETE all your existing profile data/i)).toBeVisible();

    // Confirm button should be disabled
    await expect(importPage.confirmButton).toBeDisabled();

    // Check the confirmation checkbox
    await importPage.confirmOverwrite();

    // Now confirm button should be enabled
    await expect(importPage.confirmButton).toBeEnabled();

    // Confirm the import
    await importPage.clickConfirm();

    // Should succeed
    await importPage.expectImportSuccess();
  });

  test('OVERWRITE replaces existing data with imported data', async ({ page }) => {
    // Verify the old company is gone
    const profileResp = await page.request.get(`${API.profiles}/me`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profileBody = await profileResp.json();

    // Old Company should be soft-deleted (not in active jobs)
    const oldCompanyJob = profileBody.jobs?.find(
      (j: { company: string }) => j.company === 'Old Company'
    );
    expect(oldCompanyJob).toBeFalsy();

    // InComm Payments (from LinkedIn import) should exist
    const incommJob = profileBody.jobs?.find(
      (j: { company: string }) => j.company === 'InComm Payments'
    );
    expect(incommJob).toBeTruthy();
  });
});

test.describe('LinkedIn Import - Fresh Account (No Profile)', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(120_000);

  let token: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('linkedin-import');
    token = await registerViaAPI(page, email, TEST_USER.password, 'Fresh Import Test');
    tokens.push(token);
    // NO profile creation - this is the point of the test
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('import via API auto-creates profile for fresh account', async ({ page }) => {
    const fs = await import('fs');
    const fileBuffer = fs.readFileSync(FIXTURE_ZIP);

    // Step 1: Upload ZIP
    const uploadResp = await page.request.post(API.linkedinImport.upload, {
      headers: { Authorization: `Bearer ${token}` },
      multipart: {
        file: {
          name: 'test-export.zip',
          mimeType: 'application/zip',
          buffer: fileBuffer,
        },
      },
    });
    expect(uploadResp.ok()).toBeTruthy();
    const uploadBody = await uploadResp.json();
    expect(uploadBody.previewId).toBeTruthy();

    // Step 2: Confirm import (no profile exists yet)
    const confirmResp = await page.request.post(API.linkedinImport.confirm, {
      headers: {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json',
      },
      data: {
        previewId: uploadBody.previewId,
        importStrategy: 'MERGE',
      },
    });
    expect(confirmResp.ok()).toBeTruthy();
    const confirmBody = await confirmResp.json();
    expect(confirmBody.status).toBe('COMPLETED');
    expect(confirmBody.importedCounts.jobs).toBeGreaterThan(0);

    // Step 3: Verify profile was auto-created with LinkedIn data
    const profileResp = await page.request.get(`${API.profiles}/me`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();

    // Profile should have been created from LinkedIn data
    expect(profile.fullName).toContain('Fernando');
    expect(profile.headline).toBeTruthy();
    expect(profile.slug).toBeTruthy();

    // Jobs should have been imported
    expect(profile.jobs?.length).toBeGreaterThan(0);

    // Education should have been imported
    expect(profile.education?.length).toBeGreaterThan(0);
  });

  test('full UI flow: fresh account imports LinkedIn ZIP', async ({ page }) => {
    // Register a new fresh user for the UI test
    const email = uniqueEmail('linkedin-import');
    const uiToken = await registerViaAPI(page, email, TEST_USER.password, 'Fresh UI Import Test');
    tokens.push(uiToken);

    await setAuthAndNavigate(page, uiToken, ROUTES.linkedinImport);

    const importPage = new LinkedInImportPage(page);
    await importPage.expectLoaded();

    // Navigate to upload step
    await importPage.goToStep1();
    await importPage.expectStep1Visible();

    // Upload ZIP
    await importPage.uploadFile(FIXTURE_ZIP);
    await importPage.clickUpload();

    // Wait for preview
    await importPage.expectStep2Visible();

    // Verify Fernando's name in preview
    await expect(page.getByText('Fernando Gomes')).toBeVisible();

    // MERGE should be selected by default
    await expect(importPage.mergeRadio).toBeChecked();

    // Confirm import
    await importPage.clickConfirm();

    // Should show success
    await importPage.expectImportSuccess();
    await expect(page.getByText('Successfully imported your LinkedIn data')).toBeVisible();

    // Verify profile was created - go to profile page
    await importPage.viewProfileButton.click();
    await page.waitForURL(/\/interviewme-app\/profile/);

    // Profile should show Fernando's data in the Full Name input
    await expect(page.getByLabel('Full Name')).toHaveValue(/Fernando/);
  });
});
