import { type Locator, type Page, expect } from '@playwright/test';

export class SkillsPage {
  readonly page: Page;
  readonly heading: Locator;
  readonly addSkillButton: Locator;
  readonly addFirstSkillButton: Locator;
  readonly emptyStateHeading: Locator;
  readonly emptyStateSubtext: Locator;
  readonly successMessage: Locator;

  // Skill Form Dialog
  readonly skillFormDialog: Locator;
  readonly yearsOfExperienceInput: Locator;
  readonly lastUsedInput: Locator;
  readonly cancelButton: Locator;
  readonly addSkillSubmitButton: Locator;
  readonly saveChangesButton: Locator;

  // Tag Autocomplete (PM feedback 2026-05-06 #3)
  readonly tagsAutocomplete: Locator;
  readonly tagsInput: Locator;
  readonly onlyMySkillsToggle: Locator;

  // Delete Dialog
  readonly removeSkillDialog: Locator;
  readonly removeButton: Locator;

  constructor(page: Page) {
    this.page = page;
    this.heading = page.getByRole('heading', { name: 'Skills' });
    this.addSkillButton = page.getByRole('button', { name: 'Add Skill' });
    this.addFirstSkillButton = page.getByRole('button', { name: 'Add Your First Skill' });
    this.emptyStateHeading = page.getByText('No skills added yet');
    this.emptyStateSubtext = page.getByText('Add your first skill to showcase your expertise.');
    this.successMessage = page.locator('.MuiSnackbar-root, [role="alert"]');

    this.skillFormDialog = page.getByRole('dialog');
    this.yearsOfExperienceInput = page.getByLabel('Years of Experience');
    this.lastUsedInput = page.getByLabel('Last Used');
    this.cancelButton = page.getByRole('button', { name: 'Cancel' });
    this.addSkillSubmitButton = page.getByRole('button', { name: 'Add Skill' }).last();
    this.saveChangesButton = page.getByRole('button', { name: 'Save Changes' });

    this.removeSkillDialog = page.getByText('Remove Skill');
    this.removeButton = page.getByRole('button', { name: 'Remove' });

    this.tagsAutocomplete = page.getByTestId('skill-tags-autocomplete');
    this.tagsInput = page.getByTestId('skill-tags-input');
    this.onlyMySkillsToggle = page.getByTestId('skill-tags-only-mine-toggle');
  }

  /**
   * Open the tag Autocomplete options dropdown by focusing its input.
   * Returns the locator for the option list.
   */
  async openTagsDropdown(): Promise<Locator> {
    await this.tagsInput.click();
    return this.page.locator('[role="listbox"]').last();
  }

  async goto() {
    await this.page.goto('skills');
  }

  async expectLoaded() {
    await expect(this.heading).toBeVisible();
  }

  async expectEmptyState() {
    await expect(this.emptyStateHeading).toBeVisible();
  }
}
