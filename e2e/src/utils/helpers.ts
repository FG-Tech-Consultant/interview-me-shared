import { APIRequestContext, Page, expect } from '@playwright/test';
import { ROUTES } from '../fixtures/test-data';
import { generateValidCpf } from './cpf';

/**
 * Wait for the page to be fully loaded (no pending network requests).
 */
export async function waitForPageReady(page: Page): Promise<void> {
  await page.waitForLoadState('networkidle');
}

/**
 * Login via API and store auth state. Used by auth.setup.ts.
 */
export async function loginViaAPI(
  page: Page,
  email: string,
  password: string
): Promise<string> {
  const response = await page.request.post('api/auth/login', {
    data: { email, password },
  });
  expect(response.ok()).toBeTruthy();
  const body = await response.json();
  const token = body.token;
  expect(token).toBeTruthy();
  return token;
}

/**
 * Register a new user via API. Returns the JWT token.
 *
 * 2026-05-06 PM feedback #5 — registration now requires a valid CPF.
 * The caller may pass a CPF; if omitted, one is generated on the fly.
 */
export async function registerViaAPI(
  page: Page,
  email: string,
  password: string,
  tenantName: string,
  cpf?: string
): Promise<string> {
  // generateValidCpf is statically imported at the top of this file (Agent H
  // fix: dynamic `await import('./cpf')` was crashing every flow-project test
  // that called registerViaAPI).
  //
  // The CPF space is 10^9; on a long-lived DEV database the random
  // generator can rarely collide with a previously-seeded number. If the
  // BE returns 409 errors.cpfAlreadyRegistered we try a couple more
  // generated values before bubbling the failure. Caller-supplied CPFs
  // are NOT auto-rotated — that's an intentional contract (Agent G).
  const maxAttempts = cpf ? 1 : 4;
  let lastStatus = 0;
  let lastBody = '';
  for (let attempt = 0; attempt < maxAttempts; attempt++) {
    const candidateCpf = cpf ?? generateValidCpf();
    const response = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password, tenantName, cpf: candidateCpf },
    });
    if (response.ok()) {
      const body = await response.json();
      const token = body.token;
      expect(token).toBeTruthy();
      return token;
    }
    lastStatus = response.status();
    lastBody = (await response.text()).slice(0, 200);
    // Retry on CPF collision (409 with cpfAlreadyRegistered) or transient
    // 5xx (DEV env can blip during parallel runs). Anything else is a
    // real failure — bubble immediately.
    const cpfCollision = lastStatus === 409 && lastBody.toLowerCase().includes('cpf');
    const transient5xx = lastStatus >= 500 && lastStatus < 600;
    if (!cpfCollision && !transient5xx) break;
  }
  expect(
    false,
    `register failed after ${maxAttempts} attempts: status=${lastStatus} body=${lastBody}`,
  ).toBeTruthy();
  return '';
}

/**
 * Set JWT token in localStorage and navigate to a page.
 */
export async function setAuthAndNavigate(
  page: Page,
  token: string,
  route: string
): Promise<void> {
  await page.goto('./');
  await page.evaluate((t) => localStorage.setItem('token', t), token);
  await page.goto(route);
  await waitForPageReady(page);
}

/**
 * Assert we are redirected to login when not authenticated.
 */
export async function expectRedirectToLogin(page: Page): Promise<void> {
  await expect(page).toHaveURL(new RegExp(ROUTES.login));
}

/**
 * Generate a unique email for test isolation.
 */
