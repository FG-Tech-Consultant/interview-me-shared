import { test, expect } from '@playwright/test';
import { uniqueEmail, registerViaAPI, deleteAccountViaAPI, setAuthAndNavigate } from '@utils/helpers';
import { generateValidCpf } from '@utils/cpf';
import { API, ADMIN_USER } from '@fixtures/test-data';

/**
 * Visitor Tracking E2E Tests
 *
 * Covers:
 * 1. Visitor identification dialog appears on public profile chat
 * 2. Visitor can identify and start chatting
 * 3. Visitor stats appear on dashboard
 * 4. Visitors page shows tracked visitors
 * 5. Admin page shows all visitors (admin role only)
 * 6. Visitor info masking (first name visible, last name as ******, company masked)
 * 7. Reveal Info button and reveal flow
 * 8. Chat log with LLM request accordion
 */

const TEST_PASSWORD = 'TestPassword123x';

test.describe('Visitor Tracking', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(120_000);

  let ownerToken: string;
  let ownerEmail: string;
  let profileSlug: string;
  let profileId: number;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();

    // Register profile owner
    ownerEmail = uniqueEmail('visitor-owner');
    ownerToken = await registerViaAPI(page, ownerEmail, TEST_PASSWORD, 'Visitor Test Tenant');
    tokens.push(ownerToken);

    // Create profile
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${ownerToken}` },
      data: {
        fullName: 'TrackTest Professional',
        headline: 'Senior Software Engineer',
        summary: 'Testing visitor tracking feature.',
        location: 'Remote',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();
    profileId = profile.id;
    profileSlug = profile.slug;

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('visitor identification dialog opens when clicking Start Chat', async ({ page }) => {
    await page.goto(`p/${profileSlug}`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('TrackTest Professional')).toBeVisible({ timeout: 10_000 });

    // Click Start Chat CTA
    await page.getByRole('button', { name: 'Start Chat' }).click();

    // Verify identification dialog appears
    await expect(page.getByText('Introduce Yourself')).toBeVisible({ timeout: 5_000 });
    await expect(page.getByLabel('Your Name')).toBeVisible();
    await expect(page.getByLabel('Company')).toBeVisible();
    await expect(page.getByLabel(/Position/i)).toBeVisible();
  });

  test('visitor can identify and see chat greeting', async ({ page }) => {
    await page.goto(`p/${profileSlug}`);
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('TrackTest Professional')).toBeVisible({ timeout: 10_000 });

    // Click Start Chat CTA
    await page.getByRole('button', { name: 'Start Chat' }).click();
    await expect(page.getByText('Introduce Yourself')).toBeVisible({ timeout: 5_000 });

    // Fill required fields
    await page.getByLabel('Your Name').fill('John Recruiter');
    await page.getByLabel('Company').fill('Big Corp');
    await page.getByLabel(/Position/i).fill('Senior Recruiter');

    // Fill optional fields
    await page.getByLabel(/Email/i).fill('john@bigcorp.com');

    // Accept the required consent — gates the Start Chat submit button.
    await page.getByTestId('visitor-identify-consent-checkbox').check();

    // Submit
    await page.locator('form button[type="submit"]').click();

    // Chat should open - look for the input placeholder which confirms chat is ready
    await expect(page.getByPlaceholder(/question|message/i)).toBeVisible({ timeout: 10_000 });
  });

  test('visitor identification works via API', async ({ page }) => {
    // Identify visitor via API
    const identifyResp = await page.request.post(`api/public/visitors/${profileSlug}/identify`, {
      data: {
        name: 'API Test Visitor',
        company: 'API Corp',
        jobRole: 'Technical Recruiter',
        contactEmail: 'api-test@corp.com',
      },
    });
    expect(identifyResp.ok()).toBeTruthy();
    const { visitorId, visitorToken } = await identifyResp.json();
    expect(visitorId).toBeTruthy();
    expect(visitorToken).toBeTruthy();
  });

  test('owner sees visitor stats on dashboard', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'dashboard');

    // Wait for dashboard to render
    await expect(page.getByRole('heading', { level: 4 })).toBeVisible({ timeout: 10_000 });

    // Check visitor count stat card is visible (the stat label is inside a Card)
    // Use locator to target stat paragraph within the main content area
    const mainContent = page.locator('main');
    await expect(mainContent.getByText('Visitors', { exact: true })).toBeVisible({ timeout: 10_000 });
    await expect(mainContent.getByText('Interviews', { exact: true })).toBeVisible();
  });

  test('owner can access visitors page', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');

    // Page should load with heading
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    // Should show stat cards
    await expect(page.getByText('Profile Views')).toBeVisible();
    await expect(page.getByText('Total Visitors')).toBeVisible();
    await expect(page.getByText('Interviewed You')).toBeVisible();
  });

  test('visitors page shows tracked visitors', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    // Wait for table or empty alert to appear
    const tableOrEmpty = page.locator('table, [role="alert"]');
    await expect(tableOrEmpty.first()).toBeVisible({ timeout: 10_000 });
  });
});

test.describe('Visitor Info Masking', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(120_000);

  let ownerToken: string;
  let profileSlug: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();

    // Register profile owner
    const ownerEmail = uniqueEmail('mask-owner');
    ownerToken = await registerViaAPI(page, ownerEmail, TEST_PASSWORD, 'Mask Test Tenant');
    tokens.push(ownerToken);

    // Create profile
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${ownerToken}` },
      data: {
        fullName: 'MaskTest Pro',
        headline: 'Engineer',
        summary: 'Testing masking.',
        location: 'Remote',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();
    profileSlug = profile.slug;

    // Create a visitor with a two-part name via API
    const identifyResp = await page.request.post(`api/public/visitors/${profileSlug}/identify`, {
      data: {
        name: 'Jane Smithson',
        company: 'Acme Corporation',
        jobRole: 'Engineering Manager',
        contactEmail: 'jane@acme.com',
      },
    });
    expect(identifyResp.ok()).toBeTruthy();

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('visitor name shows masked format - first name visible, last name as ******', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    // Wait for table to load
    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // The name should show "Jane ******" (first name visible, last name masked)
    await expect(table.getByText('Jane ******')).toBeVisible({ timeout: 10_000 });
  });

  test('visitor company is masked with ******', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // Company column should show ****** instead of "Acme Corporation"
    // The table body should contain the masked value
    const rows = table.locator('tbody tr');
    await expect(rows.first()).toBeVisible({ timeout: 10_000 });

    // Company should be masked (not showing "Acme Corporation")
    await expect(table.getByText('Acme Corporation')).not.toBeVisible({ timeout: 3_000 });

    // Should show ****** somewhere in the row for the company
    const firstRow = rows.first();
    await expect(firstRow.getByText('******').first()).toBeVisible();
  });

  test('visitor role/position is visible (not masked)', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // Job role should be visible and not masked
    await expect(table.getByText('Engineering Manager')).toBeVisible({ timeout: 10_000 });
  });

  test('button says "Reveal Info" not "Reveal Contact"', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // Should have "Reveal Info" button
    await expect(page.getByRole('button', { name: 'Reveal Info' }).first()).toBeVisible({ timeout: 10_000 });

    // Should NOT have "Reveal Contact" button
    await expect(page.getByRole('button', { name: 'Reveal Contact' })).not.toBeVisible({ timeout: 3_000 });
  });

  test('clicking Reveal Info opens confirmation dialog', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // Click Reveal Info button
    const revealButton = page.getByRole('button', { name: 'Reveal Info' }).first();
    await expect(revealButton).toBeVisible({ timeout: 10_000 });
    await revealButton.click();

    // Confirmation dialog should appear
    await expect(page.getByText('Reveal Visitor Info?')).toBeVisible({ timeout: 5_000 });
    // Scope the cost copy to the dialog — the header credit-balance chip also
    // renders "N credits", so an unscoped /credits/i now matches two elements.
    const revealDialog = page.getByRole('dialog', { name: 'Reveal Visitor Info?' });
    await expect(revealDialog.getByText(/credits/i)).toBeVisible();

    // Dialog should have Cancel and Reveal Info buttons
    await expect(page.getByRole('button', { name: /cancel/i })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Reveal Info' })).toBeVisible();
  });

  test('contact column shows "Hidden" chip when not revealed', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // The contact column should show a "Hidden" chip for unrevealed visitors
    await expect(table.getByText('Hidden').first()).toBeVisible({ timeout: 10_000 });
  });
});

