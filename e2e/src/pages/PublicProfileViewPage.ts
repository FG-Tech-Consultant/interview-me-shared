import { type Locator, type Page, type Request, expect } from '@playwright/test';

/**
 * POM for the public candidate profile at p/:slug (PublicProfilePage.tsx).
 * Named "View" to avoid clashing with ProfilePage (the authenticated editor).
 */
export class PublicProfileViewPage {
  readonly page: Page;

  constructor(page: Page) {
    this.page = page;
  }

  /** Relative path (subpath rule). `lang` maps to the ?lang= override. */
  async goto(slug: string, lang?: string): Promise<void> {
    const query = lang ? `?lang=${encodeURIComponent(lang)}` : '';
    await this.page.goto(`p/${slug}${query}`);
    await this.page.waitForLoadState('domcontentloaded');
  }

  /** Same as goto(), but resolves with the first /api/ request the page sends. */
  async gotoCapturingApiRequest(slug: string): Promise<Request> {
    const apiRequest = this.page.waitForRequest((req) => req.url().includes('/api/'));
    await this.goto(slug);
    return apiRequest;
  }

  sectionHeading(name: string): Locator {
    return this.page.getByRole('heading', { name, exact: true });
  }

  chatCta(name: string): Locator {
    return this.page.getByRole('button', { name, exact: true });
  }

  async expectLoaded(fullName: string): Promise<void> {
    await expect(this.page.getByText(fullName).first()).toBeVisible({ timeout: 10_000 });
  }

  /** Section headers + chat CTA all rendered in the expected language. */
  async expectCopy(copy: { headings: readonly string[]; chatCta: string }): Promise<void> {
    for (const heading of copy.headings) {
      await expect(this.sectionHeading(heading)).toBeVisible({ timeout: 5_000 });
    }
    await expect(this.chatCta(copy.chatCta)).toBeVisible();
  }
}
