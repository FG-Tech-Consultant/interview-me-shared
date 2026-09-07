import { type Locator, type Page, expect } from '@playwright/test';

export class SettingsPage {
  readonly page: Page;

  // Tabs
  readonly accountTab: Locator;
  readonly preferencesTab: Locator;

  // Account info
  readonly accountTitle: Locator;
  readonly emailField: Locator;
  readonly memberSinceField: Locator;

  // Logout
  readonly logoutButton: Locator;

  // Danger Zone
  readonly dangerZoneTitle: Locator;
  readonly deleteAccountButton: Locator;

  // Delete dialog
  readonly deleteDialogTitle: Locator;
  readonly confirmationInput: Locator;
  readonly confirmDeleteButton: Locator;
  readonly cancelDeleteButton: Locator;

  // Preferences
  readonly languageSelect: Locator;

  constructor(page: Page) {
    this.page = page;

    this.accountTab = page.getByRole('tab', { name: /Account|Conta/ });
    this.preferencesTab = page.getByRole('tab', { name: /Preferences|Preferencias/ });

    this.accountTitle = page.getByText(/Account Information|Informacoes da Conta/);
    this.emailField = page.getByText('e2e-').first();
    this.memberSinceField = page.getByText(/Member since|Membro desde/);

    this.logoutButton = page.getByRole('button', { name: /Log Out|Sair/ });

    this.dangerZoneTitle = page.getByText(/Danger Zone|Zona de Perigo/);
    this.deleteAccountButton = page.getByRole('button', { name: /Delete Account|Excluir Conta/ });

    this.deleteDialogTitle = page.getByText(/Delete Account Permanently|Excluir Conta Permanentemente/);
    this.confirmationInput = page.getByPlaceholder('DELETE MY ACCOUNT');
    this.confirmDeleteButton = page.getByRole('button', { name: /Delete My Account Forever|Excluir Minha Conta Permanentemente/ });
    this.cancelDeleteButton = page.getByRole('button', { name: /Cancel|Cancelar/ });

    this.languageSelect = page.locator('.MuiSelect-select');
  }

  async goto() {
    await this.page.goto('settings');
  }

  async expectLoaded() {
    await expect(this.accountTab).toBeVisible();
    await expect(this.preferencesTab).toBeVisible();
  }

  async expectAccountInfoVisible() {
    await expect(this.accountTitle).toBeVisible();
    await expect(this.memberSinceField).toBeVisible();
  }

  async expectDangerZoneVisible() {
    await expect(this.dangerZoneTitle).toBeVisible();
    await expect(this.deleteAccountButton).toBeVisible();
  }

  async switchToPreferences() {
    await this.preferencesTab.click();
  }

  async switchToAccount() {
    await this.accountTab.click();
  }

  async openDeleteDialog() {
    await this.deleteAccountButton.click();
    await expect(this.deleteDialogTitle).toBeVisible();
  }

  async cancelDeleteDialog() {
    await this.cancelDeleteButton.click();
  }
}