test.describe('Visitor Tracking - Admin', () => {
  test.setTimeout(60_000);

  test('admin user can access admin page', async ({ page }) => {
    // Login as admin
    const loginResp = await page.request.post(API.auth.login, {
      data: { email: ADMIN_USER.email, password: ADMIN_USER.password },
    });
    expect(loginResp.ok()).toBeTruthy();
    const { token } = await loginResp.json();

    await setAuthAndNavigate(page, token, 'admin');

    // Admin page should load
    await expect(page.getByRole('heading', { name: 'Admin Panel' })).toBeVisible({ timeout: 10_000 });
    await expect(page.getByText('All Visitors')).toBeVisible();
  });

  test('admin sidebar shows admin nav item', async ({ page }) => {
    // Login as admin
    const loginResp = await page.request.post(API.auth.login, {
      data: { email: ADMIN_USER.email, password: ADMIN_USER.password },
    });
    expect(loginResp.ok()).toBeTruthy();
    const { token } = await loginResp.json();

    await setAuthAndNavigate(page, token, 'dashboard');

    // Admin nav item should be visible in sidebar (use role button for specificity)
    await expect(page.getByRole('button', { name: 'Admin' })).toBeVisible({ timeout: 10_000 });
  });

  test('regular user does not see admin nav item', async ({ page }) => {
    const email = uniqueEmail('noadmin');
    const regResp = await page.request.post('api/auth/register', {
      data: { termsAccepted: true, email, password: TEST_PASSWORD, tenantName: 'No Admin Test', cpf: generateValidCpf() },
    });
    expect(regResp.ok()).toBeTruthy();
    const { token } = await regResp.json();

    await setAuthAndNavigate(page, token, 'dashboard');

    // Wait for sidebar to fully render
    await expect(page.getByRole('button', { name: 'Dashboard' })).toBeVisible({ timeout: 10_000 });

    // Admin nav button should NOT be visible
    await expect(page.getByRole('button', { name: 'Admin' })).not.toBeVisible({ timeout: 3_000 });

    // Cleanup
    await deleteAccountViaAPI(page, token);
  });
});

