import { test, expect } from '@playwright/test';
import { uniqueEmail, deleteAccountViaAPI } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';

/**
 * Duplicate Name Slug Generation E2E Tests
 *
 * Covers:
 * 1. Two users with identical fullName get different auto-generated slugs
 * 2. Slug suffixes (01, 02, etc.) are appended to avoid collisions
 * 3. A third user with the same name gets yet another unique slug
 * 4. All generated slugs are accessible via /p/{slug}
 */

const TEST_PASSWORD = 'SecurePassword1234';
const FULL_NAME = 'Fernando Gomes';
const BASE_SLUG = 'fernando-gomes';

const uniqueTenant = (prefix: string) =>
  `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;

interface TestUser {
  email: string;
  token: string;
  profile: {
    id: number;
    slug: string;
    fullName: string;
    [key: string]: unknown;
  };
}

/** Register a user and create a profile via API. Returns token, email and profile. */
async function registerAndCreateProfile(
  page: import('@playwright/test').Page,
  fullName: string,
  tenantPrefix: string
): Promise<TestUser> {
  const email = uniqueEmail('dupslug');
  const tenantName = uniqueTenant(tenantPrefix);

  // Register
  const regResp = await page.request.post('api/auth/register', {
    data: { termsAccepted: true, email, password: TEST_PASSWORD, tenantName, cpf: generateValidCpf() },
  });
  expect(regResp.ok(), `Registration failed for ${email}: ${regResp.status()}`).toBeTruthy();
  const { token } = await regResp.json();

  // Create profile with the given fullName
  const profileResp = await page.request.post('api/profiles', {
    headers: { Authorization: `Bearer ${token}` },
    data: {
      fullName,
      headline: 'Software Engineer',
      summary: 'Experienced developer.',
      location: 'Remote',
    },
  });
  expect(
    profileResp.ok(),
    `Profile creation failed for ${email}: ${profileResp.status()}`
  ).toBeTruthy();
  const profile = await profileResp.json();

  return { email, token, profile };
}

test.describe('Duplicate Name Slug Generation', () => {
  const users: TestUser[] = [];
  let testPage: import('@playwright/test').Page;

  test.afterAll(async () => {
    // Hard-delete all created accounts (tenant + user + profile + all data)
    for (const user of users) {
      if (user.token) {
        await deleteAccountViaAPI(testPage, user.token);
      }
    }
  });

  test('two users with identical name get different slugs', async ({ page }) => {
    testPage = page;

    // Register first user with fullName "Fernando Gomes"
    const user1 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-A');
    users.push(user1);

    // Register second user with the same fullName "Fernando Gomes"
    const user2 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-B');
    users.push(user2);

    // Both slugs should exist
    expect(user1.profile.slug).toBeTruthy();
    expect(user2.profile.slug).toBeTruthy();

    // First user's slug should start with the base slug
    expect(user1.profile.slug).toMatch(new RegExp(`^${BASE_SLUG}`));

    // Second user's slug should also start with the base slug but differ (suffix appended)
    expect(user2.profile.slug).toMatch(new RegExp(`^${BASE_SLUG}`));

    // The two slugs must be different
    expect(user1.profile.slug).not.toBe(user2.profile.slug);
  });

  test('third user with same name gets yet another unique slug', async ({ page }) => {
    testPage = page;

    // If previous test didn't run, create the first two users
    if (users.length < 2) {
      const user1 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-A2');
      users.push(user1);
      const user2 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-B2');
      users.push(user2);
    }

    // Register third user with the same fullName "Fernando Gomes"
    const user3 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-C');
    users.push(user3);

    expect(user3.profile.slug).toBeTruthy();
    expect(user3.profile.slug).toMatch(new RegExp(`^${BASE_SLUG}`));

    // Collect all slugs and verify they are all unique
    const allSlugs = users.map((u) => u.profile.slug);
    const uniqueSlugs = new Set(allSlugs);
    expect(uniqueSlugs.size).toBe(allSlugs.length);
  });

  test('all duplicate-name slugs are accessible via /p/{slug}', async ({ page }) => {
    testPage = page;

    // If previous tests didn't run, create users from scratch
    if (users.length === 0) {
      const user1 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-A3');
      users.push(user1);
      const user2 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-B3');
      users.push(user2);
      const user3 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-C3');
      users.push(user3);
    }

    // Verify each slug resolves to a public profile page showing the correct name
    for (const user of users) {
      const slug = user.profile.slug;

      // Verify via API that the public profile is accessible
      const apiResp = await page.request.get(`api/public/profiles/${slug}`);
      expect(apiResp.ok(), `Public profile API failed for slug "${slug}": ${apiResp.status()}`).toBeTruthy();
      const publicProfile = await apiResp.json();
      expect(publicProfile.fullName).toBe(FULL_NAME);

      // Verify via browser navigation that /p/{slug} renders the profile
      await page.goto(`p/${slug}`);
      await page.waitForLoadState('networkidle');
      await expect(page.getByText(FULL_NAME).first()).toBeVisible({ timeout: 10_000 });
    }
  });

  test('slug check API confirms duplicate slugs are taken', async ({ page }) => {
    testPage = page;

    // If no users exist yet, create them
    if (users.length === 0) {
      const user1 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-A4');
      users.push(user1);
      const user2 = await registerAndCreateProfile(page, FULL_NAME, 'DupSlug-B4');
      users.push(user2);
    }

    // For each user, check that their slug is reported as taken by the check API
    for (const user of users) {
      const checkResp = await page.request.get(
        `api/profiles/slug/check?slug=${user.profile.slug}`,
        { headers: { Authorization: `Bearer ${user.token}` } }
      );
      expect(checkResp.ok()).toBeTruthy();
      const checkResult = await checkResp.json();
      expect(checkResult.slug).toBe(user.profile.slug);
      // The slug is owned by this user, so available should be false for others
      // but the response structure tells us the slug exists
      expect(checkResult.available).toBe(false);
    }
  });
});
