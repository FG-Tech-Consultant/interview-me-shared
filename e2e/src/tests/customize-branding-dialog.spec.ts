import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
} from '../utils/helpers';

/**
 * Wave 30.4 — Customize Branding dialog (full-screen form + 3 preview tabs).
 *
 * Replaces the W30.2 standalone-tab UX with an in-page MUI Dialog that
 * shows the branding form on the left and 3 live preview tabs (company /
 * job / chat) on the right. Save persists via the existing PUT
 * /api/v1/company/profile.
 */
test.describe('Wave 30.4 — Customize Branding dialog', () => {
  test('opens via the Personalizar Marca / Customize Branding button and shows 3 tabs', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w304-tabs');
    test.skip(!admin.token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    const openBtn = page.getByTestId('branding-customize-open-button');
    await expect(openBtn).toBeVisible();
    await openBtn.click();

    const dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();

    const tabs = dialog.getByTestId('customize-branding-tabs');
    await expect(tabs).toBeVisible();
    await expect(dialog.getByTestId('dialog-tab-company')).toBeVisible();
    await expect(dialog.getByTestId('dialog-tab-job')).toBeVisible();
    await expect(dialog.getByTestId('dialog-tab-chat')).toBeVisible();

    // Default tab = Company → mock visible
    await expect(dialog.locator('[data-testid="preview-section-company"]')).toBeVisible();

    // Switch to Job tab → company mock hidden, job mock visible
    await dialog.getByTestId('dialog-tab-job').click();
    const jobMock = dialog.locator('[data-testid="preview-section-job"]');
    await expect(jobMock).toBeVisible();

    // W30.5 (Issue C) — JobMock beef-up: title, apply button, description
    // heading with brand-accent border, mini JobFitCTA all visible.
    await expect(jobMock.getByTestId('preview-job-title')).toBeVisible();
    await expect(jobMock.getByTestId('preview-job-apply-button')).toBeVisible();
    await expect(jobMock.getByTestId('preview-job-section-description')).toBeVisible();
    await expect(jobMock.getByTestId('preview-job-fit-cta')).toBeVisible();
    await expect(jobMock.getByTestId('preview-job-fit-cta-button')).toBeVisible();

    // Fernando incremental — JobMock fidelity bump: 2 description paragraphs
    // + Required skills heading with 2 brand-bordered chips.
    await expect(jobMock.getByTestId('preview-job-section-skills')).toBeVisible();
    await expect(jobMock.getByTestId('preview-job-skill-1')).toBeVisible();
    await expect(jobMock.getByTestId('preview-job-skill-2')).toBeVisible();

    // Switch to Chat tab → chat mock visible
    await dialog.getByTestId('dialog-tab-chat').click();
    await expect(dialog.locator('[data-testid="preview-section-chat"]')).toBeVisible();
  });

  test('JobMock description heading carries brand-accent borderLeft when color is set', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w305-job-accent');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    await page.getByTestId('branding-customize-open-button').click();
    const dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();

    // Pick a brand color so the borderLeft accent renders deterministically.
    const hexField = dialog.getByTestId('dialog-brand-color-hex').locator('input');
    await hexField.fill('#0D47A1');
    await page.waitForTimeout(200);

    await dialog.getByTestId('dialog-tab-job').click();
    const heading = dialog.getByTestId('preview-job-section-description');
    await expect(heading).toBeVisible();

    const borderLeft = await heading.evaluate((el) => getComputedStyle(el).borderLeftColor);
    // #0D47A1 = rgb(13, 71, 161)
    expect(borderLeft).toContain('13, 71, 161');

    // Fernando incremental — required skill chips inherit brand-color border.
    const skill1 = dialog.getByTestId('preview-job-skill-1');
    await expect(skill1).toBeVisible();
    const skillBorder = await skill1.evaluate((el) => getComputedStyle(el).borderColor);
    expect(skillBorder).toContain('13, 71, 161');
  });

  test('editing brand color in dialog updates the preview pane live', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w304-live');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    await page.getByTestId('branding-customize-open-button').click();
    const dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();

    // Type a new brand color into the hex field — preview should reflect
    // it because BrandedThemeProvider wraps the preview pane.
    const hexField = dialog.getByTestId('dialog-brand-color-hex').locator('input');
    await hexField.fill('#0D47A1');
    await page.waitForTimeout(200); // small debounce for React paint

    // Company mock has a borderTop in brand color — verify rendered RGB.
    await dialog.getByTestId('dialog-tab-company').click();
    const companyCard = dialog.locator('[data-testid="preview-section-company"]');
    await expect(companyCard).toBeVisible();
    const borderTop = await companyCard.evaluate((el) => getComputedStyle(el).borderTopColor);
    // #0D47A1 = rgb(13, 71, 161)
    expect(borderTop).toContain('13, 71, 161');
  });

  test('Issue D — low-contrast brand color is rejected without override checkbox', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'issue-d-reject');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    await page.getByTestId('branding-customize-open-button').click();
    const dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();

    // Sage-blue 2.99:1 (below WCAG AA 4.5)
    const hexField = dialog.getByTestId('dialog-brand-color-hex').locator('input');
    await hexField.fill('#6C9DA7');

    // Override checkbox visible but unchecked → Save disabled
    await expect(dialog.getByTestId('dialog-brand-color-override-checkbox')).toBeVisible();
    await expect(dialog.getByTestId('dialog-save')).toBeDisabled();
  });

  test('Issue D — saves low-contrast color when override checkbox is checked, badge persists on reload', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'issue-d-override');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    await page.getByTestId('branding-customize-open-button').click();
    const dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();

    const hexField = dialog.getByTestId('dialog-brand-color-hex').locator('input');
    await hexField.fill('#6C9DA7');

    // Tick the override
    const checkbox = dialog
      .getByTestId('dialog-brand-color-override-checkbox')
      .locator('input[type="checkbox"]');
    await checkbox.check();
    await expect(checkbox).toBeChecked();

    // Save should now be enabled
    const saveBtn = dialog.getByTestId('dialog-save');
    await expect(saveBtn).toBeEnabled();
    await saveBtn.click();

    // Dialog closes on success
    await expect(dialog).toBeHidden();

    // Reload — persistent low-contrast badge should appear next to the
    // brand-color field on the inline page section.
    await page.reload();
    await page.waitForLoadState('domcontentloaded');
    await expect(
      page.getByTestId('company-brand-color-low-contrast-badge')
    ).toBeVisible();
  });

  test('Reset to default clears all branding fields after confirmation', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w304-reset');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    // Open dialog → set a brand color → Save (so we have something to reset).
    await page.getByTestId('branding-customize-open-button').click();
    let dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();

    const hexField = dialog.getByTestId('dialog-brand-color-hex').locator('input');
    await hexField.fill('#0D47A1');
    await expect(hexField).toHaveValue('#0D47A1');

    const saveBtn = dialog.getByTestId('dialog-save');
    await expect(saveBtn).toBeEnabled();
    await saveBtn.click();
    await expect(dialog).toBeHidden();

    // Reopen → confirm color persisted.
    await page.getByTestId('branding-customize-open-button').click();
    dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();
    const persistedHex = await dialog
      .getByTestId('dialog-brand-color-hex')
      .locator('input')
      .inputValue();
    expect(persistedHex.toUpperCase()).toBe('#0D47A1');

    // Click Reset to default → confirmation dialog appears.
    const resetBtn = dialog.getByTestId('dialog-reset-default');
    await expect(resetBtn).toBeVisible();
    await resetBtn.click();

    const confirmBtn = page.getByTestId('dialog-reset-confirm');
    await expect(confirmBtn).toBeVisible();
    await confirmBtn.click();

    // Dialog closes after the reset save completes.
    await expect(dialog).toBeHidden();

    // Reopen — every branding field should be cleared back to default.
    await page.getByTestId('branding-customize-open-button').click();
    const reopened = page.getByTestId('customize-branding-dialog');
    await expect(reopened).toBeVisible();

    const reopenedHex = await reopened
      .getByTestId('dialog-brand-color-hex')
      .locator('input')
      .inputValue();
    expect(reopenedHex).toBe('');

    const reopenedTagline = await reopened
      .getByTestId('dialog-tagline')
      .locator('input')
      .inputValue();
    expect(reopenedTagline).toBe('');

    const reopenedAgentName = await reopened
      .getByTestId('dialog-agent-name')
      .locator('input')
      .inputValue();
    expect(reopenedAgentName).toBe('');

    const reopenedLogoUrl = await reopened
      .getByTestId('dialog-logo-url')
      .locator('input')
      .inputValue();
    expect(reopenedLogoUrl).toBe('');

    const reopenedHeroUrl = await reopened
      .getByTestId('dialog-hero-image-url')
      .locator('input')
      .inputValue();
    expect(reopenedHeroUrl).toBe('');
  });

  test('cancel discards local edits without persisting', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'w304-cancel');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');

    await page.getByTestId('branding-customize-open-button').click();
    const dialog = page.getByTestId('customize-branding-dialog');
    await expect(dialog).toBeVisible();

    const taglineField = dialog.getByTestId('dialog-tagline').locator('input');
    await taglineField.fill('Throwaway tagline never saved');

    await dialog.getByTestId('dialog-cancel').click();
    await expect(dialog).toBeHidden();

    // Re-open — the dialog should re-seed from server state, NOT keep the
    // throwaway tagline.
    await page.getByTestId('branding-customize-open-button').click();
    const reopened = page.getByTestId('customize-branding-dialog');
    await expect(reopened).toBeVisible();
    const reopenedTagline = await reopened
      .getByTestId('dialog-tagline')
      .locator('input')
      .inputValue();
    expect(reopenedTagline).not.toBe('Throwaway tagline never saved');
  });
});
