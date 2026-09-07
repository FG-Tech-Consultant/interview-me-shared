import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for /admin/jobs/:id/edit (JobPostingFormPage).
 *
 * 2026-05-06 PM feedback Issue B — exposes the hiring-manager picker plus
 * the inline-create dialog (QuickHiringManagerDialog) that opens from the
 * "+ Add hiring manager" option in the dropdown / empty-state.
 *
 * Subpath rule (project constitution): every `goto()` uses a relative
 * path; URL assertions match `/\/interviewme-app\/admin\/jobs/`.
 *
 * Mirrors the data-testid attributes set by `pages/JobPostingFormPage.tsx`
 * + `components/job-form/QuickHiringManagerDialog.tsx` in the frontend.
 */
export class JobPostingFormPage {
  readonly page: Page;

  // HM picker
  readonly hmPickerInput: Locator;
  readonly hmInlineAddOption: Locator;
  readonly hmEmptyHint: Locator;
  readonly hmEmptyAddCta: Locator;

  // Quick-add dialog
  readonly quickHmDialog: Locator;
  readonly quickHmName: Locator;
  readonly quickHmRole: Locator;
  readonly quickHmEmail: Locator;
  readonly quickHmCancel: Locator;
  readonly quickHmSave: Locator;
  readonly quickHmError: Locator;

  constructor(page: Page) {
    this.page = page;
    this.hmPickerInput = page.getByTestId('job-hm-picker');
    this.hmInlineAddOption = page.getByTestId('job-hm-inline-add');
    this.hmEmptyHint = page.getByTestId('job-hm-empty-hint');
    this.hmEmptyAddCta = page.getByTestId('job-hm-empty-add');

    this.quickHmDialog = page.getByTestId('quick-hm-dialog');
    this.quickHmName = page.getByTestId('quick-hm-name');
    this.quickHmRole = page.getByTestId('quick-hm-role');
    this.quickHmEmail = page.getByTestId('quick-hm-email');
    this.quickHmCancel = page.getByTestId('quick-hm-cancel');
    this.quickHmSave = page.getByTestId('quick-hm-save');
    this.quickHmError = page.getByTestId('quick-hm-error');
  }

  async gotoEdit(jobId: number | string): Promise<void> {
    await this.page.goto(`admin/jobs/${jobId}/edit`);
    await this.page.waitForLoadState('domcontentloaded');
  }

  async openHmPicker(): Promise<void> {
    await this.hmPickerInput.click();
  }

  async typeInHmPicker(text: string): Promise<void> {
    await this.hmPickerInput.fill(text);
  }

  async clickInlineAdd(): Promise<void> {
    await this.hmInlineAddOption.click();
  }

  async fillQuickHm(data: {
    name: string;
    role?: string;
    email?: string;
  }): Promise<void> {
    await this.quickHmName.fill(data.name);
    if (data.role != null) await this.quickHmRole.fill(data.role);
    if (data.email != null) await this.quickHmEmail.fill(data.email);
  }

  async submitQuickHm(): Promise<void> {
    await this.quickHmSave.click();
  }

  async expectDialogOpen(): Promise<void> {
    await expect(this.quickHmDialog).toBeVisible();
  }

  async expectDialogClosed(): Promise<void> {
    await expect(this.quickHmDialog).toHaveCount(0);
  }

  async expectPickerValue(name: string): Promise<void> {
    // The MUI Autocomplete renders the selected option's label inside the
    // input element — assert by reading the input value attribute.
    await expect(this.hmPickerInput).toHaveValue(name);
  }
}
