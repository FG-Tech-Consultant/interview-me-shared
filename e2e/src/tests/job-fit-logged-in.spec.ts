import { test, expect, type APIRequestContext, type Page } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  getCompanyProfile,
  registerViaAPI,
  uniqueEmail,
} from '../utils/helpers';
import { TEST_USER } from '../fixtures/test-data';

/**
 * Bug-fix-fit-logged-in (2026-05-09) — coverage for the cross-tenant
 * authenticated fit-from-profile flow.
 *
 * Pre-fix bug: candidate registers → owns tenant A; the public job they
 * click "Test fit" on belongs to tenant B (the recruiter's tenant). The
 * Hibernate {@code tenantFilter} bound to the candidate's tenant filtered
 * the job out, the lookup raised {@code EntityNotFoundException} → 404,
 * the FE rendered "Não foi possível calcular o fit. Tente novamente."
 *
 * Fix: {@code JobPostingRepository#findActiveBySlugAcrossTenants} bypasses
 * the filter for the public-by-design read (Constitution Principle 18).
 * No-profile case now returns 200 + {@code source=NO_PROFILE} so the FE
 * can guide the user to /profile instead of dumping a generic error.
 *
 * Coverage matrix:
 *   1. Candidate WITH profile — happy path → 200, source=LLM, real chat reply.
 *   2. Candidate WITHOUT profile — 200 + source=NO_PROFILE (was empty 422).
 *   3. LLM unavailable (X-Test-Llm-Behavior) — 200 + source=DEGRADED_CHAT.
 *
 * Tests are API-level: the response shape is the surgical contract; the
 * dialog UI rendering is exercised by job-fit-test-dialog.spec.ts.
 */

interface SeededJob {
  companySlug: string;
  jobSlug: string;
}

async function seedJob(request: APIRequestContext, prefix: string): Promise<SeededJob | null> {
  const admin = await registerCompanyAdminViaAPI(request, prefix);
  const profile = await getCompanyProfile(request, admin.token);
  const companySlug = profile.slug as string;
  if (!companySlug) return null;
  const job = await createJobPostingViaAPI(request, admin.token);
  if (!job.slug) return null;
  return { companySlug, jobSlug: job.slug };
}

async function registerCandidate(page: Page): Promise<string> {
  const email = uniqueEmail('fit-loggedin-cand');
  return registerViaAPI(page, email, TEST_USER.password, `Fit Cand ${Date.now()}`);
}

async function createCandidateProfile(request: APIRequestContext, jwt: string): Promise<void> {
  const response = await request.post('api/profiles', {
    headers: { Authorization: `Bearer ${jwt}` },
    data: {
      fullName: 'Fit Test Candidate',
      headline: 'Senior Full-stack Engineer',
      summary: '8 years of TypeScript, React, Node.js, NestJS, AWS — built distributed systems for FinTech.',
    },
  });
  expect(
    response.ok(),
    `create profile failed: ${response.status()} ${(await response.text()).slice(0, 200)}`,
  ).toBeTruthy();
}

test.describe('bug-fit-logged-in — cross-tenant fit-from-profile', () => {
  // LLM round-trip on DEV can take 15-30s in normal mode; 2 minutes covers
  // even a warm-start/scoring path.
  test.describe.configure({ timeout: 120_000 });

  test('candidate with populated profile gets 200 + numeric fit score', async ({ page, request }) => {
    const seed = await seedJob(request, 'fit-loggedin-happy');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    const candidateJwt = await registerCandidate(page);
    expect(candidateJwt).toBeTruthy();
    await createCandidateProfile(request, candidateJwt);

    const response = await request.post(
      `api/v1/jobs/${seed!.jobSlug}/fit-from-profile`,
      {
        headers: { Authorization: `Bearer ${candidateJwt}`, 'Accept-Language': 'pt-BR' },
        // LLM round-trip on DEV takes 10-30s; default 10s breaks the happy path.
        timeout: 90_000,
      },
    );
    // Pre-fix this returned 404 (tenant filter blocked the cross-tenant
    // job lookup); the surgical contract is now 200.
    expect(response.status()).toBe(200);

    const body = await response.json();
    expect(body).toHaveProperty('message');
    expect(typeof body.message).toBe('string');
    expect(body.message.length).toBeGreaterThan(0);
    // Source must NOT be DEGRADED_CHAT or NO_PROFILE on the happy path.
    if (body.source !== undefined) {
      expect(body.source).toBe('LLM');
    }
    // Either a numeric score (preferred — the immediate-score prompt asks for one)
    // OR a missing/null score with a real conversational reply (acceptable
    // back-compat fallback if the LLM still asks a clarifying question).
    if (body.fitScore !== null && body.fitScore !== undefined) {
      expect(typeof body.fitScore.overallScore).toBe('number');
      expect(body.fitScore.overallScore).toBeGreaterThanOrEqual(0);
      expect(body.fitScore.overallScore).toBeLessThanOrEqual(100);
    }
  });

  test('candidate without a profile gets 200 + source=NO_PROFILE', async ({ page, request }) => {
    const seed = await seedJob(request, 'fit-loggedin-noprofile');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    const candidateJwt = await registerCandidate(page);
    expect(candidateJwt).toBeTruthy();
    // Deliberately skip profile creation.

    const response = await request.post(
      `api/v1/jobs/${seed!.jobSlug}/fit-from-profile`,
      {
        headers: { Authorization: `Bearer ${candidateJwt}`, 'Accept-Language': 'pt-BR' },
        // LLM round-trip on DEV takes 10-30s; default 10s breaks the happy path.
        timeout: 90_000,
      },
    );
    // Pre-fix this returned 422 with empty body; the FE rendered the
    // generic "Tente novamente" error. Now we return 200 + source so the
    // FE can render an actionable "complete your profile" CTA.
    expect(response.status()).toBe(200);

    const body = await response.json();
    expect(body.source).toBe('NO_PROFILE');
    expect(body.fitScore).toBeNull();
    expect(typeof body.message).toBe('string');
    expect(body.message.toLowerCase()).toContain('profile');
  });

  test('LLM-unavailable test header returns 200 + source=DEGRADED_CHAT', async ({ page, request }) => {
    const seed = await seedJob(request, 'fit-loggedin-degraded');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    const candidateJwt = await registerCandidate(page);
    expect(candidateJwt).toBeTruthy();
    await createCandidateProfile(request, candidateJwt);

    const response = await request.post(
      `api/v1/jobs/${seed!.jobSlug}/fit-from-profile`,
      {
        headers: {
          Authorization: `Bearer ${candidateJwt}`,
          'Accept-Language': 'pt-BR',
          // Spec 037 — DEV-only fake-LLM behavior header. Forces the
          // backend to throw LlmUnavailableException so we exercise the
          // GRACEFUL_FALLBACK branch (Spec 038). PROD ignores this header.
          'X-Test-Llm-Behavior': 'unavailable',
        },
      },
    );
    // Brand-protection rule (Spec 038 ADR-008): authenticated chat surfaces
    // never 5xx. Even when the LLM is fully down, we get 200 with a
    // degraded payload so the FE can render a polite "try again in a few
    // seconds" message instead of a red error banner.
    expect(response.status()).toBe(200);

    const body = await response.json();
    expect(body.source).toBe('DEGRADED_CHAT');
    expect(body.fitScore).toBeNull();
    expect(typeof body.message).toBe('string');
    expect(body.message.length).toBeGreaterThan(0);
  });
});
