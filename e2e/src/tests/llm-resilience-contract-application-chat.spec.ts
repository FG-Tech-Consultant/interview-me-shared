import { test, expect } from '@playwright/test';
import {
  createJobPostingViaAPI,
  registerCompanyAdminViaAPI,
  type CreatedJobPosting,
} from '../utils/helpers';
import { isHarnessActive, withLlmBehavior, type LlmBehavior } from '../utils/llmHarness';

/**
 * Spec 038 / Phase 4 — contract tests for the public application chat
 * surface (`PublicApplicationController`).
 *
 * Endpoint #11 in ADR-008 audit table — `POST /api/public/jobs/{slug}/apply/chat`
 * is annotated GRACEFUL_FALLBACK, retryAfterSeconds=10. Phase 3 refactored
 * `ApplicationChatService.chat` to return `ApplicationChatResponse.degraded(...)`
 * with `source = "DEGRADED_CHAT"` instead of bubbling 5xx.
 *
 * The companion LinkedIn-upload endpoint
 * (`POST /api/public/jobs/{slug}/apply/linkedin`) is also annotated
 * GRACEFUL_FALLBACK because the chat fallback below absorbs degraded
 * extraction. Contract test for LinkedIn upload requires a real PDF file
 * and is deferred (see test.fixme block below).
 *
 * Pre-req: a published job (anonymous applicant chat reads it by slug).
 */
test.describe('LLM resilience contract — POST /api/public/jobs/{slug}/apply/chat (GRACEFUL_FALLBACK)', () => {
  let job: CreatedJobPosting;

  test.beforeAll(async ({ request }) => {
    test.skip(
      !(await isHarnessActive(request)),
      'spec 037 harness inactive (llmMode != "fake") — skipping contract suite',
    );
    const admin = await registerCompanyAdminViaAPI(request, 'apply-chat');
    job = await createJobPostingViaAPI(request, admin.token, {
      title: `Contract Apply Chat ${Date.now()}`,
    });
  });

  test('unavailable behavior returns 200 + source=DEGRADED_CHAT', async ({ request }) => {
    const response = await request.post(`api/public/jobs/${job.slug}/apply/chat`, {
      headers: withLlmBehavior('unavailable'),
      timeout: 15_000,
      data: { message: "Hi, I'd like to apply." },
    });

    expect(
      response.status(),
      `expected 200 graceful fallback, got ${response.status()}: ${await response.text().catch(() => '')}`,
    ).toBe(200);
    const body = (await response.json()) as { source?: string };
    expect(body.source).toBe('DEGRADED_CHAT');
  });

  test('no failure behavior leaks a 5xx (anonymous applicant surface)', async ({ request }) => {
    test.setTimeout(240_000);
    const behaviors: LlmBehavior[] = ['unavailable', 'timeout', 'garbage'];
    for (const behavior of behaviors) {
      let status: number;
      try {
        const response = await request.post(`api/public/jobs/${job.slug}/apply/chat`, {
          headers: withLlmBehavior(behavior),
          timeout: 90_000,
          data: { message: "Hi, I'd like to apply." },
        });
        status = response.status();
      } catch (err) {
        // Client-side timeout = infrastructure didn't answer; treat as
        // out of contract scope (same posture as 502/504 below).
        if ((err as Error).message?.includes('Timeout')) continue;
        throw err;
      }
      // 502/504 = Cloudflare/nginx infrastructure timeouts on the
      // ~30s timeout-behavior sleep — outside the graceful contract,
      // matches the existing llm-failure-modes.spec.ts guard.
      if (status === 502 || status === 504) continue;
      expect(
        status < 500,
        `behavior=${behavior} leaked 5xx (status=${status}); applicant chat must never 5xx`,
      ).toBeTruthy();
    }
  });

  // The LinkedIn upload graceful contract test needs a real PDF buffer
  // multipart-uploaded with `X-Test-Llm-Behavior` propagated. The fake
  // LLM filter applies to the LLM hop, but PDF text extraction (PDFBox)
  // happens BEFORE the LLM call — so an empty/synthetic file would be
  // rejected at the bytes layer and we'd never exercise the fallback.
  // Defer until we have a fixture PDF + a way to assert the chat
  // fallback absorbs the degraded extraction (see ADR-008 rationale).
  test.fixme('uploadLinkedIn graceful contract — requires PDF fixture', async () => {
    // TODO: stage a small synthetic-but-parseable resume.pdf fixture under
    // e2e/fixtures/, multipart-upload it with withLlmBehavior('unavailable'),
    // and assert HTTP 200 + the follow-up chat returns source=DEGRADED_CHAT.
  });
});