export function uniqueEmail(prefix = 'e2e'): string {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}@interview-me.dev`;
}

/**
 * Take a named screenshot for debugging.
 */
export async function debugScreenshot(page: Page, name: string): Promise<void> {
  await page.screenshot({ path: `test-results/debug-${name}.png` });
}

/**
 * Delete the current user's account via API (hard delete).
 * Requires the confirmation text "DELETE MY ACCOUNT".
 * Silently ignores failures (token may be invalid if account already deleted).
 */
export async function deleteAccountViaAPI(
  page: Page,
  token: string
): Promise<void> {
  try {
    await page.request.delete('api/v1/account', {
      headers: { Authorization: `Bearer ${token}` },
      data: { confirmation: 'DELETE MY ACCOUNT' },
    });
  } catch {
    // Ignore cleanup errors
  }
}

// =====================================================================
// OAuth2 helpers (Wave 21 — Public API + OAuth2)
// =====================================================================

export interface CompanyAdminContext {
  email: string;
  password: string;
  companyName: string;
  token: string;
  tenantId?: number;
}

/**
 * Register a new COMPANY_ADMIN tenant via /api/v1/company/register.
 * Returns the first-party JWT and email/password for later login.
 */
export async function registerCompanyAdminViaAPI(
  request: APIRequestContext,
  prefix = 'oauth'
): Promise<CompanyAdminContext> {
  const email = uniqueEmail(prefix);
  const password = 'TestPassword123!';
  const companyName = `${prefix}-co-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
  const response = await request.post('api/v1/company/register', {
    data: {
      termsAccepted: true,
      companyName,
      adminName: 'OAuth QA Admin',
      email,
      password,
      sector: 'Tech',
      size: '1-10',
      country: 'BR',
      city: 'Sao Paulo',
      description: 'E2E OAuth QA tenant',
    },
  });
  expect(response.ok(), `company register failed: ${response.status()} ${await safeText(response)}`).toBeTruthy();
  const body = await response.json();
  return { email, password, companyName, token: body.token };
}

export interface CreatedApiClient {
  id: number;
  clientId: string;
  clientSecret: string;
  scopes: string[];
}

/**
 * Create an OAuth2 API client for the authenticated COMPANY_ADMIN.
 * Uses POST /api/v1/admin/api-clients. Returns the once-shown clientSecret.
 */
export async function createOAuth2Client(
  request: APIRequestContext,
  jwt: string,
  name: string,
  scopes: string[]
): Promise<CreatedApiClient> {
  const response = await request.post('api/v1/admin/api-clients', {
    headers: { Authorization: `Bearer ${jwt}` },
    data: { name, scopes },
  });
  expect(response.ok(), `create OAuth2 client failed: ${response.status()} ${await safeText(response)}`).toBeTruthy();
  const body = await response.json();
  return {
    id: body.id,
    clientId: body.clientId,
    clientSecret: body.clientSecret,
    scopes: Array.isArray(body.scopes) ? body.scopes : Array.from(body.scopes ?? []),
  };
}

/**
 * Revoke an OAuth2 API client by id (DELETE /api/v1/admin/api-clients/{id}).
 */
