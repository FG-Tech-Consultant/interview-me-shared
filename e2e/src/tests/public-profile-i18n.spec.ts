import { test, expect } from '@playwright/test';
import { uniqueEmail, deleteAccountViaAPI } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';

/**
 * Public Profile i18n Language Switching E2E Tests
 *
 * Covers:
 * 1. Public profile loads with English section headers by default
 * 2. Language switcher toggles headers to Portuguese
 * 3. CTA button text updates with language change
 * 4. Chat greeting appears in Portuguese when opened after switching
 * 5. Switching back to English restores original headers
 */

const TEST_PASSWORD = 'TestPassword123x';

test.describe('Public Profile Language Switching', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(60_000);

  let token: string;
  let profileId: number;
  let profileSlug: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('i18n');

    // Register
    const regResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password: TEST_PASSWORD, tenantName: 'i18n Test Tenant', cpf: generateValidCpf() },
    });
    expect(regResp.ok(), `Registration failed: ${regResp.status()}`).toBeTruthy();
    token = (await regResp.json()).token;
    tokens.push(token);

    // Create profile
    const profileResp = await page.request.post('api/profiles', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'i18n Test User',
        headline: 'Software Engineer',
        summary: 'Testing language switching on public profiles.',
        location: 'Remote',
      },
    });
    expect(profileResp.ok(), `Profile creation failed: ${profileResp.status()}`).toBeTruthy();
    const profile = await profileResp.json();
    profileId = profile.id;
    profileSlug = profile.slug;

    // Add a skill - search catalog first
    const searchResp = await page.request.get('api/v1/skills/catalog/search?q=Java', {
      headers: { Authorization: `Bearer ${token}` },
    });
    const skills = await searchResp.json();
    if (skills.length > 0) {
      const addSkillResp = await page.request.post(`api/v1/skills/user/${profileId}`, {
        headers: { Authorization: `Bearer ${token}` },
        data: {
          skillId: skills[0].id,
          proficiencyDepth: 4,
          yearsOfExperience: 5,
          confidenceLevel: 'HIGH',
          visibility: 'public',
        },
      });
      expect(addSkillResp.status()).toBe(201);
    }

    // Add a job experience
    const jobResp = await page.request.post(`api/profiles/${profileId}/job-experiences`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        company: 'Test Corp',
        role: 'Software Engineer',
        startDate: '2020-01-01',
        endDate: '2023-06-30',
        isCurrent: false,
        location: 'Remote',
        employmentType: 'Full-time',
        visibility: 'public',
      },
    });
    expect(jobResp.status()).toBe(201);

    // Add education
    const eduResp = await page.request.post(`api/profiles/${profileId}/education`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        degree: 'B.Sc. Computer Science',
        institution: 'Test University',
        fieldOfStudy: 'Computer Science',
        startDate: '2015-01-01',
        endDate: '2019-12-31',
        visibility: 'public',
      },
    });
    expect(eduResp.status()).toBe(201);

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('public profile shows English section headers by default', async ({ page }) => {
    // Clear any stored language preference
    await page.goto('./');
    await page.evaluate(() => localStorage.removeItem('i18nextLng'));

    await page.goto(`p/${profileSlug}`);
    await page.waitForLoadState('networkidle');

    // Verify profile loaded
    await expect(page.getByText('i18n Test User')).toBeVisible({ timeout: 10_000 });

    // Verify English section headers (use heading role to avoid matching CTA subtitle)
    await expect(page.getByRole('heading', { name: 'Skills' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Experience' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Education' })).toBeVisible();

    // Verify CTA button is in English
    await expect(page.getByRole('button', { name: 'Start Chat' })).toBeVisible();
  });

  test('switch language to Portuguese updates section headers', async ({ page }) => {
    // Clear language preference and navigate
    await page.goto('./');
    await page.evaluate(() => localStorage.removeItem('i18nextLng'));

    await page.goto(`p/${profileSlug}`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('i18n Test User')).toBeVisible({ timeout: 10_000 });

    // Find and click the language switcher (globe icon button showing "EN")
    const langButton = page.locator('button').filter({ hasText: 'EN' });
    await expect(langButton).toBeVisible();
    await langButton.click();

    // Select Portuguese from the dropdown menu
    await page.getByRole('menuitem', { name: /Portugu[eê]s \(Brasil\)/ }).click();

    // Wait for re-render
    await page.waitForTimeout(500);

    // Verify headers changed to Portuguese
    await expect(page.getByRole('heading', { name: 'Habilidades' })).toBeVisible({ timeout: 5_000 });
    await expect(page.getByRole('heading', { name: 'Experiencia' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Formacao' })).toBeVisible();

    // Verify CTA button text changed to Portuguese
    await expect(page.getByRole('button', { name: 'Iniciar Chat' })).toBeVisible();

    // Verify the language switcher now shows "PT"
    const ptButton = page.locator('button').filter({ hasText: 'PT' });
    await expect(ptButton).toBeVisible();
  });

  test('chat greeting appears in Portuguese after language switch', async ({ page }) => {
    // Clear language preference and navigate
    await page.goto('./');
    await page.evaluate(() => localStorage.removeItem('i18nextLng'));

    await page.goto(`p/${profileSlug}`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('i18n Test User')).toBeVisible({ timeout: 10_000 });

    // Switch to Portuguese first
    const langButton = page.locator('button').filter({ hasText: 'EN' });
    await langButton.click();
    await page.getByRole('menuitem', { name: /Portugu[eê]s \(Brasil\)/ }).click();
    await page.waitForTimeout(500);

    // Click the "Iniciar Chat" CTA button to open visitor identification dialog
    await page.getByRole('button', { name: 'Iniciar Chat' }).click();

    // Fill in visitor identification form (required fields)
    await page.getByLabel('Seu Nome').fill('Test Visitor');
    await page.getByLabel('Empresa').fill('Test Corp');
    await page.getByLabel('Seu Cargo / Posicao').fill('Recruiter');

    // Accept the required consent — gates the submit button.
    await page.getByTestId('visitor-identify-consent-checkbox').check();

    // Submit the visitor identification form
    await page.locator('form button[type="submit"]').click();

    // Verify the chat greeting is in Portuguese (match the greeting bubble text specifically)
    await expect(page.getByText(/^Oi! Sou o assistente de carreira/i)).toBeVisible({ timeout: 10_000 });
  });

  test('switch language back to English restores headers', async ({ page }) => {
    // Navigate with Portuguese already set
    await page.goto('./');
    await page.evaluate(() => localStorage.setItem('i18nextLng', 'pt-BR'));

    await page.goto(`p/${profileSlug}`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('i18n Test User')).toBeVisible({ timeout: 10_000 });

    // Verify it's showing Portuguese
    await expect(page.getByRole('heading', { name: 'Habilidades' })).toBeVisible({ timeout: 5_000 });

    // Click the language switcher (now showing "PT")
    const langButton = page.locator('button').filter({ hasText: 'PT' });
    await expect(langButton).toBeVisible();
    await langButton.click();

    // Select English from the dropdown menu
    await page.getByText('English').click();

    // Wait for re-render
    await page.waitForTimeout(500);

    // Verify headers reverted to English
    await expect(page.getByRole('heading', { name: 'Skills' })).toBeVisible({ timeout: 5_000 });
    await expect(page.getByRole('heading', { name: 'Experience' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Education' })).toBeVisible();

    // Verify CTA button text is back to English
    await expect(page.getByRole('button', { name: 'Start Chat' })).toBeVisible();

    // Cleanup: clear i18n localStorage
    await page.evaluate(() => localStorage.removeItem('i18nextLng'));
  });

  test('?lang=pt URL param forces Portuguese', async ({ page }) => {
    // Clear any stored language preference
    await page.goto('./');
    await page.evaluate(() => localStorage.removeItem('i18nextLng'));

    // Navigate with ?lang=pt
    await page.goto(`p/${profileSlug}?lang=pt`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('i18n Test User')).toBeVisible({ timeout: 10_000 });

    // Verify Portuguese headers
    await expect(page.getByRole('heading', { name: 'Habilidades' })).toBeVisible({ timeout: 5_000 });
    await expect(page.getByRole('heading', { name: 'Experiencia' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Formacao' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Iniciar Chat' })).toBeVisible();

    // Cleanup
    await page.evaluate(() => localStorage.removeItem('i18nextLng'));
  });

  test('?lang=en URL param forces English even if browser is Portuguese', async ({ page }) => {
    // Set Portuguese as stored preference
    await page.goto('./');
    await page.evaluate(() => localStorage.setItem('i18nextLng', 'pt-BR'));

    // Navigate with ?lang=en - should override stored preference
    await page.goto(`p/${profileSlug}?lang=en`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('i18n Test User')).toBeVisible({ timeout: 10_000 });

    // Verify English headers
    await expect(page.getByRole('heading', { name: 'Skills' })).toBeVisible({ timeout: 5_000 });
    await expect(page.getByRole('heading', { name: 'Experience' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Education' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Start Chat' })).toBeVisible();

    // Cleanup
    await page.evaluate(() => localStorage.removeItem('i18nextLng'));
  });
});
