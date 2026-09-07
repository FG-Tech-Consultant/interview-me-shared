import { test as setup, expect } from '@playwright/test';
import { TEST_USER } from '../fixtures/test-data';
import { uniqueEmail } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';

const authFile = 'src/fixtures/.auth/user.json';

setup('authenticate', async ({ page }) => {
  // Try to register a fresh user. If the user already exists, login instead.
  const email = TEST_USER.email;
  const password = TEST_USER.password;

  // Attempt login first (user may already exist from previous run)
  const loginResponse = await page.request.post('api/auth/login', {
    data: { email, password },
  });

  let token: string;

  if (loginResponse.ok()) {
    const body = await loginResponse.json();
    token = body.token;
  } else {
    // Register new user
    const registerResponse = await page.request.post('api/auth/register', {
      data: {
        termsAccepted: true,
        email,
        password,
        tenantName: TEST_USER.tenantName,
        cpf: generateValidCpf(),
      },
    });
    expect(registerResponse.ok(), `Registration failed: ${registerResponse.status()}`).toBeTruthy();
    const body = await registerResponse.json();
    token = body.token;
  }

  expect(token).toBeTruthy();

  // Navigate to app and set the token in localStorage
  await page.goto('./');
  await page.evaluate((t) => localStorage.setItem('token', t), token);

  // Verify auth works by navigating to dashboard
  await page.goto('dashboard');
  await page.waitForLoadState('networkidle');

  // Save storage state for reuse
  await page.context().storageState({ path: authFile });
});
