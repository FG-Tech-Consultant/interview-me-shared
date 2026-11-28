import { type Locator, type Page, expect } from '@playwright/test';

export type UiLocale = 'en' | 'pt-BR' | 'es';

const SHORT_LABEL: Record<UiLocale, string> = { en: 'EN', 'pt-BR': 'PT', es: 'ES' };

/**
 * Component object for the header globe-button language menu
 * (src/frontend/src/components/layout/LanguageSelector.tsx). Rendered on the
 * public profile, legal pages and the authenticated layout.
 * Menu items carry data-testid="language-option-<code>".
 */
export class LanguageSelector {
  readonly page: Page;
  readonly menu: Locator;

  constructor(page: Page) {
    this.page = page;
    this.menu = page.getByRole('menu');
  }

  /** The globe button, identified by the short code it currently shows (EN / PT / ES). */
  trigger(active: UiLocale): Locator {
    return this.page.getByRole('button', { name: SHORT_LABEL[active], exact: true });
  }

  option(code: UiLocale): Locator {
    return this.page.getByTestId(`language-option-${code}`);
  }

  async open(active: UiLocale): Promise<void> {
    await this.trigger(active).click();
    await expect(this.menu).toBeVisible();
  }

  async select(from: UiLocale, to: UiLocale): Promise<void> {
    await this.open(from);
    await this.option(to).click();
    await expect(this.menu).toBeHidden();
  }

  async expectActive(code: UiLocale): Promise<void> {
    await expect(this.trigger(code)).toBeVisible();
  }

  /** Every supported locale is offered, each labelled with its own name. */
  async expectOffersAllLocales(): Promise<void> {
    await expect(this.option('en')).toHaveText('English');
    await expect(this.option('pt-BR')).toHaveText('Português (Brasil)');
    await expect(this.option('es')).toHaveText('Español');
  }

  /** Stores a locale preference before the first app load (origin needed for localStorage). */
  async presetStoredLocale(code: UiLocale | null): Promise<void> {
    await this.page.goto('./');
    await this.page.evaluate((lng) => {
      if (lng) localStorage.setItem('i18nextLng', lng);
      else localStorage.removeItem('i18nextLng');
    }, code);
  }
}
