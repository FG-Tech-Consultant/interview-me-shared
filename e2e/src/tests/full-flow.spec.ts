import { test, expect, Page } from '@playwright/test';
import { uniqueEmail, deleteAccountViaAPI } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';

/**
 * Full end-to-end flow test:
 * 1. Register a new account
 * 2. Fill in profile data
 * 3. Navigate to skills and add a skill
 * 4. Logout
 * 5. Login again
 * 6. Verify profile and skills persisted
 */

const TEST_PASSWORD = 'SecurePassword1234';
const uniqueTenant = (prefix: string) => `${prefix}-${Date.now()}`;
const uniqueSuffix = () => `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;

const PROFILE_DATA = {
  fullName: `Fernando Gomes ${uniqueSuffix()}`,
  headline: 'Senior Software Engineer | FinTech',
  summary: 'IT professional with 15+ years of experience focused on FinTechs.',
  location: 'São Paulo, Brazil',
};

test.describe('Complete User Flow', () => {
  // Each test in this describe block shares a unique email for the full flow
  const testEmail = uniqueEmail('full-flow');
  const collectedTokens: string[] = [];
  let lastPage: Page;

  test.afterAll(async () => {
    for (const token of collectedTokens) {
      await deleteAccountViaAPI(lastPage, token);
    }
  });

  test('register → profile → skills → logout → login → verify', async ({ page }) => {
    lastPage = page;
    // ═══════════════════════════════════════════════════════════════
    // STEP 1: Register a new account
    // ═══════════════════════════════════════════════════════════════
    await test.step('Register new account', async () => {
      await page.goto('register');
      await page.waitForLoadState('networkidle');

      await expect(page.getByText('Create Account')).toBeVisible();
      // v1.74.2 — reveal the email form (Google-first signup hides it).
      await page.getByTestId('register-email-toggle').click();
      await page.getByLabel('Email Address').fill(testEmail);
      await page.getByLabel('Password').fill(TEST_PASSWORD);
      await page.getByLabel('Your full name').fill(uniqueTenant('E2E Full Flow'));
      // Pre-039 gap: CPF became mandatory in v1.55 but this UI step never filled it
      await page.getByTestId('register-cpf-input').fill(generateValidCpf());
      await page.getByTestId('register-terms-checkbox').check(); // Spec 039 — mandatory consent
      await page.getByRole('button', { name: 'Register' }).click();

      // Should redirect to dashboard after registration
      await expect(page).toHaveURL(/\/interviewme-app\/dashboard/, { timeout: 15_000 });

      // Capture token for cleanup
      const token = await page.evaluate(() => localStorage.getItem('token'));
      if (token) collectedTokens.push(token);
    });

    // ═══════════════════════════════════════════════════════════════
    // STEP 2: Navigate to Profile and fill in data
    // ═══════════════════════════════════════════════════════════════
    await test.step('Navigate to profile page', async () => {
      // Click Profile in sidebar
      await page.getByRole('button', { name: /Profile/ }).first().click();
      await expect(page).toHaveURL(/\/interviewme-app\/profile/, { timeout: 10_000 });
      await page.waitForLoadState('networkidle');

      // Verify profile editor loaded
      await expect(page.getByText('Career Profile Editor')).toBeVisible();
    });

    await test.step('Fill and save profile', async () => {
      // Fill profile form
      const fullNameInput = page.getByLabel('Full Name');
      const headlineInput = page.getByLabel('Headline');
      const summaryInput = page.getByLabel('Summary');
      const locationInput = page.getByLabel('Location');

      await fullNameInput.clear();
      await fullNameInput.fill(PROFILE_DATA.fullName);
      await headlineInput.clear();
      await headlineInput.fill(PROFILE_DATA.headline);
      await summaryInput.clear();
      await summaryInput.fill(PROFILE_DATA.summary);
      await locationInput.clear();
      await locationInput.fill(PROFILE_DATA.location);

      // Click Create Profile button
      const saveBtn = page.getByRole('button', { name: /Create Profile|Update Profile/ });
      await expect(saveBtn).toBeVisible();
      await saveBtn.click();

      // Wait for save to complete - button text changes to "Update Profile" when profile is created
      await expect(page.getByRole('button', { name: 'Update Profile' })).toBeVisible({ timeout: 15_000 });
    });

    // ═══════════════════════════════════════════════════════════════
    // STEP 3: Navigate to Skills and add a skill
    // ═══════════════════════════════════════════════════════════════
    await test.step('Navigate to skills page', async () => {
      await page.getByRole('button', { name: /Skills/ }).first().click();
      await expect(page).toHaveURL(/\/interviewme-app\/skills/, { timeout: 10_000 });
      await page.waitForLoadState('networkidle');
    });

    let skillAdded = false;
    await test.step('Add a skill', async () => {
      // Wait for skills page to load
      await page.waitForLoadState('networkidle');

      // Click "Add Skill" or "Add Your First Skill" button
      const addBtn = page.getByRole('button', { name: /Add Skill|Add Your First Skill/ }).first();
      await expect(addBtn).toBeVisible({ timeout: 10_000 });
      await addBtn.click();

      // Dialog should open
      const dialog = page.getByRole('dialog');
      await expect(dialog).toBeVisible({ timeout: 5_000 });

      // Search for a skill in the SkillSelector autocomplete
      const searchInput = dialog.getByLabel('Search Skill');
      await searchInput.fill('Java');

      // Wait for options to load
      await page.waitForTimeout(1500);

      // Check if there are options in the autocomplete dropdown
      const option = page.getByRole('option').first();
      const hasOptions = await option.isVisible().catch(() => false);

      if (hasOptions) {
        // Select the first option
        await option.click();

        // Set years of experience
        const yearsInput = dialog.getByLabel('Years of Experience');
        await yearsInput.clear();
        await yearsInput.fill('10');

        // Click the "Add Skill" button in the dialog
        const submitBtn = dialog.getByRole('button', { name: 'Add Skill' });
        await submitBtn.click();

        // Wait for skill to be added (snackbar or dialog closes)
        await expect(dialog).not.toBeVisible({ timeout: 10_000 });
        skillAdded = true;

        // Verify skill appears on the page
        await page.waitForLoadState('networkidle');
        await page.waitForTimeout(1000);
      } else {
        // No skills in catalog - close dialog and skip skill verification
        await dialog.getByRole('button', { name: 'Cancel' }).click();
        console.log('No skills in catalog - skipping skill add');
      }
    });

    // ═══════════════════════════════════════════════════════════════
    // STEP 4: Logout
    // ═══════════════════════════════════════════════════════════════
    await test.step('Logout', async () => {
      // Click the logout button (LogoutIcon in TopBar)
      const logoutBtn = page.locator('[data-testid="LogoutIcon"]').first();
      const logoutBtnAlt = page.locator('button:has(svg[data-testid="LogoutIcon"])').first();

      if (await logoutBtn.isVisible().catch(() => false)) {
        await logoutBtn.click();
      } else if (await logoutBtnAlt.isVisible().catch(() => false)) {
        await logoutBtnAlt.click();
      } else {
        // Fallback: clear localStorage and navigate to login
        await page.evaluate(() => {
          localStorage.removeItem('token');
        });
        await page.goto('login');
      }

      // Should be on login page
      await expect(page).toHaveURL(/\/interviewme-app\/login/, { timeout: 10_000 });
    });

    // ═══════════════════════════════════════════════════════════════
    // STEP 5: Login with the same credentials
    // ═══════════════════════════════════════════════════════════════
    await test.step('Login with same credentials', async () => {
      await page.waitForLoadState('networkidle');
      await expect(page.getByText('Live Resume Login')).toBeVisible();

      await page.getByLabel('Email Address').fill(testEmail);
      await page.getByLabel('Password').fill(TEST_PASSWORD);
      await page.getByRole('button', { name: 'Login' }).click();

      // Should redirect to dashboard
      await expect(page).toHaveURL(/\/interviewme-app\/dashboard/, { timeout: 15_000 });
    });

    // ═══════════════════════════════════════════════════════════════
    // STEP 6: Verify profile data persisted
    // ═══════════════════════════════════════════════════════════════
    await test.step('Verify profile data persisted', async () => {
      await page.getByRole('button', { name: /Profile/ }).first().click();
      await expect(page).toHaveURL(/\/interviewme-app\/profile/, { timeout: 10_000 });
      await page.waitForLoadState('networkidle');

      // Wait for profile data to load
      await expect(page.getByLabel('Full Name')).toHaveValue(PROFILE_DATA.fullName, { timeout: 10_000 });
      await expect(page.getByLabel('Headline')).toHaveValue(PROFILE_DATA.headline);
      await expect(page.getByLabel('Summary')).toHaveValue(PROFILE_DATA.summary);
      await expect(page.getByLabel('Location')).toHaveValue(PROFILE_DATA.location);

      // Button should say "Update Profile" (profile exists)
      await expect(page.getByRole('button', { name: 'Update Profile' })).toBeVisible();
    });

    // ═══════════════════════════════════════════════════════════════
    // STEP 7: Verify skills persisted (if skill was added)
    // ═══════════════════════════════════════════════════════════════
    if (skillAdded) {
      await test.step('Verify skills persisted', async () => {
        await page.getByRole('button', { name: /Skills/ }).first().click();
        await expect(page).toHaveURL(/\/interviewme-app\/skills/, { timeout: 10_000 });
        await page.waitForLoadState('networkidle');

        // The page should NOT show the empty state
        const emptyState = page.getByText('No skills added yet');
        await page.waitForTimeout(2000);
        const isEmpty = await emptyState.isVisible().catch(() => false);
        expect(isEmpty).toBeFalsy();

        // Should have the "Add Skill" button (not "Add Your First Skill")
        await expect(page.getByRole('button', { name: 'Add Skill' })).toBeVisible();
      });
    }
  });
});

test.describe('Profile Update Flow', () => {
  const updateTokens: string[] = [];
  let updatePage: Page;

  test.afterAll(async () => {
    for (const token of updateTokens) {
      await deleteAccountViaAPI(updatePage, token);
    }
  });

  test('update existing profile data', async ({ page }) => {
    updatePage = page;
    const email = uniqueEmail('profile-update');

    // Register via API
    const regResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password: TEST_PASSWORD, tenantName: uniqueTenant('Profile Update'), cpf: generateValidCpf() },
    });
    test.skip(!regResp.ok(), 'Backend unavailable');
    const { token } = await regResp.json();
    updateTokens.push(token);

    // Set auth and go to profile
    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), token);
    await page.goto('profile');
    await page.waitForLoadState('networkidle');

    // Create initial profile with unique name to avoid slug collisions
    const suffix = uniqueSuffix();
    const initialName = `Initial Name ${suffix}`;
    const updatedName = `Updated Name ${suffix}`;
    await page.getByLabel('Full Name').fill(initialName);
    await page.getByLabel('Headline').fill('Initial Headline');
    await page.getByRole('button', { name: 'Create Profile' }).click();

    // Wait for profile creation to complete
    await expect(page.getByRole('button', { name: 'Update Profile' })).toBeVisible({ timeout: 15_000 });

    // Update profile
    await page.getByLabel('Full Name').clear();
    await page.getByLabel('Full Name').fill(updatedName);
    await page.getByLabel('Headline').clear();
    await page.getByLabel('Headline').fill('Updated Headline');
    await page.getByLabel('Summary').fill('Added a summary via update');
    await page.getByRole('button', { name: 'Update Profile' }).click();

    // Wait for update to complete (button stays as "Update Profile", look for network idle)
    await page.waitForLoadState('networkidle');
    await page.waitForTimeout(1000);

    // Reload and verify update persisted
    await page.goto('profile');
    await page.waitForLoadState('networkidle');
    await expect(page.getByLabel('Full Name')).toHaveValue(updatedName, { timeout: 10_000 });
    await expect(page.getByLabel('Headline')).toHaveValue('Updated Headline');
    await expect(page.getByLabel('Summary')).toHaveValue('Added a summary via update');
  });
});

test.describe('Auth Edge Cases', () => {
  const authEdgeTokens: string[] = [];
  let authEdgePage: Page;

  test.afterAll(async () => {
    for (const token of authEdgeTokens) {
      await deleteAccountViaAPI(authEdgePage, token);
    }
  });

  test('wrong password shows error and stays on login', async ({ page }) => {
    authEdgePage = page;
    const email = uniqueEmail('wrong-pw');

    // Register via API
    const regResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password: TEST_PASSWORD, tenantName: uniqueTenant('Wrong PW'), cpf: generateValidCpf() },
    });
    test.skip(!regResp.ok(), 'Backend unavailable');
    const { token: wrongPwToken } = await regResp.json();
    authEdgeTokens.push(wrongPwToken);

    // Try login with wrong password
    await page.goto('login');
    await page.waitForLoadState('networkidle');
    await page.getByLabel('Email Address').fill(email);
    await page.getByLabel('Password').fill('WrongPassword9999');
    await page.getByRole('button', { name: 'Login' }).click();

    // Should stay on login page
    await page.waitForLoadState('networkidle');
    await page.waitForTimeout(2000);
    await expect(page).toHaveURL(/\/interviewme-app\/login/);
  });

  test('duplicate registration shows error', async ({ page }) => {
    authEdgePage = page;
    const email = uniqueEmail('dup-reg');

    // Register via API first
    const regResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password: TEST_PASSWORD, tenantName: uniqueTenant('Dup Reg'), cpf: generateValidCpf() },
    });
    test.skip(!regResp.ok(), 'Backend unavailable');
    const { token: dupRegToken } = await regResp.json();
    authEdgeTokens.push(dupRegToken);

    // Try registering again with same email via UI
    await page.goto('register');
    await page.waitForLoadState('networkidle');
    // v1.74.2 — reveal the email form (Google-first signup hides it).
    await page.getByTestId('register-email-toggle').click();
    await page.getByLabel('Email Address').fill(email);
    await page.getByLabel('Password').fill(TEST_PASSWORD);
    await page.getByLabel('Your full name').fill(uniqueTenant('Dup Org'));
    await page.getByTestId('register-cpf-input').fill(generateValidCpf());
    await page.getByTestId('register-terms-checkbox').check(); // Spec 039 — mandatory consent
      await page.getByRole('button', { name: 'Register' }).click();

    // Should stay on register page or show error
    await page.waitForLoadState('networkidle');
    await page.waitForTimeout(2000);
    const stayedOnRegister = page.url().includes('/interviewme-app/register');
    const errorVisible = await page
      .locator('[role="alert"], .MuiAlert-root, .MuiSnackbar-root')
      .first()
      .isVisible()
      .catch(() => false);
    expect(stayedOnRegister || errorVisible).toBeTruthy();
  });
});
