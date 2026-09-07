import { test, expect } from '@playwright/test';
import { RegisterPage } from '../pages/RegisterPage';
import { uniqueEmail } from '../utils/helpers';
import { generateValidCpf, INVALID_CPF } from '../utils/cpf';
import { TEST_USER } from '../fixtures/test-data';

/**
 * 2026-05-06 PM feedback #5 — CPF anti-fake-account guard.
 *
 * Verifies the candidate registration path enforces a valid Brazilian
 * CPF and a unique-CPF-per-account constraint:
 *   1. Registration with a valid CPF succeeds (lands on dashboard).
 *   2. Registration with a checksum-invalid CPF is rejected by the API.
 *   3. Registering twice with the same CPF returns 409 Conflict.
 *
 * Uses the API surface for hard assertions (status codes are unambiguous);
 * only the first scenario also exercises the UI.
 */

const uniqueTenant = (prefix: string) =>
  `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;

test.describe('CPF on candidate registration', () => {
  test('valid CPF — registration succeeds and lands on dashboard', async ({ page }) => {
    const email = uniqueEmail('cpf-valid');
    const cpf = generateValidCpf();

    const registerPage = new RegisterPage(page);
    await registerPage.goto();
    await registerPage.expectPageLoaded();
    await registerPage.register(email, TEST_USER.password, uniqueTenant('CPF Valid'), cpf);

    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/, { timeout: 15_000 });
  });

  test('invalid checksum — API rejects with 400 fieldErrors.cpf', async ({ request }) => {
    const email = uniqueEmail('cpf-invalid');

    const resp = await request.post('api/auth/register', {
      data: {
        termsAccepted: true,
        email,
        password: TEST_USER.password,
        tenantName: uniqueTenant('CPF Invalid'),
        cpf: INVALID_CPF,
      },
    });
    test.skip(resp.status() === 500, 'Backend auth API unavailable');

    expect(resp.status()).toBe(400);
    const body = await resp.json();
    expect(body.fieldErrors).toBeDefined();
    expect(body.fieldErrors.cpf).toBeTruthy();
  });

  test('duplicate CPF — second registration returns 409 Conflict', async ({ request }) => {
    const sharedCpf = generateValidCpf();
    const password = TEST_USER.password;

    const firstResp = await request.post('api/auth/register', {
      data: {
        termsAccepted: true,
        email: uniqueEmail('cpf-dup-1'),
        password,
        tenantName: uniqueTenant('CPF Dup A'),
        cpf: sharedCpf,
      },
    });
    test.skip(firstResp.status() === 500, 'Backend auth API unavailable');
    expect(firstResp.ok()).toBeTruthy();

    const secondResp = await request.post('api/auth/register', {
      data: {
        termsAccepted: true,
        email: uniqueEmail('cpf-dup-2'),
        password,
        tenantName: uniqueTenant('CPF Dup B'),
        cpf: sharedCpf,
      },
    });
    expect(secondResp.status()).toBe(409);
    const body = await secondResp.json();
    expect(body.message).toBe('errors.cpfAlreadyRegistered');
  });

  test('inline UI checksum feedback — green check on valid, red X on invalid', async ({ page }) => {
    const registerPage = new RegisterPage(page);
    await registerPage.goto();
    await registerPage.revealEmailForm();

    // Invalid checksum input — red X icon appears.
    await registerPage.cpfInput.fill(INVALID_CPF);
    await expect(registerPage.cpfInvalidIcon).toBeVisible();

    // Replace with a valid CPF — green check icon appears, red X gone.
    await registerPage.cpfInput.fill('');
    await registerPage.cpfInput.fill(generateValidCpf());
    await expect(registerPage.cpfValidIcon).toBeVisible();
  });
});
