import { test, expect } from '@playwright/test';

/**
 * Wave 27 — Tenant branding + custom AI agent name + profanity gate.
 * Spec: src/specs/019-tenant-branding-and-custom-agent-name/spec.md
 *
 * The tests run against the seeded Sigma admin (demo@sigma.software) so
 * we exercise the real PUT /api/v1/company/profile path with the new
 * branding fields, the WCAG gate, and the profanity gate.
 *
 * NOTE: ROLE_ADMIN is required for the profanity-whitelist override path
 * (AC-8). The platform admin account isn't part of the standard fixture
 * pack, so AC-8 is exercised by the backend integration test instead and
 * NOT here.
 */

const SIGMA_EMAIL = 'demo@sigma.software';
// Seed default (SigmaSoftwareSeedRunner) — valid on a fresh/local DB only. Hosted
// DEV/PROD have this account rotated; export SIGMA_PASSWORD there (value in .secrets).
const SIGMA_PASSWORD = process.env.SIGMA_PASSWORD || 'SigmaDemo2026!';
const SIGMA_SLUG = 'sigma-software-group';

async function loginAsSigmaAdmin(page: import('@playwright/test').Page): Promise<string> {
  const res = await page.request.post('api/auth/login', {
    data: { email: SIGMA_EMAIL, password: SIGMA_PASSWORD },
  });
  expect(res.ok()).toBeTruthy();
  const body = await res.json();
  return body.token as string;
}

test.describe('Wave 27 — tenant branding & agent name', () => {
  test('PUT /api/v1/company/profile saves branding fields and round-trips them', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);

    const update = await page.request.put('api/v1/company/profile', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: 'Sigma Software Group',
        brandColor: '#1565C0',
        tagline: 'Software engineering, delivered.',
        agentName: 'Sigma Concierge',
      },
    });
    expect(update.ok(), `expected 200 got ${update.status()} body=${await update.text()}`).toBeTruthy();
    const body = await update.json();
    expect(body.brandColor).toBe('#1565C0');
    expect(body.tagline).toBe('Software engineering, delivered.');
    expect(body.agentName).toBe('Sigma Concierge');

    // Public surface mirrors the new fields.
    const pub = await page.request.get(`api/public/companies/${SIGMA_SLUG}`);
    expect(pub.ok()).toBeTruthy();
    const pubBody = await pub.json();
    expect(pubBody.brandColor).toBe('#1565C0');
    expect(pubBody.agentName).toBe('Sigma Concierge');
    expect(pubBody.tagline).toBe('Software engineering, delivered.');
  });

  test('PUT rejects WCAG-failing yellow brand color', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    const res = await page.request.put('api/v1/company/profile', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: 'Sigma Software Group',
        brandColor: '#FFFF00', // ~1.07:1 against white — fails AA
      },
    });
    expect(res.status()).toBe(400);
    const body = await res.json();
    expect(body.code).toBe('INSUFFICIENT_CONTRAST');
    expect(body.actualRatio).toBeLessThan(4.5);
  });

  test('PUT rejects profane agent name with PROFANITY_DETECTED code', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    const res = await page.request.put('api/v1/company/profile', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: 'Sigma Software Group',
        agentName: 'FuckYou',
      },
    });
    expect(res.status()).toBe(400);
    const body = await res.json();
    expect(body.code).toBe('PROFANITY_DETECTED');
    expect(body.field).toBe('agentName');
    // Defensive — UI must not render terms (Q5 lean: don't expose), but
    // backend exposes them in the response body for support / debug.
    expect(Array.isArray(body.detectedTerms)).toBe(true);
    expect(body.detectedTerms.length).toBeGreaterThan(0);
  });

  test('PUT rejects invalid hero image URL shape', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    const res = await page.request.put('api/v1/company/profile', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: 'Sigma Software Group',
        heroImageUrl: 'http://insecure.example.com/banner.jpg',
      },
    });
    expect(res.status()).toBe(400);
  });

  test('Scunthorpe whole-word boundary protection', async ({ page }) => {
    const token = await loginAsSigmaAdmin(page);
    const res = await page.request.put('api/v1/company/profile', {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        name: 'Sigma Software Group',
        agentName: 'Scunthorpe AI',
      },
    });
    expect(res.ok(), `Scunthorpe should pass — got ${res.status()} body=${await res.text()}`).toBeTruthy();
  });

  test.afterAll(async ({ browser }) => {
    // Reset Sigma branding to baseline so other tests don't see it.
    const page = await browser.newPage();
    try {
      const token = await loginAsSigmaAdmin(page);
      await page.request.put('api/v1/company/profile', {
        headers: { Authorization: `Bearer ${token}` },
        data: {
          name: 'Sigma Software Group',
          brandColor: '#1565C0',
          heroImageUrl: '',
          tagline: '',
          agentName: 'Sigma Concierge',
        },
      });
    } finally {
      await page.close();
    }
  });
});
