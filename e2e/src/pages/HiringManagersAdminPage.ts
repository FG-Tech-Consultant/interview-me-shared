import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for /admin/hiring-managers (spec 030 — Hiring Manager Phase 3).
 *
 * Subpath rule: every `goto()` uses a relative path so Playwright resolves
 * against the configured baseURL (which already includes /interviewme-app/).
 * URL assertions match `/\/interviewme-app\/admin\/hiring-managers/`.
 *
 * Mirrors the data-testid attributes set by `pages/admin/HiringManagersPage.tsx`
 * + `pages/admin/HiringManagerForm.tsx` in the frontend (im-implementer
 * rule: every data-testid added in the page MUST be exposed in the POM).
 */
export class HiringManagersAdminPage {
  readonly page: Page;

  // List view
  readonly listTable: Locator;
  readonly addCta: Locator;

  // Form view
  readonly nameInput: Locator;
  readonly slugInput: Locator;
  readonly photoUrlInput: Locator;
  readonly bioInput: Locator;
  readonly roleInput: Locator;
  readonly yearsInput: Locator;
  readonly techInput: Locator;
  readonly linkLinkedinInput: Locator;
  readonly linkGithubInput: Locator;
  readonly linkTwitterInput: Locator;
  readonly linkMastodonInput: Locator;
  readonly linkWebsiteInput: Locator;
  readonly acceptsDmToggle: Locator;
  readonly saveButton: Locator;

  // Delete confirm
  readonly deleteConfirm: Locator;

  constructor(page: Page) {
    this.page = page;
    this.listTable = page.getByTestId('hm-list-table');
    this.addCta = page.getByTestId('hm-add-cta');

    this.nameInput = page.getByTestId('hm-form-name');
    this.slugInput = page.getByTestId('hm-form-slug');
    this.photoUrlInput = page.getByTestId('hm-form-photo-url');
    this.bioInput = page.getByTestId('hm-form-bio');
    this.roleInput = page.getByTestId('hm-form-role');
    this.yearsInput = page.getByTestId('hm-form-years');
    this.techInput = page.getByTestId('hm-form-tech-input');
    this.linkLinkedinInput = page.getByTestId('hm-form-link-linkedin');
    this.linkGithubInput = page.getByTestId('hm-form-link-github');
    this.linkTwitterInput = page.getByTestId('hm-form-link-twitter');
    this.linkMastodonInput = page.getByTestId('hm-form-link-mastodon');
    this.linkWebsiteInput = page.getByTestId('hm-form-link-website');
    this.acceptsDmToggle = page.getByTestId('hm-form-accepts-dm');
    this.saveButton = page.getByTestId('hm-form-save');

    this.deleteConfirm = page.getByTestId('hm-delete-confirm');
  }

  async goto(): Promise<void> {
    await this.page.goto('admin/hiring-managers');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async gotoNew(): Promise<void> {
    await this.page.goto('admin/hiring-managers/new');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async clickAdd(): Promise<void> {
    await this.addCta.click();
    await this.page.waitForLoadState('domcontentloaded');
  }

  async fillForm(data: {
    name: string;
    slug?: string;
    photoUrl?: string;
    bio?: string;
    role?: string;
    years?: number;
    techStack?: string[];
    linkedin?: string;
    github?: string;
    acceptsDm?: boolean;
  }): Promise<void> {
    await this.nameInput.fill(data.name);
    if (data.slug != null) await this.slugInput.fill(data.slug);
    if (data.photoUrl != null) await this.photoUrlInput.fill(data.photoUrl);
    if (data.bio != null) await this.bioInput.fill(data.bio);
    if (data.role != null) await this.roleInput.fill(data.role);
    if (data.years != null) await this.yearsInput.fill(String(data.years));
    if (data.techStack) {
      for (const tag of data.techStack) {
        await this.techInput.fill(tag);
        await this.techInput.press('Enter');
      }
    }
    if (data.linkedin != null) await this.linkLinkedinInput.fill(data.linkedin);
    if (data.github != null) await this.linkGithubInput.fill(data.github);
    if (data.acceptsDm) {
      // MUI Switch wraps the input — toggle by clicking the role/switch label.
      await this.page.getByRole('switch').check();
    }
  }

  async save(): Promise<void> {
    await this.saveButton.click();
  }

  rowFor(slug: string): Locator {
    return this.page.getByTestId(`hm-row-${slug}`);
  }

  editFor(slug: string): Locator {
    return this.page.getByTestId(`hm-edit-${slug}`);
  }

  deleteFor(slug: string): Locator {
    return this.page.getByTestId(`hm-delete-${slug}`);
  }

  async expectListVisible(): Promise<void> {
    await expect(this.listTable).toBeVisible();
  }

  async expectRowPresent(slug: string): Promise<void> {
    await expect(this.rowFor(slug)).toBeVisible();
  }

  async expectRowAbsent(slug: string): Promise<void> {
    await expect(this.rowFor(slug)).toHaveCount(0);
  }

  async expectOnAdminListUrl(): Promise<void> {
    await expect(this.page).toHaveURL(/\/interviewme-app\/admin\/hiring-managers/);
  }
}