export async function revokeOAuth2Client(
  request: APIRequestContext,
  jwt: string,
  id: number
): Promise<void> {
  const response = await request.delete(`api/v1/admin/api-clients/${id}`, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
  expect(response.status(), `revoke client status: ${response.status()}`).toBeLessThan(400);
}

export interface OAuth2TokenResponse {
  access_token: string;
  token_type: string;
  expires_in: number;
  scope?: string;
}

export interface CreatedJobPosting {
  id: number;
  slug: string;
  title: string;
}

/**
 * Create a job posting in the caller's tenant via the first-party
 * `POST /api/v1/jobs` endpoint. Requires a COMPANY_ADMIN JWT.
 *
 * The DB has a global UNIQUE constraint on `job_posting.slug`, and the
 * server-side slug generator only checks the live (deletedAt IS NULL) row
 * — soft-deleted leftovers can still trigger duplicate-key 500s. To stay
 * self-contained, callers SHOULD pass a unique title (or rely on the
 * default which embeds Date.now() + a random suffix).
 */
export async function createJobPostingViaAPI(
  request: APIRequestContext,
  jwt: string,
  overrides: Partial<{
    title: string;
    description: string;
    requirements: string;
    benefits: string;
    location: string;
    workModel: string;
    salaryRange: string;
    experienceLevel: string;
    requiredSkills: string[];
    niceToHaveSkills: string[];
    status: string;
  }> = {}
): Promise<CreatedJobPosting> {
  const uniqueSuffix = `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
  const payload = {
    title: overrides.title ?? `E2E QA Job ${uniqueSuffix}`,
    description: overrides.description ?? 'E2E QA seed job for tenant isolation tests.',
    requirements: overrides.requirements ?? 'Java 21, Spring Boot 3.',
    benefits: overrides.benefits ?? 'Health insurance, remote.',
    location: overrides.location ?? 'Remote',
    workModel: overrides.workModel ?? 'REMOTE',
    salaryRange: overrides.salaryRange ?? 'USD 120k-180k',
    experienceLevel: overrides.experienceLevel ?? 'SENIOR',
    requiredSkills: overrides.requiredSkills ?? ['Java', 'Spring Boot'],
    niceToHaveSkills: overrides.niceToHaveSkills ?? ['Kafka', 'AWS'],
    ...(overrides.status ? { status: overrides.status } : {}),
  };
  const response = await request.post('api/v1/jobs', {
    headers: { Authorization: `Bearer ${jwt}` },
    data: payload,
  });
  expect(
    response.ok(),
    `create job failed: ${response.status()} ${await safeText(response)}`
  ).toBeTruthy();
  const body = await response.json();
  return { id: body.id, slug: body.slug, title: body.title };
}

/**
 * Fetch the authenticated COMPANY_ADMIN's company id via
 * `GET /api/v1/company/profile`. Used by tests that need to reference a
 * tenant's company id in OAuth2 public-API payloads.
 */
export async function getCompanyIdForAdmin(
  request: APIRequestContext,
  jwt: string
): Promise<number> {
  const response = await request.get('api/v1/company/profile', {
    headers: { Authorization: `Bearer ${jwt}` },
  });
  expect(
    response.ok(),
    `get company profile failed: ${response.status()} ${await safeText(response)}`
  ).toBeTruthy();
  const body = await response.json();
  return body.id as number;
}

export interface CreatedJobApplication {
  applicationId: number;
  alreadyExisted: boolean;
}

/**
 * Submit an anonymous "leave contact" application against a public job slug.
 * Used to seed an application row for tenant-isolation tests. No auth needed.
 */
export async function leaveJobContactViaAPI(
  request: APIRequestContext,
  slug: string,
  overrides: Partial<{ name: string; email: string; phone: string; notes: string }> = {}
): Promise<CreatedJobApplication> {
  const uniqueSuffix = `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
  const payload = {
    name: overrides.name ?? `QA Candidate ${uniqueSuffix}`,
    email: overrides.email ?? `qa-candidate-${uniqueSuffix}@interview-me.dev`,
    phone: overrides.phone ?? '+1-555-0100',
    notes: overrides.notes ?? 'E2E QA leave-contact seed.',
  };
  const response = await request.post(`api/public/jobs/${slug}/leave-contact`, {
    data: payload,
  });
  expect(
    response.ok(),
    `leave-contact failed: ${response.status()} ${await safeText(response)}`
  ).toBeTruthy();
  const body = await response.json();
  return {
    applicationId: body.applicationId as number,
    alreadyExisted: Boolean(body.alreadyExisted),
  };
}

/**
 * Exchange client credentials for an access token via POST /oauth2/token.
 * Uses HTTP Basic auth header with form-urlencoded grant_type body.
 */
export async function getOAuth2Token(
  request: APIRequestContext,
  clientId: string,
  clientSecret: string,
  scope?: string
): Promise<OAuth2TokenResponse> {
  const basic = Buffer.from(`${clientId}:${clientSecret}`).toString('base64');
  const form: Record<string, string> = { grant_type: 'client_credentials' };
  if (scope) form.scope = scope;
  const response = await request.post('oauth2/token', {
    headers: {
      Authorization: `Basic ${basic}`,
      'Content-Type': 'application/x-www-form-urlencoded',
    },
    form,
  });
  expect(response.ok(), `oauth2 token failed: ${response.status()} ${await safeText(response)}`).toBeTruthy();
  return (await response.json()) as OAuth2TokenResponse;
}

/**
 * Decode a JWT (base64url, no signature verification).
 * Returns the decoded payload claims or throws if malformed.
 */
export function decodeJwt(token: string): Record<string, unknown> {
  const parts = token.split('.');
  if (parts.length !== 3) {
    throw new Error(`Malformed JWT: expected 3 parts, got ${parts.length}`);
  }
  const payload = parts[1];
  const padded = payload + '='.repeat((4 - (payload.length % 4)) % 4);
  const normalised = padded.replace(/-/g, '+').replace(/_/g, '/');
  const json = Buffer.from(normalised, 'base64').toString('utf8');
  return JSON.parse(json) as Record<string, unknown>;
}

/**
 * Extract the raw one-time claim token from a provisioning `claimUrl`
 * (Spec 041). The backend emits an absolute URL like
 * `http://host:8081/claim?token=<raw>`; we only care about the token.
 */
export function parseClaimToken(claimUrl: string): string {
  const match = /[?&]token=([^&]+)/.exec(claimUrl);
  if (!match) {
    throw new Error(`claimUrl has no token query param: ${claimUrl}`);
  }
  return decodeURIComponent(match[1]);
}

async function safeText(response: { text(): Promise<string> }): Promise<string> {
  try {
    const t = await response.text();
    return t.slice(0, 200);
  } catch {
    return '<no body>';
  }
}

// =====================================================================
// Wave 27 + Wave 30 helpers - branding, company profile, jobs, sitemap.
// =====================================================================

export interface BrandingPatch {
  brandColor?: string | null;
  tagline?: string;
  agentName?: string;
  heroImageUrl?: string;
  name?: string;
  slug?: string;
  description?: string;
}

/**
 * Update the authenticated COMPANY_ADMIN's branding fields via
 * PUT /api/v1/company/profile. Returns the raw status + body so callers
 * can assert on validation failures (400 INSUFFICIENT_CONTRAST,
 * PROFANITY_DETECTED, 409 company_slug_frozen, etc.).
 */
export async function setBranding(
  request: APIRequestContext,
  jwt: string,
  patch: BrandingPatch
): Promise<{ status: number; body: Record<string, unknown> | null }> {
  // PUT /api/v1/company/profile is a full-document update — `name` is
  // @NotBlank, so we must merge the patch onto the persisted profile
  // before sending. Callers can still treat this helper as a partial.
  const current = await request.get('api/v1/company/profile', {
    headers: { Authorization: `Bearer ${jwt}` },
  });
  const base = current.ok()
    ? ((await current.json()) as Record<string, unknown>)
    : ({} as Record<string, unknown>);
  const merged = { ...base, ...patch } as Record<string, unknown>;
  const response = await request.put('api/v1/company/profile', {
    headers: { Authorization: `Bearer ${jwt}` },
    data: merged,
  });
  let body: Record<string, unknown> | null = null;
  try {
    body = (await response.json()) as Record<string, unknown>;
  } catch {
    body = null;
  }
  return { status: response.status(), body };
}

/**
 * Fetch the authenticated COMPANY_ADMIN's full company profile via
 * GET /api/v1/company/profile. Asserts 2xx and returns parsed body.
 */
export async function getCompanyProfile(
  request: APIRequestContext,
  jwt: string
): Promise<Record<string, unknown>> {
  const response = await request.get('api/v1/company/profile', {
    headers: { Authorization: `Bearer ${jwt}` },
  });
  expect(
    response.ok(),
    `get company profile failed: ${response.status()} ${await safeText(response)}`
  ).toBeTruthy();
  return (await response.json()) as Record<string, unknown>;
}

/**
 * Fetch a public job by legacy single-segment slug via
 * GET /api/public/jobs/{slug}. Returns parsed body when ok, status otherwise.
 */
export async function getJobBySlug(
  request: APIRequestContext,
  slug: string
): Promise<{ status: number; body: Record<string, unknown> | null }> {
  const response = await request.get(`api/public/jobs/${slug}`);
  let body: Record<string, unknown> | null = null;
  if (response.ok()) {
    body = (await response.json()) as Record<string, unknown>;
  }
  return { status: response.status(), body };
}

/**
 * Sitemap entry shape (loc + optional lastmod). Result of parseSitemap.
 */
export interface SitemapUrl {
  loc: string;
  lastmod?: string;
}

/**
 * Parse a sitemap.xml string into an array of {loc, lastmod} entries.
 * Uses regex - the server-emitted sitemap is shallow and well-formed,
 * and a full DOMParser is not available in the node Playwright runner.
 */
export function parseSitemap(xml: string): SitemapUrl[] {
  const urls: SitemapUrl[] = [];
  const urlBlockRe = /<url>\s*([\s\S]*?)\s*<\/url>/g;
  let match: RegExpExecArray | null;
  while ((match = urlBlockRe.exec(xml)) !== null) {
    const block = match[1];
    const locMatch = /<loc>([^<]+)<\/loc>/.exec(block);
    const lastmodMatch = /<lastmod>([^<]+)<\/lastmod>/.exec(block);
    if (locMatch) {
      const entry: SitemapUrl = { loc: locMatch[1] };
      if (lastmodMatch) entry.lastmod = lastmodMatch[1];
      urls.push(entry);
    }
  }
  return urls;
}
