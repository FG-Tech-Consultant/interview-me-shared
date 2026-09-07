import { test, expect, type APIRequestContext, type Browser } from '@playwright/test';
import { VisitorChatWidget } from '@pages/VisitorChatWidget';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  uniqueEmail,
} from '@utils/helpers';

/**
 * Anonymous visitor flow on a public-job page.
 *
 * Covers:
 *  1. The JobFitChatWidget renders for an anonymous browser context
 *     (no auth state, fresh browser context).
 *  2. The visitor can type a question, send it, and the assistant replies
 *     with a non-empty message (LLM availability gates the assertion —
 *     we skip if the chat endpoint returns non-2xx, which is the existing
 *     pattern in public-chat.spec.ts).
 *  3. The visitor can click the "Leave my contact" CTA, fill the dialog,
 *     submit, and see the success feedback Alert mount inside the dialog.
 *
 * Auth model: this test is intentionally anonymous. We register a fresh
 * COMPANY_ADMIN purely to seed a public job posting in a brand-new tenant
 * (so we never collide with shared DEV state), then close that context
 * and open a clean anonymous browser context with `storageState: undefined`
 * to exercise the visitor flow.
 */

test.describe('Visitor chat flow on public job page', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(600_000); // LLM responses can be slow with claude-proxy

  let companySlug: string;
  let jobSlug: string;
  let jobTitle: string;
  let adminToken: string;
  let adminEmail: string;

  test.beforeAll(async ({ request }) => {
    // Seed a fresh tenant + active job so this suite does not depend on
    // pre-existing DEV data and never mutates Sigma's surface.
    const admin = await registerCompanyAdminViaAPI(request, 'visitor-chat-seed');
    if (!admin.token) test.skip(true, 'company-admin register failed — DEV may be down');
    adminToken = admin.token;
    adminEmail = admin.email;

    const job = await createJobPostingViaAPI(request, adminToken, {
      title: `Visitor Chat QA Job ${Date.now()}`,
    });
    if (!job?.slug) test.skip(true, 'job seed failed');
    jobTitle = job.title;
    jobSlug = job.slug;

    // /api/v1/company/profile exposes the slug we need for the canonical URL.
    const profileResp = await request.get('api/v1/company/profile', {
      headers: { Authorization: `Bearer ${adminToken}` },
    });
    if (!profileResp.ok()) test.skip(true, 'company profile lookup failed');
    const profile = await profileResp.json();
    companySlug = profile.slug as string;
  });

  test.afterAll(async ({ request }) => {
    // Best-effort revoke so we do not leave orphan tenants on DEV. The
    // helper soft-deletes via /api/v1/account; admin cleanup is enough.
    try {
      await request.delete('api/v1/account', {
        headers: { Authorization: `Bearer ${adminToken}` },
        data: { confirmation: 'DELETE MY ACCOUNT' },
      });
    } catch {
      // ignore
    }
  });

  test('anonymous visitor opens widget, sends a message, leaves contact', async ({ browser }) => {
    test.skip(!companySlug || !jobSlug, 'Job seed missing — skipping visitor flow');

    // Fresh anonymous browser context — no storage state, no JWT.
    const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
    const page = await context.newPage();
    const widget = new VisitorChatWidget(page);

    try {
      await page.goto(`jobs/${companySlug}/${jobSlug}`);
      await page.waitForLoadState('domcontentloaded');
      await expect(page).toHaveURL(new RegExp(`/interviewme-app/jobs/${companySlug}/${jobSlug}`));

      // Sanity: title renders.
      await expect(page.getByTestId('public-job-title')).toBeVisible({ timeout: 10_000 });

      // Step 1 — open the chat widget.
      await widget.open();
      await expect(widget.input).toBeVisible({ timeout: 5_000 });

      // Step 2 — send a free-form question. LLM may be unavailable on DEV;
      // we tolerate that by routing through the API and skipping the UI
      // assertion when the endpoint 5xx's.
      const probe = await page.request.post(`api/public/chat/${jobSlug}/messages`, {
        data: { message: 'Probe to check LLM availability for this run.' },
        timeout: 600_000,
      }).catch(() => null);
      if (!probe || !probe.ok()) {
        test.skip(true, 'public-chat endpoint unavailable; skipping send + leave-contact assertions');
        return;
      }

      await widget.sendMessage('What kind of profile are you looking for in this role?');
      // Expect at least one user + one assistant bubble rendered.
      await expect.poll(async () => widget.messageCount(), { timeout: 60_000 })
        .toBeGreaterThanOrEqual(2);

      // Step 3 — open the LeaveContactDialog and submit.
      await widget.openLeaveContact();
      await widget.submitLeaveContact({
        name: 'QA Visitor',
        email: uniqueEmail('visitor-leave-contact'),
        phone: '+55 11 91234-5678',
        linkedin: 'https://linkedin.com/in/qa-visitor',
        otherLinks: 'https://github.com/qa-visitor',
        notes: 'E2E visitor flow — leave-contact submission.',
        shareConversation: true,
      });

      // Step 4 — success Alert appears inside the dialog before the dialog auto-closes.
      await widget.expectFeedbackSuccess();
    } finally {
      await context.close();
    }
  });

  test('anonymous visitor sees default header (no agent name configured)', async ({ browser }) => {
    test.skip(!companySlug || !jobSlug, 'Job seed missing — skipping visitor flow');

    const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
    const page = await context.newPage();
    const widget = new VisitorChatWidget(page);

    try {
      await page.goto(`jobs/${companySlug}/${jobSlug}`);
      await page.waitForLoadState('domcontentloaded');
      await widget.open();

      // The seed tenant has no agentName set, so the default header testid
      // should mount. (Branding tests in job-fit-chat-widget-branding.spec.ts
      // exercise the named-header path against the Sigma seed.)
      await expect(widget.defaultHeader).toBeVisible({ timeout: 5_000 });
      await expect(widget.namedHeader).toHaveCount(0);
    } finally {
      await context.close();
    }
  });
});
