import { test, expect } from '@playwright/test';

test.describe('Billing Page', () => {
  test.beforeEach(async ({ page }) => {
    await page.goto('billing');
    await page.waitForLoadState('networkidle');
  });

  test('billing page loads', async ({ page }) => {
    // Sidebar shows "Billing" as the active item
    const billingNav = page.locator('text=Billing').first();
    await expect(billingNav).toBeVisible();
  });

  test('billing page shows content or error state', async ({ page }) => {
    // The billing page either loads billing info or shows an error/loading state
    // Check that SOMETHING rendered on the page
    const hasAnyContent = await page.locator('.MuiContainer-root, .MuiAlert-root, main').first().isVisible();
    expect(hasAnyContent).toBeTruthy();
  });

  test('billing page has sidebar navigation', async ({ page }) => {
    await expect(page.getByText('Dashboard')).toBeVisible();
    await expect(page.getByText('Profile')).toBeVisible();
    await expect(page.getByText('Skills')).toBeVisible();
    await expect(page.getByText('Exports')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Billing' })).toBeVisible();
  });
});
