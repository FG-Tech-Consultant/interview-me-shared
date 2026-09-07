import { test, expect } from '@playwright/test';

test.describe('Smoke Test - App Reachable', () => {
  test('homepage shows dual landing for unauthenticated users', async ({ page }) => {
    await page.goto('./');
    await page.waitForLoadState('domcontentloaded');
    // Unauthenticated users land on the dual landing page (root URL is preserved).
    await expect(page).toHaveURL(/\/interviewme-app\/?$/);
    await expect(page.getByTestId('landing-card-professional')).toBeVisible();
    await expect(page.getByTestId('landing-card-company')).toBeVisible();
    await expect(page.getByTestId('landing-cta-professional-primary')).toBeVisible();
    await expect(page.getByTestId('landing-cta-company-primary')).toBeVisible();
  });

  test('login page renders correctly', async ({ page }) => {
    await page.goto('login');
    await page.waitForLoadState('domcontentloaded');
    await expect(page.getByText('Live Resume Login')).toBeVisible();
    await expect(page.getByLabel('Email Address')).toBeVisible();
    await expect(page.getByLabel('Password')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Login' })).toBeVisible();
    // Wave 26 (spec 018) — Google sign-in button on /login.
    await expect(page.getByTestId('login-google-button')).toBeVisible();
  });

  test('register page renders correctly', async ({ page }) => {
    await page.goto('register');
    await page.waitForLoadState('domcontentloaded');
    await expect(page.getByText('Create Account')).toBeVisible();
    // Wave 26 (spec 018) — Google sign-up button on /register.
    await expect(page.getByTestId('register-google-button')).toBeVisible();
    // v1.74.2 — Google-first signup hides the email form behind a toggle.
    await page.getByTestId('register-email-toggle').click();
    await expect(page.getByLabel('Email Address')).toBeVisible();
    await expect(page.getByLabel('Password')).toBeVisible();
    await expect(page.getByLabel('Your full name')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Register' })).toBeVisible();
  });

  test('API health - login endpoint responds', async ({ request }) => {
    const response = await request.post('api/auth/login', {
      data: { email: 'nonexistent@test.com', password: 'wrong' },
    });
    // Should get 401 or 400, not 500
    expect([400, 401, 403]).toContain(response.status());
  });

  // Spec 037 — `/actuator/info` MUST report `llmMode` so DEV-vs-PROD
  // topology is auditable. DEV builds with `app.test.llm-fake.enabled=true`
  // report "fake"; PROD reports "real". This guards against silent
  // regression of the harness wiring (and against accidental fake-mode
  // bleed into PROD).
  test('actuator/info exposes llmMode (spec 037)', async ({ request }) => {
    const response = await request.get('actuator/info');
    expect(response.ok(), `actuator/info status ${response.status()}`).toBeTruthy();
    const body = (await response.json()) as { llmMode?: string };
    const env = process.env.TEST_ENV ?? 'dev';
    if (env === 'prod') {
      expect(body.llmMode, 'PROD MUST report llmMode=real').toBe('real');
    } else {
      // DEV / local: spec 037 ships with the harness ON.
      expect(body.llmMode, 'DEV expected llmMode=fake (spec 037 harness)').toBe('fake');
    }
  });
});
