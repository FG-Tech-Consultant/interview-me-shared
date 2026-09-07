import { type Locator, type Page, expect } from '@playwright/test';

export class ProfilePage {
  readonly page: Page;
  readonly pageHeading: Locator;

  // Tabs
  readonly profileInfoTab: Locator;
  readonly workExperienceTab: Locator;
  readonly educationTab: Locator;
  readonly publicProfileTab: Locator;

  // Profile Form fields
  readonly fullNameInput: Locator;
  readonly headlineInput: Locator;
  readonly summaryInput: Locator;
  readonly locationInput: Locator;
  readonly saveButton: Locator;
  readonly successMessage: Locator;

  // CPF read-only field — 2026-05-06 PM bug fix
  readonly cpfInput: Locator;
  readonly cpfStatusValid: Locator;
  readonly cpfStatusInvalid: Locator;
  readonly cpfStatusMissing: Locator;
  readonly cpfMissingWarning: Locator;
  readonly cpfCompleteLink: Locator;

  constructor(page: Page) {
    this.page = page;
    this.pageHeading = page.getByText('Career Profile Editor');

    this.profileInfoTab = page.getByRole('tab', { name: 'Profile Information' });
    this.workExperienceTab = page.getByRole('tab', { name: 'Work Experience' });
    this.educationTab = page.getByRole('tab', { name: 'Education' });
    this.publicProfileTab = page.getByRole('tab', { name: 'Public Profile' });

    this.fullNameInput = page.getByLabel('Full Name');
    this.headlineInput = page.getByLabel('Headline');
    this.summaryInput = page.getByLabel('Summary');
    this.locationInput = page.getByLabel('Location');
    this.saveButton = page.getByRole('button', { name: /Create Profile|Update Profile/ });
    this.successMessage = page.getByText('Profile saved successfully!');

    this.cpfInput = page.getByTestId('profile-cpf-input');
    this.cpfStatusValid = page.getByTestId('profile-cpf-status-valid');
    this.cpfStatusInvalid = page.getByTestId('profile-cpf-status-invalid');
    this.cpfStatusMissing = page.getByTestId('profile-cpf-status-missing');
    this.cpfMissingWarning = page.getByTestId('profile-cpf-missing-warning');
    this.cpfCompleteLink = page.getByTestId('profile-cpf-complete-link');
  }

  async goto() {
    await this.page.goto('profile');
  }

  async expectPageLoaded() {
    await expect(this.pageHeading).toBeVisible();
  }

  async expectTabsVisible() {
    await expect(this.profileInfoTab).toBeVisible();
    await expect(this.workExperienceTab).toBeVisible();
    await expect(this.educationTab).toBeVisible();
    await expect(this.publicProfileTab).toBeVisible();
  }

  async fillProfile(data: {
    fullName?: string;
    headline?: string;
    summary?: string;
    location?: string;
  }) {
    if (data.fullName) {
      await this.fullNameInput.clear();
      await this.fullNameInput.fill(data.fullName);
    }
    if (data.headline) {
      await this.headlineInput.clear();
      await this.headlineInput.fill(data.headline);
    }
    if (data.summary) {
      await this.summaryInput.clear();
      await this.summaryInput.fill(data.summary);
    }
    if (data.location) {
      await this.locationInput.clear();
      await this.locationInput.fill(data.location);
    }
  }

  async save() {
    await this.saveButton.click();
  }

  async expectSaveSuccess() {
    await expect(this.successMessage).toBeVisible({ timeout: 10_000 });
  }

  async switchToWorkExperience() {
    await this.workExperienceTab.click();
  }

  async switchToEducation() {
    await this.educationTab.click();
  }

  async switchToPublicProfile() {
    await this.publicProfileTab.click();
  }

  /**
   * Asserts the CPF field is rendered, readonly, and shows the valid
   * (green check) status. Used by the user-with-CPF profile path.
   */
  async expectCpfValidAndReadOnly(expectedFormatted: string) {
    await expect(this.cpfInput).toBeVisible();
    await expect(this.cpfInput).toHaveAttribute('readonly', '');
    await expect(this.cpfInput).toHaveValue(expectedFormatted);
    await expect(this.cpfStatusValid).toBeVisible();
  }

  /**
   * Asserts the CPF field is in the "missing" state — the warning
   * adornment is shown plus the inline link to /account/complete-profile.
   */
  async expectCpfMissing() {
    await expect(this.cpfStatusMissing).toBeVisible();
    await expect(this.cpfMissingWarning).toBeVisible();
    await expect(this.cpfCompleteLink).toBeVisible();
  }
}
