import { test, expect, APIRequestContext } from '@playwright/test';
import { CompleteProfilePage } from '../pages/CompleteProfilePage';
import { uniqueEmail, registerViaAPI, loginViaAPI } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';
import { TEST_USER } from '../fixtures/test-data';

/**
 * 2026-05-06 PM feedback #5 (gap A) — post-signup CPF capture gate.
 *
 * <p>Covers the path that closes the original gap (Google OAuth signup
 * skipped CPF entirely). Since e2e can't drive a real Google OIDC flow,
 * we simulate the post-OAuth state by registering a normal user and
 * then clearing their CPF via the test-only backdoor
 * {@code POST /api/internal/test/clear-cpf}. From the SPA's point of
 * view that user is now identical to a Google-only signup: the JWT is
 * valid but {@code GET /auth/me} returns {@code cpfRequired: true}.
 *
 * Scenarios:
 *   1. cpfRequired user navigating to /dashboard → redirected to
 *      /account/complete-profile.
 *   2. Submitting a valid CPF on the gate → /dashboard.
 *   3. Once CPF is set, navigating directly to /account/complete-profile
 *      → redirected to /dashboard (already-completed guard).
 *   4. Submitting a CPF already used by another account → 409 + inline
 *      error mapped from {@code errors.cpfAlreadyRegistered}.
 */

const TEST_API_KEY = process.env.TEST_CLEANUP_API_KEY || 'test-cleanup-secret-key-dev';

const uniqueTenant = (prefix: string) =>
  `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;

async function clearCpfViaBackdoor(request: APIRequestContext, email: string): Promise<boolean> {
  const resp = await request.post('api/internal/test/clear-cpf', {
    headers: { 'X-Test-Api-Key': TEST_API_KEY, 'Content-Type': 'application/json' },
    data: { email },
  });
  return resp.ok();
}

test.describe('Post-signup CPF gate (Google OAuth signup back-fill)', () => {
  test('cpfRequired user is redirected from /dashboard to /account/complete-profile', async ({ page, request }) => {
    const email = uniqueEmail('cpf-gate-redir');
    await registerViaAPI(page, email, TEST_USER.password, uniqueTenant('CPF Gate Redir'));

    const cleared = await clearCpfViaBackdoor(request, email);
    test.skip(!cleared, 'Backend test backdoor /api/internal/test/clear-cpf unavailable');

    // Re-login so we get a fresh JWT after the cpf was wiped.
    const token = await loginViaAPI(page, email, TEST_USER.password);
    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), token);

    await page.goto('dashboard');
    await expect(page).toHaveURL(/\/interviewme-app\/account\/complete-profile/, {
      timeout: 15_000,
    });
  });

  test('submitting a valid CPF unlocks the app and routes to /dashboard', async ({ page, request }) => {
    const email = uniqueEmail('cpf-gate-submit');
    await registerViaAPI(page, email, TEST_USER.password, uniqueTenant('CPF Gate Submit'));

    const cleared = await clearCpfViaBackdoor(request, email);
    test.skip(!cleared, 'Backend test backdoor /api/internal/test/clear-cpf unavailable');

    const token = await loginViaAPI(page, email, TEST_USER.password);
    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), token);

    const completeProfile = new CompleteProfilePage(page);
    await completeProfile.goto();
    await completeProfile.expectPageLoaded();

    await completeProfile.submit(generateValidCpf());

    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/, { timeout: 15_000 });
  });

  test('once CPF is set, /account/complete-profile bounces back to /dashboard', async ({ page, request }) => {
    const email = uniqueEmail('cpf-gate-already');
    // Normal registration → CPF is set on this user.
    await registerViaAPI(page, email, TEST_USER.password, uniqueTenant('CPF Gate Already'));

    const token = await loginViaAPI(page, email, TEST_USER.password);
    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), token);

    // Direct navigation to the gate — RequireCpf should kick us back
    // to /dashboard since cpfRequired=false for this user.
    await page.goto('account/complete-profile');
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/, { timeout: 15_000 });
    expect(request).toBeDefined(); // silence unused param
  });

  test('submitting a CPF already used by another account → 409 inline error', async ({ page, request }) => {
    // 1) Register account A with a known CPF.
    const sharedCpf = generateValidCpf();
    const emailA = uniqueEmail('cpf-gate-dup-a');
    const respA = await request.post('api/auth/register', {
      data: {
        termsAccepted: true,
        email: emailA,
        password: TEST_USER.password,
        tenantName: uniqueTenant('CPF Gate Dup A'),
        cpf: sharedCpf,
      },
    });
    test.skip(!respA.ok(), 'Backend auth API unavailable');

    // 2) Register account B (different CPF), then clear B's CPF so the
    //    gate appears for B.
    const emailB = uniqueEmail('cpf-gate-dup-b');
    await registerViaAPI(page, emailB, TEST_USER.password, uniqueTenant('CPF Gate Dup B'));
    const cleared = await clearCpfViaBackdoor(request, emailB);
    test.skip(!cleared, 'Backend test backdoor /api/internal/test/clear-cpf unavailable');

    // 3) B's authenticated POST /complete-profile with A's CPF → 409.
    const tokenB = await loginViaAPI(page, emailB, TEST_USER.password);
    const conflict = await request.post('api/v1/account/complete-profile', {
      headers: { Authorization: `Bearer ${tokenB}` },
      data: { cpf: sharedCpf },
    });
    expect(conflict.status()).toBe(409);
    const body = await conflict.json();
    expect(body.message).toBe('errors.cpfAlreadyRegistered');
  });
});
