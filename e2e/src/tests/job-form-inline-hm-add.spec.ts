import { test, expect } from '@playwright/test';
import { JobPostingFormPage } from '../pages';
import {
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
} from '../utils/helpers';

/**
 * 2026-05-06 PM feedback Issue B — Hiring Manager picker inline-create CTA.
 *
 * Asserts the inline-add UX on the JobPostingFormPage hiring-manager
 * Autocomplete:
 *   - Empty state ("no HMs registered") surfaces an "+ Add now" CTA.
 *   - Clicking the inline option opens the QuickHiringManagerDialog.
 *   - Saving with only `name` filled in creates the HM and auto-selects it
 *     on the picker.
 *   - The picker dropdown refetches and now shows the new HM.
 *
 * Uses a fresh COMPANY_ADMIN tenant so the HM list starts empty.
 */

async function createJob(
  request: import('@playwright/test').APIRequestContext,
  jwt: string
): Promise<{ id: number; slug: string }> {
  const res = await request.post('api/v1/jobs', {
    headers: { Authorization: `Bearer ${jwt}` },
    data: {
      title: 'Senior Backend Engineer',
      description: 'Build resilient services for a fast-moving team.',
      experienceLevel: 'Senior',
      workModel: 'Remote',
    },
  });
  expect(res.ok(), `job create failed: ${res.status()} ${await res.text()}`).toBeTruthy();
  const body = await res.json();
  return { id: body.id, slug: body.slug };
}

test.describe('PM-feedback Issue B — Inline Hiring Manager add', () => {
  test('empty list shows add CTA → dialog opens → save auto-selects new HM', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'inline-hm');
    const job = await createJob(request, admin.token);

    await setAuthAndNavigate(page, admin.token, `admin/jobs/${job.id}/edit`);

    const form = new JobPostingFormPage(page);

    // Open the picker — list is empty for a fresh tenant. The "+ Add"
    // sentinel option should always be present, even with zero HMs.
    await form.openHmPicker();
    await expect(form.hmInlineAddOption).toBeVisible();

    // Click the inline-add option.
    await form.clickInlineAdd();
    await form.expectDialogOpen();

    // Save with only `name` filled.
    const hmName = `Quick HM ${Date.now()}`;
    await form.fillQuickHm({ name: hmName });
    await form.submitQuickHm();

    // Dialog closes after successful create.
    await form.expectDialogClosed();

    // Picker now shows the new HM as selected.
    await form.expectPickerValue(hmName);

    // Reopen the picker — the new HM is now in the dropdown options.
    await form.openHmPicker();
    await expect(page.getByRole('option', { name: new RegExp(hmName) })).toBeVisible();
  });

  test('typed text that does not match any option surfaces "+ Add: <typed>"', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'inline-typed');
    const job = await createJob(request, admin.token);

    await setAuthAndNavigate(page, admin.token, `admin/jobs/${job.id}/edit`);

    const form = new JobPostingFormPage(page);
    await form.openHmPicker();
    await form.typeInHmPicker('Marina Costa');

    // Inline-add option with the typed text appears.
    await expect(form.hmInlineAddOption).toBeVisible();
    await expect(form.hmInlineAddOption).toContainText('Marina Costa');

    await form.clickInlineAdd();
    await form.expectDialogOpen();

    // Name is prefilled with the typed text.
    await expect(form.quickHmName).toHaveValue('Marina Costa');
  });
});
