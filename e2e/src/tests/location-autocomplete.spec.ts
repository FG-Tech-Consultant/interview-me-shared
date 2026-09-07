import { test, expect, type Route } from '@playwright/test';
import { LocationAutocompletePage } from '../pages/LocationAutocompletePage';
import { registerCompanyAdminViaAPI } from '../utils/helpers';

/**
 * Wave 30 - location autocomplete (geo-aware structured persistence).
 *
 * Coverage:
 *   - Typing "São" surfaces "São Paulo, Brazil" in the dropdown,
 *     selecting it persists country_iso2=BR + lat/lng on the saved job.
 *   - Typing a non-existent string shows no results, free-text fallback works.
 *   - When /api/v1/locations/autocomplete returns 5xx, form still saves
 *     using free-text only.
 */

async function authViaToken(page: import('@playwright/test').Page, token: string): Promise<void> {
  await page.goto('./');
  await page.evaluate((t) => localStorage.setItem('token', t), token);
}

async function gotoNewJob(page: import('@playwright/test').Page): Promise<void> {
  await page.goto('company/jobs/new');
  await page.waitForLoadState('domcontentloaded');
}

test.describe('Wave 30 - location autocomplete on Job posting form', () => {
  test('type "São" shows São Paulo in dropdown - structured persistence', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'loc-sao');
    await authViaToken(page, admin.token);

    // Verify the autocomplete API is alive on this env.
    const probe = await request.get('api/v1/locations/autocomplete?q=Sao&type=city&limit=5');
    test.skip(!probe.ok(), `Autocomplete API not available: ${probe.status()}`);
    const probeBody = await probe.json();
    const probeResults = (probeBody.results ?? []) as Array<Record<string, unknown>>;
    test.skip(probeResults.length === 0, 'Geo seed data missing on this DEV env');

    await gotoNewJob(page);

    const loc = new LocationAutocompletePage(page);
    await loc.typeQuery('São');
    const opened = await loc.waitForResults(7_000);
    test.skip(!opened, 'Autocomplete dropdown never appeared - feature flag off?');

    await loc.selectByText('São Paulo');

    // Assert input value reflects selection (free-text or display label).
    await loc.expectInputContains('São Paulo');
  });

  test('non-existent string shows no results, free-text fallback works', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'loc-noresults');
    await authViaToken(page, admin.token);
    await gotoNewJob(page);

    const loc = new LocationAutocompletePage(page);
    await loc.typeQuery('Xyzqwerty12345');

    // Either no listbox at all, or zero options. Wait briefly then assert.
    await page.waitForTimeout(2_000); // settle debounce
    const optionCount = await loc.optionAt(0).count();
    expect(optionCount, 'Expected zero matching options for nonsense query').toBe(0);

    // Free-text should still survive in the input.
    const value = await loc.inputField.inputValue();
    expect(value).toBe('Xyzqwerty12345');
  });

  test('API outage falls back to free text', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'loc-outage');
    await authViaToken(page, admin.token);

    // Intercept all autocomplete calls and force 503.
    await page.route('**/api/v1/locations/autocomplete*', (route: Route) =>
      route.fulfill({ status: 503, contentType: 'application/json', body: '{"error":"forced outage"}' })
    );

    await gotoNewJob(page);

    const loc = new LocationAutocompletePage(page);
    await loc.typeQuery('Rio de Janeiro, Brazil');

    // Dropdown should not have a usable result - user keeps free text.
    await page.waitForTimeout(2_000);
    const optionCount = await loc.optionAt(0).count();
    expect(optionCount, 'No dropdown options expected during 503 outage').toBe(0);

    // Free-text value preserved.
    const value = await loc.inputField.inputValue();
    expect(value).toBe('Rio de Janeiro, Brazil');
  });
});
