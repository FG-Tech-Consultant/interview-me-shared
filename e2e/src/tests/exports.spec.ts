import { test, expect } from '@playwright/test';

test.describe('Exports Page', () => {
  test.beforeEach(async ({ page }) => {
    await page.goto('exports');
    await page.waitForLoadState('networkidle');
  });

  test('exports page loads', async ({ page }) => {
    const exportsText = page.getByText(/Exports|Export/i).first();
    await expect(exportsText).toBeVisible();
  });

  test('new resume export button is visible', async ({ page }) => {
    const newExportBtn = page.getByRole('button', { name: /New Resume Export/i });
    await expect(newExportBtn).toBeVisible();
  });

  test('export history section is visible', async ({ page }) => {
    const history = page.getByText(/Export History/i);
    await expect(history).toBeVisible();
  });

  test('clicking new resume export opens dialog', async ({ page }) => {
    const newExportBtn = page.getByRole('button', { name: /New Resume Export/i });
    await newExportBtn.click();

    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText('New Resume Export').first()).toBeVisible();
  });

  test('export dialog has form fields', async ({ page }) => {
    const newExportBtn = page.getByRole('button', { name: /New Resume Export/i });
    await newExportBtn.click();

    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();

    // Template dropdown (MUI Select renders a label + an inner span - use first())
    await expect(dialog.getByText('Template').first()).toBeVisible();
    // Target Role field
    await expect(dialog.getByText(/Target Role/i).first()).toBeVisible();
    // Location field
    await expect(dialog.getByText('Location').first()).toBeVisible();
    // Seniority Level
    await expect(dialog.getByText('Seniority Level').first()).toBeVisible();
    // Language
    await expect(dialog.getByText('Language').first()).toBeVisible();
    // Cancel and Next buttons
    await expect(dialog.getByRole('button', { name: /Cancel/i })).toBeVisible();
    await expect(dialog.getByRole('button', { name: /Next/i })).toBeVisible();
  });

  test('cancel closes the export dialog', async ({ page }) => {
    const newExportBtn = page.getByRole('button', { name: /New Resume Export/i });
    await newExportBtn.click();

    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();

    await dialog.getByRole('button', { name: /Cancel/i }).click();
    await expect(dialog).not.toBeVisible();
  });
});
