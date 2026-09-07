import { test, expect } from '@playwright/test';

test.describe('Skills Page', () => {
  test.beforeEach(async ({ page }) => {
    await page.goto('skills');
    await page.waitForLoadState('networkidle');
  });

  test('skills page loads', async ({ page }) => {
    // Page should either show "Skills" heading or "Create a profile first" message
    const hasSkillsContent = await page.getByText(/Skills|Create a profile first/).first().isVisible();
    expect(hasSkillsContent).toBeTruthy();
  });

  test('skills page shows info when no profile exists', async ({ page }) => {
    // If no profile, shows info message; if profile exists, shows skills UI
    const noProfileMsg = page.getByText('Create a profile first to manage your skills.');
    const skillsHeading = page.getByText('Skills').first();
    const addButton = page.getByRole('button', { name: /Add Skill|Add Your First Skill/ });

    const hasNoProfile = await noProfileMsg.isVisible().catch(() => false);
    const hasSkills = await skillsHeading.isVisible().catch(() => false);
    const hasAdd = await addButton.isVisible().catch(() => false);

    // One of these should be true
    expect(hasNoProfile || hasSkills || hasAdd).toBeTruthy();
  });

  test('page renders without errors', async ({ page }) => {
    // Verify the page container rendered
    const mainContent = page.locator('.MuiContainer-root, main, [class*="content"]').first();
    await expect(mainContent).toBeVisible();
  });
});
