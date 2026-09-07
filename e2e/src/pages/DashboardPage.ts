import { type Locator, type Page, expect } from '@playwright/test';

export class DashboardPage {
  readonly page: Page;
  readonly welcomeHeading: Locator;

  // Stats Cards
  readonly skillsCard: Locator;
  readonly jobExperiencesCard: Locator;
  readonly educationCard: Locator;
  readonly coinBalanceCard: Locator;
  readonly exportsCard: Locator;

  // Profile Completeness
  readonly profileCompletenessCard: Locator;

  // Quick Actions
  readonly quickActionsHeading: Locator;
  readonly editProfileAction: Locator;
  readonly manageSkillsAction: Locator;
  readonly exportResumeAction: Locator;
  readonly linkedinAnalyzerAction: Locator;
  readonly viewBillingAction: Locator;

  // Public Profile Card
  readonly publicProfileCard: Locator;

  constructor(page: Page) {
    this.page = page;
    this.welcomeHeading = page.getByText(/Welcome back/);

    this.skillsCard = page.getByText('Skills').first();
    this.jobExperiencesCard = page.getByText('Job Experiences').first();
    this.educationCard = page.getByText('Education').first();
    this.coinBalanceCard = page.getByText('Credit Balance').first();
    this.exportsCard = page.getByText('Exports').first();

    this.profileCompletenessCard = page.getByText('Profile Completeness');
    this.quickActionsHeading = page.getByText('Quick Actions');

    this.editProfileAction = page.getByRole('heading', { name: 'Edit Profile' });
    this.manageSkillsAction = page.getByRole('heading', { name: 'Manage Skills' });
    this.exportResumeAction = page.getByRole('heading', { name: 'Export Resume' });
    this.linkedinAnalyzerAction = page.getByRole('heading', { name: 'LinkedIn Analyzer' });
    this.viewBillingAction = page.getByRole('heading', { name: 'View Billing' });

    this.publicProfileCard = page.getByText('Public Profile').first();
  }

  async goto() {
    await this.page.goto('dashboard');
  }

  async expectLoaded() {
    await expect(this.welcomeHeading).toBeVisible();
  }

  async expectStatsCardsVisible() {
    await expect(this.skillsCard).toBeVisible();
    await expect(this.jobExperiencesCard).toBeVisible();
    await expect(this.educationCard).toBeVisible();
    await expect(this.coinBalanceCard).toBeVisible();
    await expect(this.exportsCard).toBeVisible();
  }

  async expectQuickActionsVisible() {
    await expect(this.quickActionsHeading).toBeVisible();
    await expect(this.editProfileAction).toBeVisible();
    await expect(this.manageSkillsAction).toBeVisible();
    await expect(this.exportResumeAction).toBeVisible();
    await expect(this.linkedinAnalyzerAction).toBeVisible();
    await expect(this.viewBillingAction).toBeVisible();
  }
}
