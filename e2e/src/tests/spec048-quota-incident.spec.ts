import { test, expect, type APIRequestContext } from '@playwright/test';
import { uniqueEmail } from '../utils/helpers';
import { generateValidCpf } from '../utils/cpf';
import { isHarnessActive, withLlmBehavior } from '../utils/llmHarness';

/**
 * Spec 048 — credit-quota incident UX + typed stream error codes.
 *
 * Covers:
 *  1. `POST /api/public/chat/{slug}/contact-request` — visitor leaves contact
 *     (consent-gated, validated).
 *  2. Credits exhaustion returns 402 `CHAT_QUOTA_EXCEEDED` on the blocking
 *     endpoint (frontend maps it to the incident message + leave-contact form).
 *  3. The SSE streaming endpoint reports the typed code `quota_exhausted`
 *     instead of the pre-048 opaque `stream_failed`.
 *
 * The exhaustion test drains the tenant's monthly free tier with fake-LLM
 * `ok` messages (each on a fresh session so the per-session rate limit never
 * trips). Fresh tenant per run → no cross-suite interference.
 */

interface SeededProfile {
  slug: string;
  visitorToken: string;
}

async function seedProfileWithConsentedVisitor(
  request: APIRequestContext,
  prefix: string,
): Promise<SeededProfile> {
  const registerResp = await request.post('api/auth/register', {
    data: {
      termsAccepted: true,
      email: uniqueEmail(prefix),
      password: 'TestPassword123!',
      tenantName: `${prefix}-${Date.now()}`,
      cpf: generateValidCpf(),
    },
  });
  expect(registerResp.ok(), `register failed: ${registerResp.status()}`).toBeTruthy();
  const token = ((await registerResp.json()) as { token: string }).token;

  const profileResp = await request.post('api/profiles', {
    headers: { Authorization: `Bearer ${token}` },
    data: {
      fullName: `Spec048 Owner ${Date.now()}`,
      headline: 'Spec 048 quota incident seed',
      summary: 'Profile seeded for spec 048 E2E.',
      location: 'Remote',
      languages: ['en'],
    },
    timeout: 120_000,
  });
  expect(profileResp.ok(), `profile create failed: ${profileResp.status()}`).toBeTruthy();
  const slug = ((await profileResp.json()) as { slug: string }).slug;

  const idResp = await request.post(`api/public/visitors/${slug}/identify`, {
    data: { name: 'Spec048 Recruiter', company: 'ACME', jobRole: 'Talent' },
    timeout: 60_000,
  });
  expect(idResp.ok(), `identify failed: ${idResp.status()}`).toBeTruthy();
  const visitorToken = ((await idResp.json()) as { visitorToken: string }).visitorToken;

  const meta = (await (await request.get('api/public/legal/meta')).json()) as {
    policies?: Array<{ type: string; version: number }>;
  };
  const ver = (t: string) => meta.policies?.find((p) => p.type === t)?.version ?? 1;
  const consent = await request.post(`api/public/chat/${slug}/consent`, {
    data: { visitorToken, termsVersion: ver('TERMS'), privacyVersion: ver('PRIVACY') },
  });
  expect(consent.ok(), `consent failed: ${consent.status()}`).toBeTruthy();

  return { slug, visitorToken };
}

