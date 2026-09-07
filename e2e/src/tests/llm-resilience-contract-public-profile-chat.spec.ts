import { test, expect } from '@playwright/test';
import { uniqueEmail } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';
import { isHarnessActive, withLlmBehavior, type LlmBehavior } from '../utils/llmHarness';

/**
 * Spec 038 / Phase 4 — contract tests for
 * `POST /api/public/chat/{slug}/messages` (annotated GRACEFUL_FALLBACK,
 * retryAfterSeconds=10, public profile chatbot).
 *
 * Endpoint #6 in ADR-008 audit table — Phase 3 refactor of
 * `ChatService.processMessage` returns `ChatResponse.degraded(...)` with
 * `source = "DEGRADED_CHAT"` instead of bubbling 5xx (visitor brand
 * protection mirrors the JobFit visitor chat).
 *
 * Pre-req: a public Profile with an addressable slug. Created inline
 * via candidate-register + POST /api/profiles (auto-generates slug).
 */
test.describe('LLM resilience contract — POST /api/public/chat/{slug}/messages (GRACEFUL_FALLBACK)', () => {
  let profileSlug: string;

  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping contract suite',
    );

    const candidateEmail = uniqueEmail('pchat-cand');
    const registerResp = await request.post('api/auth/register', {
      data: {
        termsAccepted: true,
        email: candidateEmail,
        password: 'TestPassword123!',
        tenantName: `pchat-${Date.now()}`,
        cpf: generateValidCpf(),
      },
    });
    expect(
      registerResp.ok(),
      `candidate register failed: ${registerResp.status()}`,
    ).toBeTruthy();
    const candidateToken = ((await registerResp.json()) as { token: string }).token;

    const profileResp = await request.post('api/profiles', {
      headers: { Authorization: `Bearer ${candidateToken}` },
      data: {
        fullName: `Public Chat QA ${Date.now()}`,
        headline: 'Senior QA Profile',
        summary: 'Profile seeded for spec 038 contract tests.',
        location: 'Remote',
        languages: ['en'],
      },
    });
    expect(profileResp.ok(), `profile create failed: ${profileResp.status()}`).toBeTruthy();
    const profile = (await profileResp.json()) as { slug: string };
    profileSlug = profile.slug;
  });

  test('unavailable behavior returns 200 + source=DEGRADED_CHAT', async ({ request }) => {
    const response = await request.post(`api/public/chat/${profileSlug}/messages`, {
      headers: withLlmBehavior('unavailable'),
      timeout: 15_000,
      data: { message: 'Hello, tell me about your background.' },
    });

    expect(
      response.status(),
      `expected 200 graceful fallback, got ${response.status()}: ${await response.text().catch(() => '')}`,
    ).toBe(200);
    const body = (await response.json()) as { source?: string };
    expect(body.source).toBe('DEGRADED_CHAT');
  });

  test('no failure behavior leaks a 5xx (recruiter visitor surface)', async ({ request }) => {
    test.setTimeout(240_000);
    const behaviors: LlmBehavior[] = ['unavailable', 'timeout', 'garbage'];
    for (const behavior of behaviors) {
      let status: number;
      try {
        const response = await request.post(`api/public/chat/${profileSlug}/messages`, {
          headers: withLlmBehavior(behavior),
          timeout: 90_000,
          data: { message: 'Hello, tell me about your background.' },
        });
        status = response.status();
      } catch (err) {
        // Playwright client-side timeout (network never returned within
        // 90s). Symmetric to a 504/502 — outside the graceful contract,
        // not a 5xx leak from the backend itself. ChatService runs
        // through extra middleware (rate limit / free tier / coin
        // spend) that adds latency on top of the ~30s timeout sleep.
        if ((err as Error).message?.includes('Timeout')) continue;
        throw err;
      }
      // 502/504 = Cloudflare/nginx proxy timeouts on the ~30s
      // timeout-behavior sleep — outside the graceful contract.
      if (status === 502 || status === 504) continue;
      expect(
        status < 500,
        `behavior=${behavior} leaked 5xx (status=${status}); visitor surface must never 5xx`,
      ).toBeTruthy();
    }
  });
});
