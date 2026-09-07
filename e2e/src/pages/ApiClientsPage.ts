import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for /api-clients — OAuth2 API client management UI.
 * data-testid coverage from frontend/src/pages/ApiClientsPage.tsx:
 *   create-api-client-button, api-client-name-input, scope-<scope>,
 *   confirm-create-api-client-button, client-secret-alert,
 *   copy-client-secret-button, api-client-row, revoke-api-client-button.
 */
export class ApiClientsPage {
  readonly page: Page;
  readonly title: Locator;
  readonly createButton: Locator;
  readonly nameInput: Locator;
  readonly confirmCreateButton: Locator;
  readonly secretAlert: Locator;
  readonly copySecretButton: Locator;
  readonly clientRows: Locator;

  constructor(page: Page) {
    this.page = page;
    this.title = page.getByRole('heading', { name: 'API clients' });
    this.createButton = page.getByTestId('create-api-client-button');
    this.nameInput = page.getByTestId('api-client-name-input');
    this.confirmCreateButton = page.getByTestId('confirm-create-api-client-button');
    this.secretAlert = page.getByTestId('client-secret-alert');
    this.copySecretButton = page.getByTestId('copy-client-secret-button');
    this.clientRows = page.getByTestId('api-client-row');
  }

  async goto(): Promise<void> {
    await this.page.goto('api-clients');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectLoaded(): Promise<void> {
    await expect(this.title).toBeVisible();
    await expect(this.createButton).toBeVisible();
  }

  /** Open the create dialog. */
  async openCreateDialog(): Promise<void> {
    await this.createButton.click();
    await expect(this.nameInput).toBeVisible();
  }

  /** Toggle the checkbox for a given scope. Use the visible scope literal. */
  async toggleScope(scope: string): Promise<void> {
    await this.page.getByTestId(`scope-${scope}`).click();
  }

  /** Returns whether the scope checkbox is rendered (visible). */
  async isScopeAvailable(scope: string): Promise<boolean> {
    return this.page.getByTestId(`scope-${scope}`).isVisible().catch(() => false);
  }

  /**
   * Create a new client. Caller must have the dialog open and have selected scopes.
   * Default render checks `profile:read`; pass scopes to add/remove explicitly.
   */
  async fillNameAndSubmit(name: string): Promise<void> {
    await this.nameInput.fill(name);
    await this.confirmCreateButton.click();
  }

  /** Read the client_secret value out of the alert (rendered inside <code>). */
  async readSecretFromAlert(): Promise<string> {
    await expect(this.secretAlert).toBeVisible();
    const code = this.secretAlert.locator('code');
    const text = await code.innerText();
    return text.trim();
  }

  /** Reload the page and confirm the secret alert is gone. */
  async expectSecretNotShownAfterReload(): Promise<void> {
    await this.page.reload();
    await this.page.waitForLoadState('domcontentloaded');
    await expect(this.secretAlert).toHaveCount(0);
  }

  /** Returns rows that contain the given text (e.g. client name). */
  rowByName(name: string): Locator {
    return this.clientRows.filter({ hasText: name });
  }

  async expectClientStatus(name: string, status: 'Active' | 'Revoked'): Promise<void> {
    await expect(this.rowByName(name).getByText(status)).toBeVisible();
  }

  async revokeClient(name: string): Promise<void> {
    const row = this.rowByName(name);
    await row.getByTestId('revoke-api-client-button').click();
  }
}