test.describe('Spec 048 — visitor contact-request endpoint', () => {
  let seeded: SeededProfile;

  test.beforeAll(async ({ request }) => {
    seeded = await seedProfileWithConsentedVisitor(request, 's48-contact');
  });

  test('consented visitor leaves contact → 200 received', async ({ request }) => {
    const resp = await request.post(`api/public/chat/${seeded.slug}/contact-request`, {
      data: {
        visitorToken: seeded.visitorToken,
        name: 'Spec048 Recruiter',
        email: 'spec048.recruiter@example.com',
        company: 'ACME',
        message: 'Would love to talk about a role.',
      },
    });
    expect(resp.status(), await resp.text().catch(() => '')).toBe(200);
    const body = (await resp.json()) as { received?: boolean };
    expect(body.received).toBe(true);
  });

  test('missing consent → 428', async ({ request }) => {
    const resp = await request.post(`api/public/chat/${seeded.slug}/contact-request`, {
      data: {
        visitorToken: 'no-such-visitor-token',
        name: 'Ghost',
        email: 'ghost@example.com',
      },
    });
    expect(resp.status()).toBe(428);
  });

  test('invalid email → 400', async ({ request }) => {
    const resp = await request.post(`api/public/chat/${seeded.slug}/contact-request`, {
      data: {
        visitorToken: seeded.visitorToken,
        name: 'Bad Email',
        email: 'not-an-email',
      },
    });
    expect(resp.status()).toBe(400);
  });
});

test.describe('Spec 048 — credits exhaustion surfaces typed errors', () => {
  let seeded: SeededProfile;

  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — exhaustion drain needs fake LLM',
    );
    seeded = await seedProfileWithConsentedVisitor(request, 's48-quota');
  });

  test('free tier drained → 402 CHAT_QUOTA_EXCEEDED, then stream reports quota_exhausted', async ({
    request,
  }) => {
    test.setTimeout(420_000);

    // Drain the fresh tenant's monthly free tier. Each message omits the
    // sessionToken (new session per call) so the per-session rate limit never
    // trips; fake `ok` behavior keeps it cheap. Wallet balance is 0 for a new
    // tenant, so the first post-free-tier message must 402.
    let sawQuota402 = false;
    let quotaBody: { code?: string; message?: string } = {};
    let sent = 0;
    for (let attempt = 0; attempt < 200 && sent < 60; attempt++) {
      const resp = await request.post(`api/public/chat/${seeded.slug}/messages`, {
        headers: withLlmBehavior('ok'),
        timeout: 60_000,
        data: {
          message: `drain ${sent}`,
          visitorToken: seeded.visitorToken,
        },
      });
      if (resp.status() === 402) {
        sawQuota402 = true;
        quotaBody = (await resp.json().catch(() => ({}))) as typeof quotaBody;
        break;
      }
      if (resp.status() === 429) {
        // Per-IP/session rate limiter — honor Retry-After and keep draining.
        const body = (await resp.json().catch(() => ({}))) as { retryAfter?: number };
        await new Promise((r) => setTimeout(r, ((body.retryAfter ?? 5) + 1) * 1000));
        continue;
      }
      expect(
        resp.status(),
        `unexpected status draining free tier (sent=${sent}): ${resp.status()} ${await resp
          .text()
          .catch(() => '')}`,
      ).toBe(200);
      sent++;
    }
    expect(sawQuota402, 'free tier never exhausted within 60 messages').toBeTruthy();
    expect(quotaBody.code).toBe('CHAT_QUOTA_EXCEEDED');

    // Streaming endpoint (test mode) must now emit the TYPED code — the raw
    // pre-048 behavior was an opaque `stream_failed`. The drain loop above may
    // leave the per-IP rate limiter hot, so retry through 429s.
    let raw = '';
    for (let attempt = 0; attempt < 6; attempt++) {
      const streamResp = await request.post(`api/public/chat/${seeded.slug}/messages/stream`, {
        headers: { ...withLlmBehavior('ok'), Accept: 'text/event-stream' },
        timeout: 60_000,
        data: {
          message: 'still there?',
          visitorToken: seeded.visitorToken,
          debug: true,
        },
      });
      raw = await streamResp.text();
      if (streamResp.status() === 429 || raw.includes('rate_limited')) {
        await new Promise((r) => setTimeout(r, 12_000));
        continue;
      }
      break;
    }
    expect(raw, `stream body: ${raw.slice(0, 500)}`).toContain('event:error');
    expect(raw).toContain('quota_exhausted');
  });
});
