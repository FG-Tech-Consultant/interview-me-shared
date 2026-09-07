import { test, expect } from '@playwright/test';
import { API } from '@fixtures/test-data';
import { registerViaAPI, uniqueEmail, deleteAccountViaAPI, setAuthAndNavigate } from '@utils/helpers';
import { SkillsPage } from '@pages/SkillsPage';

/**
 * PM feedback 2026-05-06 #3 — candidate skill tag editor uses an MUI
 * Autocomplete populated from the curated taxonomy, with a "Only my skills"
 * toggle that filters suggestions to the candidate's existing skills.
 *
 * Coverage:
 *  - the new first-party endpoint GET /api/v1/skills/taxonomy authenticates
 *    and returns >0 active skills (when the catalog is seeded)
 *  - the SkillFormDialog renders the "Only my skills" toggle
 *  - opening the toggle in an empty profile collapses suggestions to zero
 *    (since the user has no existing skills)
 */
test.describe('Skills taxonomy — first-party Autocomplete', () => {
  test.describe.configure({ mode: 'serial' });

  let token: string;
  const tokens: string[] = [];

  test.beforeAll(async ({ browser }) => {
    const page = await browser.newPage();
    const email = uniqueEmail('skills-taxonomy');
    token = await registerViaAPI(page, email, 'TestPassword123x', 'Skills Taxonomy Tenant');
    tokens.push(token);

    // Create a profile so the SkillsPage editor renders the dialog instead of the gate.
    const profileResp = await page.request.post(API.profiles, {
      headers: { Authorization: `Bearer ${token}` },
      data: { fullName: 'Taxonomy Tester', headline: 'Tag Autocomplete' },
    });
    expect(profileResp.ok()).toBeTruthy();
    await page.close();
  });

  test.afterAll(async ({ browser }) => {
    const page = await browser.newPage();
    for (const t of tokens) {
      await deleteAccountViaAPI(page, t);
    }
    await page.close();
  });

  test('GET /api/v1/skills/taxonomy returns active skills', async ({ page }) => {
    const response = await page.request.get('api/v1/skills/taxonomy', {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(response.ok()).toBeTruthy();
    const body = await response.json();
    expect(Array.isArray(body)).toBeTruthy();

    // Catalog may be unseeded in fresh DEV environments; be resilient.
    test.skip(body.length === 0, 'Skill catalog is empty — taxonomy endpoint reachable but nothing to list.');

    // Each entry is the canonical SkillDto shape.
    expect(body[0]).toHaveProperty('id');
    expect(body[0]).toHaveProperty('name');
    expect(body[0]).toHaveProperty('category');
    expect(body[0]).toHaveProperty('isActive');
  });

  test('SkillFormDialog exposes "Only my skills" toggle and tags Autocomplete', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'skills');

    const skills = new SkillsPage(page);
    await skills.expectLoaded();

    // Open the Add Skill dialog.
    const addButton = page.getByRole('button', { name: /Add Skill|Add Your First Skill/ }).first();
    await addButton.click();

    await expect(skills.skillFormDialog).toBeVisible();
    await expect(skills.tagsAutocomplete).toBeVisible();
    await expect(skills.onlyMySkillsToggle).toBeVisible();
  });

  test('"Only my skills" toggle filters tag suggestions to zero for a fresh profile', async ({ page }) => {
    await setAuthAndNavigate(page, token, 'skills');

    const skills = new SkillsPage(page);
    await skills.expectLoaded();

    const addButton = page.getByRole('button', { name: /Add Skill|Add Your First Skill/ }).first();
    await addButton.click();
    await expect(skills.skillFormDialog).toBeVisible();

    // Flip the toggle ON. Fresh profile has no skills -> filtered options must be empty.
    await skills.onlyMySkillsToggle.click();

    // Open the dropdown and assert Autocomplete reports "No options".
    await skills.tagsInput.click();
    const noOptions = page.getByText(/No options/i).first();
    await expect(noOptions).toBeVisible({ timeout: 5_000 });
  });
});
