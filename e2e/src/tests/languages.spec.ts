import { test, expect } from '@playwright/test';
import path from 'path';
import { API, ROUTES, TEST_USER } from '../fixtures/test-data';
import {
  registerViaAPI,
  setAuthAndNavigate,
  deleteAccountViaAPI,
  uniqueEmail,
} from '../utils/helpers';

/**
 * Languages Feature – E2E Tests
 *
 * Self-contained flow: register → create profile → add/edit/delete languages → verify public profile.
 */

const FIXTURE_ZIP = path.resolve(
  __dirname,
  '../fixtures/linkedin-export-sanitized.zip'
);

test.describe('Languages CRUD', () => {
  test.describe.configure({ mode: 'serial' });

  let token: string;
  let profileId: number;
  let profileVersion: number;
  let slug: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('languages');
    token = await registerViaAPI(page, email, TEST_USER.password, 'Languages Test Tenant');
    tokens.push(token);

    // Create profile
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Languages Test User',
        headline: 'Testing Languages',
        summary: 'E2E test user for languages feature',
        location: 'Test City',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profileBody = await profileResp.json();
    profileId = profileBody.id;
    profileVersion = profileBody.version;

    // Set a slug for public profile testing
    const slugResp = await page.request.put(
      `${API.profiles}/${profileId}/slug`,
      {
        headers: { Authorization: `Bearer ${token}` },
        data: { slug: `lang-test-${Date.now()}` },
      }
    );
    if (slugResp.ok()) {
      const slugBody = await slugResp.json();
      slug = slugBody.slug;
    }

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('Languages tab is visible in Profile Editor', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.profile);

    // Tab index 3 should be "Languages"
    const tabs = page.locator('.MuiTab-root');
    await expect(tabs.nth(3)).toContainText(/languages/i);
  });

  test('add a language via the form', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.profile);

    // Click on Languages tab (index 3)
    await page.locator('.MuiTab-root').nth(3).click();

    // Should show empty state
    await expect(page.getByText(/no languages added/i)).toBeVisible();

    // Click add button
    await page.getByRole('button', { name: /add language/i }).click();

    // Select language from Autocomplete — type then pick from dropdown
    const languageInput = page.getByRole('combobox', { name: /language/i });
    await languageInput.fill('English');
    await page.getByRole('option', { name: 'English' }).click();

    // Select proficiency
    await page.getByLabel(/proficiency level/i).click();
    await page.getByRole('option', { name: /fluent/i }).click();

    // Submit
    await page.getByRole('button', { name: /^add$/i }).click();

    // Wait for the save to complete and verify the language appears
    await expect(page.getByText('English - Fluent')).toBeVisible({ timeout: 10_000 });
  });

  test('add a second language', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.profile);
    await page.locator('.MuiTab-root').nth(3).click();

    // First language should already be there
    await expect(page.getByText('English - Fluent')).toBeVisible();

    // Add another
    await page.getByRole('button', { name: /add language/i }).click();
    const languageInput = page.getByRole('combobox', { name: /language/i });
    await languageInput.fill('Portuguese');
    await page.getByRole('option', { name: 'Portuguese' }).click();
    await page.getByLabel(/proficiency level/i).click();
    await page.getByRole('option', { name: /native/i }).click();
    await page.getByRole('button', { name: /^add$/i }).click();

    await expect(page.getByText('Portuguese - Native')).toBeVisible({ timeout: 10_000 });
  });

  test('edit a language proficiency', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.profile);
    await page.locator('.MuiTab-root').nth(3).click();

    // Wait for languages to load
    await expect(page.getByText('English - Fluent')).toBeVisible();

    // Click edit on the first language card (English - Fluent)
    const englishCard = page.locator('.MuiCard-root', { hasText: 'English - Fluent' });
    await englishCard.getByRole('button', { name: /edit/i }).first().click();

    // Change proficiency to Native
    await page.getByLabel(/proficiency level/i).click();
    await page.getByRole('option', { name: /native/i }).click();

    // Submit
    await page.getByRole('button', { name: /update/i }).click();

    // Verify updated
    await expect(page.getByText('English - Native')).toBeVisible({ timeout: 10_000 });
  });

  test('delete a language', async ({ page }) => {
    await setAuthAndNavigate(page, token, ROUTES.profile);
    await page.locator('.MuiTab-root').nth(3).click();

    // Wait for languages to load
    await expect(page.getByText('Portuguese - Native')).toBeVisible();

    // Set up dialog handler before clicking delete
    page.on('dialog', (dialog) => dialog.accept());

    // Click delete on Portuguese
    const portugueseCard = page.locator('.MuiCard-root', { hasText: 'Portuguese - Native' });
    await portugueseCard.getByRole('button', { name: /delete/i }).first().click();

    // Portuguese should be gone
    await expect(page.getByText('Portuguese - Native')).not.toBeVisible({ timeout: 10_000 });

    // English should still be there
    await expect(page.getByText('English - Native')).toBeVisible();
  });

  test('verify languages via profile API', async ({ page }) => {
    const profileResp = await page.request.get(`${API.profiles}/me`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileResp.ok()).toBeTruthy();
    const body = await profileResp.json();

    expect(body.languages).toBeDefined();
    expect(body.languages).toContain('English - Native');
    expect(body.languages).not.toContain('Portuguese - Native');
  });

  test('languages appear on public profile', async ({ page }) => {
    if (!slug) {
      test.skip(true, 'Slug not set - skipping public profile test');
      return;
    }

    const publicResp = await page.request.get(API.publicProfile(slug));
    expect(publicResp.ok()).toBeTruthy();
    const body = await publicResp.json();

    expect(body.languages).toBeDefined();
    expect(body.languages).toContain('English - Native');
  });
});

test.describe('Languages via LinkedIn Import', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(120_000);

  let token: string;
  let profileId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('languages');
    token = await registerViaAPI(page, email, TEST_USER.password, 'Languages Import Test');
    tokens.push(token);

    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Languages Import User',
        headline: 'Testing Language Import',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const body = await profileResp.json();
    profileId = body.id;

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('LinkedIn import includes languages with proficiency mapping', async ({ page }) => {
    const fs = await import('fs');
    const fileBuffer = fs.readFileSync(FIXTURE_ZIP);

    // Upload ZIP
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

    // Confirm import with MERGE strategy
    const confirmResp = await page.request.post(API.linkedinImport.confirm, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        previewId: uploadBody.previewId,
        strategy: 'MERGE',
      },
    });
    expect(confirmResp.ok()).toBeTruthy();

    // Verify languages were imported with proficiency
    const profileResp = await page.request.get(`${API.profiles}/me`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profileBody = await profileResp.json();

    expect(profileBody.languages).toBeDefined();
    expect(profileBody.languages.length).toBeGreaterThan(0);

    // Verify at least one language has the "Name - Level" format
    const hasFormattedLanguage = profileBody.languages.some(
      (lang: string) => lang.includes(' - ')
    );
    expect(hasFormattedLanguage).toBeTruthy();
  });
});
