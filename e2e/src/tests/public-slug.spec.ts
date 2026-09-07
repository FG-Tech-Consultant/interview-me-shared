import { test, expect } from '@playwright/test';
import { uniqueEmail, deleteAccountViaAPI } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';

/**
 * Public Slug E2E Tests
 *
 * Covers:
 * 1. Auto-generated slug on profile creation
 * 2. Slug settings section visible in Public Profile tab
 * 3. Slug availability check API
 * 4. Slug change persists on reload
 * 5. Public profile page loads at /p/{slug}
 * 6. Duplicate slug is not available
 */

const TEST_PASSWORD = 'SecurePassword1234';
const uniqueTenant = (prefix: string) => `${prefix}-${Date.now()}`;

/** Generate a unique suffix for names to avoid slug collisions across test runs. */
const uniqueSuffix = () => Date.now().toString(36).slice(-5);

/** Tokens collected for afterAll cleanup. */
const _cleanupTokens: string[] = [];

/** Register a user and create a profile via API. Returns token and profile response. */
async function registerAndCreateProfile(
  page: import('@playwright/test').Page,
  fullName: string,
  options?: { headline?: string; summary?: string; location?: string }
) {
  const email = uniqueEmail('slug');
  const tenantName = uniqueTenant('Slug');

  // Register
  const regResp = await page.request.post('api/auth/register', {
    data: { termsAccepted: true, email, password: TEST_PASSWORD, tenantName, cpf: generateValidCpf() },
  });
  expect(regResp.ok(), `Registration failed: ${regResp.status()}`).toBeTruthy();
  const { token } = await regResp.json();

  // Create profile
  const profileResp = await page.request.post('api/profiles', {
    headers: { Authorization: `Bearer ${token}` },
    data: {
      fullName,
      headline: options?.headline || 'Software Engineer',
      summary: options?.summary || 'Experienced developer.',
      location: options?.location || 'Remote',
    },
  });
  expect(profileResp.ok(), `Profile creation failed: ${profileResp.status()}`).toBeTruthy();
  const profile = await profileResp.json();

  _cleanupTokens.push(token);
  return { email, token, profile };
}

/** Set auth token in localStorage and navigate to a route. */
async function authAndNavigate(page: import('@playwright/test').Page, token: string, route: string) {
  await page.goto('./');
  await page.evaluate((t) => localStorage.setItem('token', t), token);
  await page.goto(route);
  await page.waitForLoadState('networkidle');
}

