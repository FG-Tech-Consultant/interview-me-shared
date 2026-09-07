import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Wave 30 - LocationAutocompleteInput component POM.
 *
 * Backed by data-testid coverage in
 * frontend/src/components/location/LocationAutocompleteInput.tsx:
 *   - root:    `${testId}`
 *   - input:   `${testId}-input`
 *   - option:  `${testId}-option-${index}` (rendered list items)
 *
 * Default testId in JobPostingFormPage is `job-location-autocomplete`.
 */
export class LocationAutocompletePage {
  readonly page: Page;
  readonly testId: string;
  readonly root: Locator;
  readonly inputField: Locator;
  readonly dropdown: Locator;

  constructor(page: Page, testId = 'job-location-autocomplete') {
    this.page = page;
    this.testId = testId;
    this.root = page.getByTestId(testId);
    this.inputField = page.getByTestId(`${testId}-input`);
    // MUI Autocomplete renders the listbox in a portal at the document root.
    this.dropdown = page.locator('[role="listbox"]');
  }

  /** Locator for option N (0-indexed) in the dropdown. */
  optionAt(index: number): Locator {
    return this.page.getByTestId(`${this.testId}-option-${index}`);
  }

  /** Locator for an option whose visible text matches the given substring. */
  optionByText(text: string): Locator {
    return this.dropdown.getByText(text, { exact: false });
  }

  /** Type a query string into the input, waiting for it to settle. */
  async typeQuery(query: string): Promise<void> {
    await this.inputField.click();
    await this.inputField.fill(query);
  }

  /**
   * Wait until at least one option appears, or time out.
   * Returns true if results showed up before the timeout.
   */
  async waitForResults(timeout = 5_000): Promise<boolean> {
    try {
      await this.optionAt(0).waitFor({ state: 'visible', timeout });
      return true;
    } catch {
      return false;
    }
  }

  /** Click the first option in the dropdown. */
  async selectFirstResult(): Promise<void> {
    await this.optionAt(0).click();
  }

  /** Click the first option whose visible label contains `text`. */
  async selectByText(text: string): Promise<void> {
    await this.optionByText(text).first().click();
  }

  async expectInputValue(value: string): Promise<void> {
    await expect(this.inputField).toHaveValue(value);
  }

  async expectInputContains(value: string): Promise<void> {
    const current = await this.inputField.inputValue();
    expect(current).toContain(value);
  }
}
