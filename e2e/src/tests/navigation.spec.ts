import { test, expect } from '@playwright/test';

test.describe('Sidebar Navigation', () => {
  test.beforeEach(async ({ page }) => {
    await page.goto('dashboard');
    await page.waitForLoadState('networkidle');
  });

  const navItems = [
    { name: 'Dashboard', path: '/interviewme-app/dashboard' },
    { name: 'Profile', path: '/interviewme-app/profile' },
    { name: 'Skills', path: '/interviewme-app/skills' },
    { name: 'Exports', path: '/interviewme-app/exports' },
    { name: 'LinkedIn Analyzer', path: '/interviewme-app/linkedin-analyzer' },
    { name: 'Billing', path: '/interviewme-app/billing' },
  ];

  for (const item of navItems) {
    test(`navigates to ${item.name} via sidebar`, async ({ page }) => {
      // MUI sidebar items are typically ListItemButton with text, not <a> links
      const sidebarItem = page.locator(`text="${item.name}"`).first();
      await sidebarItem.click();
      await page.waitForLoadState('networkidle');

      await expect(page).toHaveURL(new RegExp(item.path.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')));
    });
  }

  test('browser back button works between pages', async ({ page }) => {
    // Navigate to Profile
    await page.locator('text="Profile"').first().click();
    await page.waitForLoadState('networkidle');
    await expect(page).toHaveURL(/\/interviewme-app\/profile/);

    // Navigate to Skills
    await page.locator('text="Skills"').first().click();
    await page.waitForLoadState('networkidle');
    await expect(page).toHaveURL(/\/interviewme-app\/skills/);

    // Go back to Profile
    await page.goBack();
    await expect(page).toHaveURL(/\/interviewme-app\/profile/);

    // Go back to Dashboard
    await page.goBack();
    await expect(page).toHaveURL(/\/interviewme-app\/dashboard/);
  });

  test('each page loads without critical JS errors', async ({ page }) => {
    const errors: string[] = [];
    page.on('pageerror', (error) => {
      errors.push(error.message);
    });

    const pages = [
      { path: 'dashboard', check: /Welcome back/ },
      { path: 'profile', check: /Career Profile Editor/ },
      { path: 'skills', check: /Skills|Create a profile/ },
      { path: 'exports', check: /Export/ },
      { path: 'billing', check: /Billing|Failed to load/ },
    ];

    for (const p of pages) {
      await page.goto(p.path);
      await page.waitForLoadState('networkidle');
      await expect(page.getByText(p.check).first()).toBeVisible();
    }

    // Filter out known non-critical errors
    const criticalErrors = errors.filter(
      (e) => !e.includes('favicon') && !e.includes('ResizeObserver') && !e.includes('chunk')
    );
    expect(criticalErrors).toHaveLength(0);
  });
});