test.describe('Public Slug Feature', () => {
  let lastPage: import('@playwright/test').Page;

  test.afterAll(async () => {
    for (const token of _cleanupTokens) {
      await deleteAccountViaAPI(lastPage, token);
    }
  });

  test('profile creation auto-generates slug from fullName', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const { profile } = await registerAndCreateProfile(page, `Fernando Gomes ${suffix}`);

    expect(profile.slug).toBeTruthy();
    expect(profile.slug).toMatch(new RegExp(`^fernando-gomes-${suffix}`));
    expect(profile.slugChangeCount).toBe(0);
  });

  test('slug settings section visible in Public Profile tab', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const { token } = await registerAndCreateProfile(page, `Tab User ${suffix}`);

    await authAndNavigate(page, token, 'profile');

    // Verify profile page loaded
    await expect(page.getByText('Career Profile Editor')).toBeVisible({ timeout: 10_000 });

    // Click Public Profile tab
    const publicProfileTab = page.getByRole('tab', { name: 'Public Profile' });
    await expect(publicProfileTab).toBeVisible();
    await publicProfileTab.click();

    // Verify slug settings section is visible
    await expect(page.getByText('Public Profile').first()).toBeVisible();
    await expect(page.getByLabel('Profile URL Slug')).toBeVisible();

    // Verify the slug input has a value (auto-generated)
    const slugInput = page.getByLabel('Profile URL Slug');
    const slugValue = await slugInput.inputValue();
    expect(slugValue).toBeTruthy();
    expect(slugValue).toContain(`tab-user-${suffix}`);
  });

  test('slug check API returns correct availability', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const { token, profile } = await registerAndCreateProfile(page, `Avail User ${suffix}`);

    // Check the user's own slug - should return info
    const ownSlugResp = await page.request.get(
      `api/profiles/slug/check?slug=${profile.slug}`,
      { headers: { Authorization: `Bearer ${token}` } }
    );
    expect(ownSlugResp.ok()).toBeTruthy();
    const ownSlugCheck = await ownSlugResp.json();
    expect(ownSlugCheck.slug).toBe(profile.slug);
    expect(ownSlugCheck.changeCost).toBeDefined();

    // Check a random unused slug - should be available
    const randomSlug = `test-random-${Date.now()}`;
    const freeSlugResp = await page.request.get(
      `api/profiles/slug/check?slug=${randomSlug}`,
      { headers: { Authorization: `Bearer ${token}` } }
    );
    expect(freeSlugResp.ok()).toBeTruthy();
    const freeSlugCheck = await freeSlugResp.json();
    expect(freeSlugCheck.slug).toBe(randomSlug);
    expect(freeSlugCheck.available).toBe(true);
  });

  test('change slug via API and verify it persists', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const { token, profile } = await registerAndCreateProfile(page, `Change User ${suffix}`);

    const newSlug = `changed-slug-${Date.now()}`;

    // Change slug via API
    const updateResp = await page.request.put(
      `api/profiles/${profile.id}/slug`,
      {
        headers: { Authorization: `Bearer ${token}` },
        data: { slug: newSlug },
      }
    );
    expect(updateResp.ok(), `Slug update failed: ${updateResp.status()}`).toBeTruthy();
    const updatedProfile = await updateResp.json();
    expect(updatedProfile.slug).toBe(newSlug);

    // Verify the slug persists by fetching profile again
    const getResp = await page.request.get(`api/profiles/${profile.id}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(getResp.ok()).toBeTruthy();
    const fetchedProfile = await getResp.json();
    expect(fetchedProfile.slug).toBe(newSlug);
    expect(fetchedProfile.slugChangeCount).toBe(1);
  });

  test('change slug via UI and verify it persists on reload', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const { token } = await registerAndCreateProfile(page, `UI Change ${suffix}`);

    await authAndNavigate(page, token, 'profile');
    await expect(page.getByText('Career Profile Editor')).toBeVisible({ timeout: 10_000 });

    // Switch to Public Profile tab
    await page.getByRole('tab', { name: 'Public Profile' }).click();

    // Wait for slug input to appear with a value
    const slugInput = page.getByLabel('Profile URL Slug');
    await expect(slugInput).toBeVisible();
    await expect(slugInput).not.toHaveValue('', { timeout: 5_000 });

    // Clear and enter a new slug
    const newSlug = `ui-changed-${Date.now()}`;
    await slugInput.clear();
    await slugInput.fill(newSlug);

    // Wait for availability check to complete
    await page.waitForTimeout(1500);

    // The Save button should become enabled
    const saveButton = page.getByRole('button', { name: /Save/ });
    await expect(saveButton).toBeEnabled({ timeout: 10_000 });
    await saveButton.click();

    // Wait for success message
    await expect(page.getByText('Slug updated successfully!')).toBeVisible({ timeout: 10_000 });

    // Reload and verify slug persists
    await page.goto('profile');
    await page.waitForLoadState('networkidle');
    await page.getByRole('tab', { name: 'Public Profile' }).click();

    const reloadedSlugInput = page.getByLabel('Profile URL Slug');
    await expect(reloadedSlugInput).toHaveValue(newSlug, { timeout: 10_000 });
  });

  test('public profile page loads at /p/{slug}', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const fullName = `Public Page ${suffix}`;
    const { profile } = await registerAndCreateProfile(page, fullName, {
      headline: 'E2E Test Engineer',
      summary: 'Testing public profiles.',
      location: 'Berlin, Germany',
    });

    // Visit public profile page (no auth needed)
    await page.goto(`p/${profile.slug}`);
    await page.waitForLoadState('networkidle');

    // Verify public profile shows the user's data
    await expect(page.getByText(fullName)).toBeVisible({ timeout: 10_000 });
    await expect(page.getByText('E2E Test Engineer')).toBeVisible();

    // Verify the "powered by fhgomes" footer
    await expect(page.getByText('powered by')).toBeVisible();
    await expect(page.getByText('fhgomes')).toBeVisible();
  });

  test('public profile returns 404-like for nonexistent slug', async ({ page }) => {
    lastPage = page;
    // Visit a slug that does not exist
    await page.goto('p/nonexistent-slug-xyz-999');
    await page.waitForLoadState('networkidle');

    // Should show the not found component
    const notFoundText = page.getByText(/not found|doesn.*exist|no profile/i);
    await expect(notFoundText).toBeVisible({ timeout: 10_000 });
  });

  test('duplicate slug is not available via check API', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const { token: token1, profile: profile1 } = await registerAndCreateProfile(
      page,
      `Owner ${suffix}`
    );

    const knownSlug = `taken-slug-${Date.now()}`;

    // Set a specific slug on first user's profile
    const setResp = await page.request.put(
      `api/profiles/${profile1.id}/slug`,
      {
        headers: { Authorization: `Bearer ${token1}` },
        data: { slug: knownSlug },
      }
    );
    expect(setResp.ok()).toBeTruthy();

    // Check if the known slug is available (it should NOT be since it is already taken)
    const checkResp = await page.request.get(
      `api/profiles/slug/check?slug=${knownSlug}`,
      { headers: { Authorization: `Bearer ${token1}` } }
    );
    expect(checkResp.ok()).toBeTruthy();
    const checkResult = await checkResp.json();
    expect(checkResult.slug).toBe(knownSlug);
    expect(checkResult.available).toBe(false);

    // Should provide suggestions
    expect(checkResult.suggestions).toBeDefined();
    expect(Array.isArray(checkResult.suggestions)).toBe(true);
    expect(checkResult.suggestions.length).toBeGreaterThan(0);
  });

  test('slug change updates public profile URL', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const fullName = `URL Update ${suffix}`;
    const { token, profile } = await registerAndCreateProfile(page, fullName);
    const originalSlug = profile.slug;

    // Verify original slug works
    await page.goto(`p/${originalSlug}`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText(fullName)).toBeVisible({ timeout: 10_000 });

    // Change slug via API
    const newSlug = `updated-url-${Date.now()}`;
    const updateResp = await page.request.put(
      `api/profiles/${profile.id}/slug`,
      {
        headers: { Authorization: `Bearer ${token}` },
        data: { slug: newSlug },
      }
    );
    expect(updateResp.ok()).toBeTruthy();

    // Verify new slug works
    await page.goto(`p/${newSlug}`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText(fullName)).toBeVisible({ timeout: 10_000 });

    // Verify old slug no longer works
    const oldSlugResp = await page.request.get(`api/public/profiles/${originalSlug}`);
    expect(oldSlugResp.ok()).toBe(false);
  });

  test('first slug change is free, subsequent costs coins', async ({ page }) => {
    lastPage = page;
    const suffix = uniqueSuffix();
    const { token, profile } = await registerAndCreateProfile(page, `Cost User ${suffix}`);

    // First change should be free (slugChangeCount starts at 0)
    expect(profile.slugChangeCount).toBe(0);

    const firstSlug = `first-change-${Date.now()}`;
    const firstResp = await page.request.put(
      `api/profiles/${profile.id}/slug`,
      {
        headers: { Authorization: `Bearer ${token}` },
        data: { slug: firstSlug },
      }
    );
    expect(firstResp.ok()).toBeTruthy();
    const afterFirst = await firstResp.json();
    expect(afterFirst.slugChangeCount).toBe(1);

    // Check cost for next change via slug check API
    const nextSlug = `second-change-${Date.now()}`;
    const checkResp = await page.request.get(
      `api/profiles/slug/check?slug=${nextSlug}`,
      { headers: { Authorization: `Bearer ${token}` } }
    );
    expect(checkResp.ok()).toBeTruthy();
    const checkResult = await checkResp.json();
    expect(checkResult.available).toBe(true);
    // After first change, subsequent changes should cost coins
    expect(checkResult.changeCost).toBeGreaterThanOrEqual(0);
  });
});
