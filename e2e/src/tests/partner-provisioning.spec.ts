import { test, expect } from '@playwright/test';
import {
  createOAuth2Client,
  getOAuth2Token,
  uniqueEmail,
  parseClaimToken,
  CreatedApiClient,
} from '@utils/helpers';
import { ADMIN_USER, API, PARTNER, ROUTES } from '@fixtures/test-data';

/**
 * Spec 041 — Partner Provisioning API (M2M, OAuth2 client_credentials).
 *
 * A partner OAuth2 client (scope `professionals:provision`, ADMIN-granted)
 * provisions an *unclaimed* professional account and populates the resume,
 * then the professional claims it (sets password + accepts terms) and logs in.
 *
 * These are request-based tests against the public/partner API, plus a light
 * UI test for the /claim page. Everything is gated on the seeded ADMIN account
 * and a healthy backend via `test.skip(!resp.ok(), ...)`.
 *
 * Isolation: provisioned professionals create REAL tenants/users on DEV, so all
 * emails use the `e2e-*@interview-me.dev` prefix which global-teardown cleans.
 */

const CLAIM_PASSWORD = 'ClaimPass123!';

test.describe('Spec 041 — Partner Provisioning API', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(90_000);

  let adminToken = '';
  let partner: CreatedApiClient | null = null;
  let partnerToken = '';

  // Shared state populated by the provisioning test and consumed downstream.
  let proId = 0;
  let proEmail = '';
  let claimToken = '';
  let experienceId = 0;
  let projectId = 0;

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const request = page.request;

    const loginResp = await request.post(API.auth.login, {
      data: { email: ADMIN_USER.email, password: ADMIN_USER.password },
    });
    if (!loginResp.ok()) {
      await page.close();
      test.skip(true, `Admin login failed (${loginResp.status()}) — admin account may not exist`);
      return;
    }
    adminToken = (await loginResp.json()).token as string;

    // ADMIN grants a partner client with the provisioning scope.
    partner = await createOAuth2Client(
      request,
      adminToken,
      `e2e-mini-mentor-${Date.now()}`,
      [PARTNER.scope],
    );
    const tok = await getOAuth2Token(request, partner.clientId, partner.clientSecret, PARTNER.scope);
    partnerToken = tok.access_token;
    expect(tok.token_type).toMatch(/bearer/i);
    expect(tok.scope).toContain(PARTNER.scope);

    await page.close();
  });

  const bearer = (token: string) => ({ Authorization: `Bearer ${token}` });

  test('provisions an unclaimed professional and returns a claimUrl', async ({ request }) => {
    test.skip(!partnerToken, 'No partner token — bootstrap failed/skipped');
    proEmail = uniqueEmail('e2e-partner');
    const resp = await request.post(PARTNER.provision, {
      headers: bearer(partnerToken),
      data: {
        email: proEmail,
        fullName: 'Ana Mentorada',
        headline: 'Backend Engineer',
        summary: 'Provisioned as a mentorship outcome.',
        location: 'Sao Paulo, BR',
        languages: ['pt-BR', 'en'],
        professionalLinks: { linkedin: 'https://linkedin.com/in/ana-mentorada' },
        externalRef: `mini-mentor-${Date.now()}`,
        locale: 'pt-BR',
      },
    });
    expect(resp.ok(), `provision failed: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    const body = await resp.json();
    proId = body.professionalId as number;
    expect(proId).toBeGreaterThan(0);
    expect(body.slug).toBeTruthy();
    expect(body.status).toBe('unclaimed');
    expect(body.claimUrl).toContain('token=');
    claimToken = parseClaimToken(body.claimUrl as string);
    expect(claimToken.length).toBeGreaterThan(10);
  });

  test('adds an experience under the provisioned professional', async ({ request }) => {
    test.skip(!proId, 'No professional provisioned');
    const resp = await request.post(PARTNER.experiences(proId), {
      headers: bearer(partnerToken),
      data: {
        company: 'Acme Payments',
        role: 'Senior Backend Engineer',
        startDate: '2021-03-01',
        isCurrent: true,
        achievements: 'Cut p99 latency 40%.',
        techStack: 'Java, Spring Boot, PostgreSQL',
      },
    });
    expect(resp.ok(), `experience failed: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    experienceId = (await resp.json()).id as number;
    expect(experienceId).toBeGreaterThan(0);
  });

  test('adds a skill by name (find-or-create)', async ({ request }) => {
    test.skip(!proId, 'No professional provisioned');
    const resp = await request.post(PARTNER.skills(proId), {
      headers: bearer(partnerToken),
      data: { name: 'Kubernetes', proficiencyDepth: 4, yearsOfExperience: 3 },
    });
    expect(resp.ok(), `skill failed: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    const body = await resp.json();
    expect(body.id ?? body.skill?.id).toBeTruthy();
  });

  test('adds an education entry (startDate required)', async ({ request }) => {
    test.skip(!proId, 'No professional provisioned');
    const resp = await request.post(PARTNER.education(proId), {
      headers: bearer(partnerToken),
      data: {
        degree: 'BSc Computer Science',
        institution: 'Universidade de Sao Paulo',
        startDate: '2014-02-01',
        endDate: '2018-12-15',
      },
    });
    expect(resp.ok(), `education failed: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    expect((await resp.json()).id).toBeGreaterThan(0);
  });

  test('adds a certification', async ({ request }) => {
    test.skip(!proId, 'No professional provisioned');
    const resp = await request.post(PARTNER.certifications(proId), {
      headers: bearer(partnerToken),
      data: {
        name: 'CKA — Certified Kubernetes Administrator',
        issuingOrganization: 'CNCF',
        issueDate: '2023-06-01',
        credentialUrl: 'https://cncf.io/cka/ana',
      },
    });
    expect(resp.ok(), `certification failed: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    expect((await resp.json()).id).toBeGreaterThan(0);
  });

  test('adds a project under the experience', async ({ request }) => {
    test.skip(!experienceId, 'No experience created');
    const resp = await request.post(PARTNER.projects(proId, experienceId), {
      headers: bearer(partnerToken),
      data: {
        title: 'Ledger Rewrite',
        context: 'Replatformed the core ledger.',
        outcomes: 'Zero-downtime cutover.',
        techStack: ['Java', 'Kafka'],
      },
    });
    expect(resp.ok(), `project failed: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    projectId = (await resp.json()).id as number;
    expect(projectId).toBeGreaterThan(0);
  });

  test('adds a STAR story under the project (mentorship outcome)', async ({ request }) => {
    test.skip(!projectId, 'No project created');
    const resp = await request.post(PARTNER.stories(proId, projectId), {
      headers: bearer(partnerToken),
      data: {
        title: 'Landed the senior role',
        situation: 'Legacy ledger was fragile.',
        task: 'Lead a safe migration.',
        action: 'Designed dual-write + backfill.',
        result: 'Promoted to senior; zero incidents.',
      },
    });
    expect(resp.ok(), `story failed: ${resp.status()} ${await resp.text()}`).toBeTruthy();
    expect((await resp.json()).id).toBeGreaterThan(0);
  });

  test('unclaimed account cannot log in (401 before claim)', async ({ request }) => {
    test.skip(!proEmail, 'No professional provisioned');
    const resp = await request.post(API.auth.login, {
      data: { email: proEmail, password: CLAIM_PASSWORD },
    });
    expect(resp.ok()).toBeFalsy();
    expect(resp.status()).toBe(401);
  });

  test('claim happy path activates the account and logs in', async ({ request }) => {
    test.skip(!claimToken, 'No claim token');
    const claimResp = await request.post(PARTNER.claim, {
      data: { token: claimToken, password: CLAIM_PASSWORD, termsAccepted: true, locale: 'pt-BR' },
    });
    expect(claimResp.ok(), `claim failed: ${claimResp.status()} ${await claimResp.text()}`).toBeTruthy();
    const claim = await claimResp.json();
    expect(claim.email).toBe(proEmail);
    expect(claim.role).toBe('USER');
    expect(claim.token).toBeTruthy();

    // Post-claim login now succeeds.
    const loginResp = await request.post(API.auth.login, {
      data: { email: proEmail, password: CLAIM_PASSWORD },
    });
    expect(loginResp.ok(), `post-claim login failed: ${loginResp.status()}`).toBeTruthy();

    // GET /me with the claim JWT resolves to the same email.
    const meResp = await request.get(API.auth.me, {
      headers: bearer(claim.token as string),
    });
    expect(meResp.ok()).toBeTruthy();
    expect((await meResp.json()).email).toBe(proEmail);
  });

  test('claim token is one-time (reuse → 409)', async ({ request }) => {
    test.skip(!claimToken, 'No claim token');
    const resp = await request.post(PARTNER.claim, {
      data: { token: claimToken, password: CLAIM_PASSWORD, termsAccepted: true, locale: 'pt-BR' },
    });
    expect(resp.status()).toBe(409);
  });

  test('a second partner cannot populate the first partner\'s professional (404 isolation)', async ({
    request,
  }) => {
    test.skip(!proId || !adminToken, 'No professional or admin token');
    const other = await createOAuth2Client(
      request,
      adminToken,
      `e2e-other-partner-${Date.now()}`,
      [PARTNER.scope],
    );
    const otherTok = await getOAuth2Token(request, other.clientId, other.clientSecret, PARTNER.scope);
    const resp = await request.post(PARTNER.experiences(proId), {
      headers: bearer(otherTok.access_token),
      data: { company: 'Evil Co', role: 'Intruder', startDate: '2020-01-01' },
    });
    expect(resp.status(), `expected 404 ownership isolation, got ${resp.status()}`).toBe(404);
  });

  test('provisioning without a bearer token is rejected (401)', async ({ request }) => {
    const resp = await request.post(PARTNER.provision, {
      data: { email: uniqueEmail('e2e-partner-noauth'), fullName: 'No Auth' },
    });
    expect(resp.ok()).toBeFalsy();
    expect(resp.status()).toBe(401);
  });
});

/**
 * /claim page UI — light coverage. No provisioning; drives error/edge states.
 */
test.describe('Spec 041 — Claim page UI', () => {
  test('shows an error alert for an invalid token', async ({ page }) => {
    await page.goto(`${ROUTES.claim}?token=badtoken-does-not-exist`);
    await page.waitForLoadState('domcontentloaded');
    await page.getByTestId('claim-password').fill('ValidPass123!');
    await page.getByTestId('claim-terms-checkbox').check();
    await page.getByTestId('claim-submit').click();
    await expect(page.getByTestId('claim-error')).toBeVisible();
    await expect(page).toHaveURL(/\/interviewme-app\/claim/);
  });

  test('shows a no-token message when the token query param is absent', async ({ page }) => {
    await page.goto(ROUTES.claim);
    await page.waitForLoadState('domcontentloaded');
    await expect(page.getByTestId('claim-no-token')).toBeVisible();
  });
});