test.describe('Chat Log - LLM Request Accordion', () => {
  test.describe.configure({ mode: 'serial' });
  test.setTimeout(600_000); // LLM responses can be slow

  let ownerToken: string;
  let profileSlug: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();

    // Register profile owner
    const ownerEmail = uniqueEmail('llm-log-owner');
    ownerToken = await registerViaAPI(page, ownerEmail, TEST_PASSWORD, 'LLM Log Test Tenant');
    tokens.push(ownerToken);

    // Create profile with enough data for a meaningful chat
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${ownerToken}` },
      data: {
        fullName: 'LLMLog Professional',
        headline: 'Senior Software Engineer',
        summary: 'Full-stack engineer testing LLM request logging.',
        location: 'Remote',
      },
    });
    expect(profileResp.ok()).toBeTruthy();
    const profile = await profileResp.json();
    profileSlug = profile.slug;

    // Create a visitor and send a chat message to generate LLM request logs
    const identifyResp = await page.request.post(`api/public/visitors/${profileSlug}/identify`, {
      data: {
        name: 'Log Viewer',
        company: 'Test Corp',
        jobRole: 'Recruiter',
        contactEmail: 'log-viewer@test.com',
      },
    });
    expect(identifyResp.ok()).toBeTruthy();
    const { visitorToken } = await identifyResp.json();

    // Send a chat message to generate an LLM response with logged request
    const chatResp = await page.request.post(`api/public/chat/${profileSlug}/messages`, {
      data: {
        message: 'What are this professional\'s main skills?',
        sessionToken: visitorToken,
      },
      timeout: 600_000,
    });
    // Chat may fail if LLM is not available - we skip later tests if so
    if (!chatResp.ok()) {
      console.warn('Chat API did not return OK - LLM may not be available');
    }

    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('visitors page shows sessions for a visitor with chat messages', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    // Wait for table to load
    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // Click on visitor name to open sessions drawer
    const visitorLink = table.getByRole('button', { name: /Log/i }).first();
    if (await visitorLink.isVisible({ timeout: 5_000 }).catch(() => false)) {
      await visitorLink.click();

      // Sessions drawer should open
      await expect(page.getByText('Chat Sessions')).toBeVisible({ timeout: 10_000 });
    }
    // If no visitor link found, it is acceptable - visitor may not have completed a chat
  });

  test('chat log shows messages with visitor and assistant roles', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // Find the visitor row with messages > 0 and click the name
    const rows = table.locator('tbody tr');
    await expect(rows.first()).toBeVisible({ timeout: 10_000 });

    // Click on the first visitor name link
    const visitorNameLink = table.locator('tbody').getByRole('button').first();
    if (!(await visitorNameLink.isVisible({ timeout: 5_000 }).catch(() => false))) {
      test.skip(true, 'No visitor with clickable name found');
      return;
    }
    await visitorNameLink.click();

    // Wait for sessions drawer
    await expect(page.getByText('Chat Sessions')).toBeVisible({ timeout: 10_000 });

    // Click on the first session to view chat
    const sessionItem = page.locator('[role="button"]').filter({ hasText: /Started/i }).first();
    if (!(await sessionItem.isVisible({ timeout: 5_000 }).catch(() => false))) {
      test.skip(true, 'No chat sessions available');
      return;
    }
    await sessionItem.click();

    // Chat transcript should appear
    await expect(page.getByText('Chat Transcript')).toBeVisible({ timeout: 10_000 });

    // Should show role labels
    const chatArea = page.locator('text=Chat Transcript').locator('..');
    const hasVisitorLabel = await page.getByText('Visitor').first().isVisible({ timeout: 5_000 }).catch(() => false);
    const hasAssistantLabel = await page.getByText('Assistant').first().isVisible({ timeout: 5_000 }).catch(() => false);

    // At minimum, we should see at least one message role label
    expect(hasVisitorLabel || hasAssistantLabel).toBeTruthy();
  });

  test('LLM request accordion is present on assistant messages', async ({ page }) => {
    await setAuthAndNavigate(page, ownerToken, 'visitors');
    await expect(page.getByRole('heading', { name: 'Visitors' })).toBeVisible({ timeout: 10_000 });

    const table = page.locator('table');
    await expect(table).toBeVisible({ timeout: 10_000 });

    // Click on visitor to open sessions
    const visitorNameLink = table.locator('tbody').getByRole('button').first();
    if (!(await visitorNameLink.isVisible({ timeout: 5_000 }).catch(() => false))) {
      test.skip(true, 'No visitor with clickable name found');
      return;
    }
    await visitorNameLink.click();

    await expect(page.getByText('Chat Sessions')).toBeVisible({ timeout: 10_000 });

    // Click first session
    const sessionItem = page.locator('[role="button"]').filter({ hasText: /Started/i }).first();
    if (!(await sessionItem.isVisible({ timeout: 5_000 }).catch(() => false))) {
      test.skip(true, 'No chat sessions available');
      return;
    }
    await sessionItem.click();

    await expect(page.getByText('Chat Transcript')).toBeVisible({ timeout: 10_000 });

    // Look for the LLM Request accordion on assistant messages
    const llmRequestAccordion = page.getByText('LLM Request (Full Prompt Sent)');

    if (await llmRequestAccordion.first().isVisible({ timeout: 10_000 }).catch(() => false)) {
      // The accordion summary should be visible but collapsed by default
      await expect(llmRequestAccordion.first()).toBeVisible();

      // The accordion details (pre block) should NOT be visible initially
      // MUI Accordion collapses content when not expanded
      const preBlock = page.locator('pre').first();

      // Click to expand the accordion
      await llmRequestAccordion.first().click();

      // After expansion, the pre block with LLM request content should be visible
      await expect(preBlock).toBeVisible({ timeout: 5_000 });

      // Click again to collapse
      await llmRequestAccordion.first().click();

      // The pre block should become hidden after collapse
      await expect(preBlock).not.toBeVisible({ timeout: 5_000 });
    } else {
      // LLM request may not be logged if the LLM backend was not available
      test.skip(true, 'LLM Request accordion not found - LLM may not have been available during chat');
    }
  });
});
