import { test, expect } from '@playwright/test';

/**
 * Graph DB smoke tests.
 *
 * STATUS: spec scaffolded but NEEDS REWORK before it can be enabled.
 *
 * Manual validation against DEV (2026-05-02) confirmed the LadybugDB
 * feature is wired correctly:
 *   - /actuator/health returns UP with all components healthy
 *   - 31 seeded skills present in PostgreSQL (Java, Python, etc.)
 *   - LadybugDB schema initialization logs are clean
 *
 * Two issues to fix before this spec is reliable:
 *   1. /actuator/health is NOT exposed under the /interviewme-app/
 *      subpath (deliberately — it's an ops endpoint). The default
 *      Playwright baseURL for TEST_ENV=dev/prod includes the subpath,
 *      so request.get('actuator/health') hits the SPA fallback and
 *      gets HTML back. Fix: either use an absolute localhost URL when
 *      running TEST_ENV=local, or expose actuator under the subpath
 *      via Spring management.endpoints.web.base-path.
 *   2. /api/v1/skills/catalog/search returns 403 — it's authenticated.
 *      Fix: either log in via loginViaAPI() helper, or replace the
 *      assertion with a public endpoint (e.g. GET /p/{public-slug}).
 *
 * TODO(int-008): rework with login helper + correct paths, then enable.
 *
 * Tagged @no-auth so it runs under the existing `no-auth` Playwright
 * project (matched by the `smoke` substring in the filename).
 */

const TEST_ENV = process.env.TEST_ENV || 'dev';

test.describe.skip('Smoke Test - Graph DB Wiring (TODO: rework — see file header)', () => {
  test('actuator/health reports UP (LadybugDB initialized)', async ({ request }) => {
    // Retry up to 5x with backoff to tolerate slow boots, but fail fast
    // on a non-200 status that is not a transient connection error.
    let response;
    let lastErr: unknown;
    for (let attempt = 0; attempt < 5; attempt++) {
      try {
        response = await request.get('actuator/health', { timeout: 5_000 });
        if (response.status() !== 503) break;
      } catch (err) {
        lastErr = err;
      }
      await new Promise((r) => setTimeout(r, 1_000 * (attempt + 1)));
    }

    test.skip(
      TEST_ENV === 'local' && !response,
      `App not running locally (${String(lastErr)})`
    );

    expect(response, 'actuator/health did not respond').toBeDefined();
    expect(response!.status()).toBe(200);
    const body = await response!.json();
    expect(body.status).toBe('UP');
  });

  test('skills catalog search returns seeded taxonomy', async ({ request }) => {
    // SkillTaxonomySeedService seeds well-known skills (Java, Python,
    // Spring Boot, Docker, ...) on first boot. We query for "Java"
    // because it is part of the canonical seed set.
    const response = await request.get('api/v1/skills/catalog/search?q=Java');

    test.skip(
      TEST_ENV === 'local' && response.status() === 0,
      'App not running locally'
    );

    expect(response.status(), 'catalog search must be public + 200').toBe(200);
    const body = await response.json();
    // Endpoint may return either an array or { content: [...] } page wrapper.
    const results = Array.isArray(body) ? body : body.content ?? body.results ?? [];
    expect(
      results.length,
      'expected at least 1 seeded skill matching "Java" — verify SkillTaxonomySeedService ran'
    ).toBeGreaterThanOrEqual(1);
  });
});
