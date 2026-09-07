import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for the OAuth audit / API client management surface.
 *
 * NOTE: as of v1.60.x there is no dedicated `/admin/oauth-audit` route in
 * the frontend. The closest equivalent is `/api-clients` (managed by
 * ApiClientsPage.tsx). That page surfaces:
 *  - the list of OAuth2 client_credentials clients in the current tenant
 *  - their scopes + status (Active / Revoked) + revoke button
 * Token-issuance / consent events have a backend audit log (`oauth2_event`)
 * but no frontend table. This POM therefore wraps `/api-clients` and
 * documents the trade-off so the test suite can pin the only audit-adjacent
 * surface that exists today.
 *
 * If/when an `/admin/oauth-audit` page ships, swap the goto() target and
 * extend the locators — the test contract will not need to change.
 */
export class AdminOauthAuditPage {
  readonly page: Page;
  readonly heading: Locator;
  readonly createClientButton: Locator;
  readonly clientRows: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: /API clients/i });
    this.createClientButton = page.getByTestId('create-api-client-button');
    this.clientRows = page.getByTestId('api-client-row');
  }

  async goto(): Promise<void> {
    await this.page.goto('api-clients');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectLoaded(): Promise<void> {
    await expect(this.heading).toBeVisible({ timeout: 10_000 });
    await expect(this.createClientButton).toBeVisible({ timeout: 10_000 });
  }

  async expectOnAuditUrl(): Promise<void> {
    await expect(this.page).toHaveURL(/\/interviewme-app\/api-clients/);
  }

  /**
   * Returns true if the listing renders any OAuth client rows. Used by the
   * data-conditional admin-audit test (table-renders check when no clients
   * have been provisioned in DEV yet).
   */
  async hasAnyClients(): Promise<boolean> {
    return (await this.clientRows.count()) > 0;
  }
}
