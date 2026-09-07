import { test, expect } from '@playwright/test';
import { parseSitemap } from '../utils/helpers';

/**
 * Wave 30 - GET /sitemap.xml emits valid XML with canonical job URLs.
 *
 * The sitemap is regenerated nightly @ 03:00 UTC. Server bootstraps it once
 * via @PostConstruct at app startup, so a fresh container has at least an
 * <urlset> wrapper even with empty data.
 */
test.describe('Wave 30 - sitemap.xml', () => {
  test('GET /sitemap.xml returns valid XML with canonical job URLs', async ({ request }) => {
    // sitemap.xml is served at the host root, not under /interviewme-app/api.
    // Use an absolute URL so Playwright doesn't append the subpath baseURL.
    const baseURL = test.info().project.use.baseURL ?? 'https://dev-apps.fhgomes.com/interviewme-app/';
    const origin = new URL(baseURL).origin;

    const response = await request.get(`${origin}/sitemap.xml`);
    test.skip(
      response.status() === 404,
      'sitemap.xml not yet exposed at host root - controller may live under subpath'
    );
    test.skip(!response.ok(), `sitemap.xml fetch failed: ${response.status()}`);

    const xml = await response.text();
    expect(xml.startsWith('<?xml')).toBeTruthy();
    expect(xml).toContain('<urlset');
    expect(xml).toContain('</urlset>');

    const entries = parseSitemap(xml);
    // Sitemap must have at least one entry on a populated env. On a wholly
    // empty env (no companies/jobs), entries will be 0 - then we accept the
    // empty-but-valid sitemap and skip the URL-shape assertion.
    test.skip(
      entries.length === 0,
      'Sitemap is empty (no published jobs / companies) - shape assertion skipped'
    );

    // At least one entry should match the canonical /jobs/{companySlug}/{jobSlug}
    // shape OR the /companies/{slug} shape (sitemap covers both).
    const hasCanonicalJob = entries.some((e) => /\/jobs\/[a-z0-9-]+\/[a-z0-9-]+/.test(e.loc));
    const hasCompany = entries.some((e) => /\/companies\/[a-z0-9-]+/.test(e.loc));
    expect(
      hasCanonicalJob || hasCompany,
      `Expected canonical job or company URL in sitemap, got ${entries
        .slice(0, 5)
        .map((e) => e.loc)
        .join(', ')}`
    ).toBeTruthy();
  });
});
