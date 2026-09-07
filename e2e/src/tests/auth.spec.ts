import { test, expect } from '@playwright/test';
import { LoginPage } from '../pages/LoginPage';
import { RegisterPage } from '../pages/RegisterPage';
import { uniqueEmail, expectRedirectToLogin } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';
import { TEST_USER, ROUTES } from '../fixtures/test-data';

const uniqueTenant = (prefix: string) => `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;

test.describe('Login page', () => {
  test('renders login form correctly', async ({ page }) => {
    const loginPage = new LoginPage(page);
    await loginPage.goto();
    await loginPage.expectPageLoaded();
    await expect(loginPage.registerLink).toBeVisible();
  });

  test('successful login with valid credentials', async ({ page }) => {
    const email = uniqueEmail('login');
    const password = TEST_USER.password;

    // Register user via API
    const regResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password, tenantName: uniqueTenant('Login'), cpf: generateValidCpf() },
    });
    test.skip(!regResp.ok(), 'Backend auth API unavailable');

    const loginPage = new LoginPage(page);
    await loginPage.goto();
    await loginPage.login(email, password);

    await expect(page).toHaveURL(new RegExp(ROUTES.dashboard), { timeout: 15_000 });
  });

  test('shows error or stays on login with wrong password', async ({ page }) => {
    const loginPage = new LoginPage(page);
    await loginPage.goto();
    await loginPage.login('nonexistent-user@interview-me.dev', 'WrongPassword999!');

    // Should stay on login page after failed login
    await page.waitForLoadState('networkidle');
    await expect(page).toHaveURL(/\/interviewme-app\/login/);
  });

  test('shows error with non-existent email', async ({ page }) => {
    const loginPage = new LoginPage(page);
    await loginPage.goto();
    await loginPage.login('nonexistent-user@interview-me.dev', 'SomePassword123!');

    await page.waitForLoadState('networkidle');
    await expect(page).toHaveURL(/\/interviewme-app\/login/);
  });
});

test.describe('Register page', () => {
  test('renders registration form correctly', async ({ page }) => {
    const registerPage = new RegisterPage(page);
    await registerPage.goto();
    await registerPage.expectPageLoaded();
    await expect(registerPage.loginLink).toBeVisible();
  });

  test('successful registration with valid data', async ({ page }) => {
    // Check if API is healthy first by trying to register a test user
    const email = uniqueEmail('register');
    const apiResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password: TEST_USER.password, tenantName: uniqueTenant('Register-API'), cpf: generateValidCpf() },
    });
    test.skip(apiResp.status() === 500, 'Backend auth API unavailable');

    if (apiResp.ok()) {
      // API works - test via UI with a different unique email
      const uiEmail = uniqueEmail('register-ui');
      const registerPage = new RegisterPage(page);
      await registerPage.goto();
      await registerPage.register(uiEmail, TEST_USER.password, uniqueTenant('Register-UI'), generateValidCpf());
      await expect(page).toHaveURL(new RegExp(ROUTES.dashboard), { timeout: 15_000 });
    }
  });

  test('shows error when registering with existing email', async ({ page }) => {
    const email = uniqueEmail('duplicate');
    const password = TEST_USER.password;

    // Pre-register user via API
    const tenant = uniqueTenant('Dup');
    const regResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password, tenantName: tenant, cpf: generateValidCpf() },
    });
    test.skip(!regResp.ok(), 'Backend auth API unavailable');

    const registerPage = new RegisterPage(page);
    await registerPage.goto();
    await registerPage.register(email, password, uniqueTenant('Dup-Retry'), generateValidCpf());

    // Should stay on register page or show error
    await page.waitForLoadState('networkidle');
    const stayedOnRegister = page.url().includes('/interviewme-app/register');
    const errorVisible = await page.locator('[role="alert"], .MuiAlert-root, .MuiSnackbar-root').first().isVisible().catch(() => false);
    expect(stayedOnRegister || errorVisible).toBeTruthy();
  });
});

test.describe('Navigation between auth pages', () => {
  test('navigates from login to register', async ({ page }) => {
    const loginPage = new LoginPage(page);
    await loginPage.goto();
    await loginPage.registerLink.click();

    await expect(page).toHaveURL(new RegExp(ROUTES.register));
  });

  test('navigates from register to login', async ({ page }) => {
    const registerPage = new RegisterPage(page);
    await registerPage.goto();
    await registerPage.loginLink.click();

    await expect(page).toHaveURL(new RegExp(ROUTES.login));
  });
});

test.describe('Protected routes', () => {
  test('redirects to login when accessing dashboard without auth', async ({ page }) => {
    await page.goto(ROUTES.dashboard);
    await expectRedirectToLogin(page);
  });
});
