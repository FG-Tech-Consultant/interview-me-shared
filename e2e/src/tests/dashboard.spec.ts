import { test, expect } from '@playwright/test';
import { DashboardPage } from '../pages/DashboardPage';

test.describe('Dashboard', () => {
  let dashboard: DashboardPage;

  test.beforeEach(async ({ page }) => {
    dashboard = new DashboardPage(page);
    await dashboard.goto();
    await page.waitForLoadState('networkidle');
  });

  test('dashboard loads with welcome heading', async () => {
    await dashboard.expectLoaded();
  });

  test('stats cards are visible', async () => {
    await dashboard.expectStatsCardsVisible();
  });

  test('public profile card is visible', async () => {
    await expect(dashboard.publicProfileCard).toBeVisible();
  });

  test('quick actions grid shows all actions', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await page.waitForTimeout(500);
    await expect(dashboard.quickActionsHeading).toBeVisible();
    await expect(dashboard.editProfileAction).toBeVisible();
    await expect(dashboard.manageSkillsAction).toBeVisible();
    await expect(dashboard.exportResumeAction).toBeVisible();
  });

  test('quick action navigation - Edit Profile', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await page.waitForTimeout(500);
    await dashboard.editProfileAction.click();
    await expect(page).toHaveURL(/\/interviewme-app\/profile/);
  });

  test('quick action navigation - Manage Skills', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await page.waitForTimeout(500);
    await dashboard.manageSkillsAction.click();
    await expect(page).toHaveURL(/\/interviewme-app\/skills/);
  });

  test('quick action navigation - Export Resume', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await page.waitForTimeout(500);
    await dashboard.exportResumeAction.click();
    await expect(page).toHaveURL(/\/interviewme-app\/exports/);
  });

  test('quick action navigation - LinkedIn Analyzer', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await page.waitForTimeout(500);
    await dashboard.linkedinAnalyzerAction.click();
    await expect(page).toHaveURL(/\/interviewme-app\/linkedin/);
  });

  test('quick action navigation - View Billing', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await page.waitForTimeout(500);
    await dashboard.viewBillingAction.click();
    await expect(page).toHaveURL(/\/interviewme-app\/billing/);
  });
});
