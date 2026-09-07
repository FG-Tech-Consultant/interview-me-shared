import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  setAuthAndNavigate,
} from '../utils/helpers';
import { CustomizeBrandingDialog } from '../pages/CustomizeBrandingDialog';

/**
 * Customize Branding dialog — end-to-end flow + regression coverage for the
 * 2026-05-07 "parent re-render wipes snapshot mid-edit" bug.
 *
 * Bug summary (CustomizeBrandingDialog.tsx):
 *   The dialog seeds local state from the `initial` prop in a useEffect.
 *   CompanyProfilePage builds `initial={{ ... }}` as a new object literal on
 *   every render. With `initial` in the deps array, ANY parent re-render
 *   while the dialog was open (e.g. a React Query refetch firing right after
 *   Reset-to-default) re-fired the seeding effect and clobbered the user's
 *   in-flight edits. The customer-visible failure was: Reset → re-customize
 *   → Save → page reopens with default values, NOT the new ones.
 *
 * Fix: drop `initial` from deps; re-seed only on `open` transitions, with an
 * eslint-disable comment documenting the intent.
 *
 * The first test in this file is the regression — it follows the exact path
 * (Save → Reset → Save new color → Reopen → assert persisted) that surfaced
 * the issue in PROD. Before the fix the final assertion fails (#FF5722 is
 * absent from the reopened form). After the fix it passes.
 *
 * The remaining tests cover tab navigation, low-contrast acknowledgement
 * (gate + save), and Cancel-discards behavior. Where existing
 * customize-branding-dialog.spec.ts already covers a behavior, we
 * intentionally re-assert it through the new POM so a future selector drift
 * or refactor doesn't silently bypass the regression test's setup.
 */

test.describe('Customize Branding — full edit flow + parent-rerender regression', () => {
  test('regression: Reset-to-default → re-customize → Save persists the new color (no snapshot wipe)', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'brand-rerender');
    test.skip(!admin.token, 'register failed — DEV may be down');

    await setAuthAndNavigate(page, admin.token, 'company/profile');
    const dialog = new CustomizeBrandingDialog(page);

    // Step 1 — set an initial color and save so the company has stored
    // branding. This populates the parent's React Query cache with a
    // non-empty profile, which is the precondition for the regression
    // (Reset-to-default mutates → refetch lands → parent re-renders →
    // `initial` reference changes → broken effect re-fires).
    await dialog.open();
    // Indigo #3F51B5 is ~5.5:1 against white — safely above WCAG AA 4.5:1.
    await dialog.fillBrandColor('#3F51B5');
    await expect(dialog.brandColorHex).toHaveValue('#3F51B5');
    await expect(dialog.saveButton).toBeEnabled();
    await dialog.save();
    await dialog.expectClosed();

    // Step 2 — reset to default. Triggers PUT /company/profile with cleared
    // fields, then a React Query refetch lands. Pre-fix, any subsequent
    // dialog open + edit would be vulnerable to the parent rebuilding
    // `initial` and wiping local state mid-typing.
    await dialog.open();
    const persistedFirst = await dialog.brandColorHex.inputValue();
    expect(persistedFirst.toUpperCase()).toBe('#3F51B5');
    await dialog.resetToDefault();
    await dialog.expectClosed();

    // Step 3 — the bug repro: reopen, type a NEW color, click Save BEFORE
    // any guarantees about parent stability. The fix means setSnapshot is
    // only re-seeded on `open` transitions, so the user's #FF5722 cannot be
    // overwritten by a stray parent refetch.
    await dialog.open();
    const afterReset = await dialog.brandColorHex.inputValue();
    expect(afterReset, 'reset should leave brand color empty in the form').toBe('');
    // #C62828 (Material red-800) is ~5.6:1 vs white — safely above AA 4.5:1
    // so the regression test stays focused on the snapshot-wipe behavior
    // and is not entangled with the low-contrast override flow.
    await dialog.fillBrandColor('#C62828');
    await expect(dialog.brandColorHex).toHaveValue('#C62828');
    await expect(dialog.saveButton).toBeEnabled();
    await dialog.save();
    await dialog.expectClosed();

    // Step 4 — reopen the dialog. The new color MUST be persisted. Pre-fix
    // this is where the test failed: the form opens empty because the
    // refetch-driven re-seed happened mid-Save and we sent the cleared
    // snapshot to the backend.
    await dialog.open();
    const persistedSecond = await dialog.brandColorHex.inputValue();
    expect(
      persistedSecond.toUpperCase(),
      'after the fix, the NEW color must round-trip through Save+reopen',
    ).toBe('#C62828');
  });

  test('preview tabs render the expected mock per tab', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'brand-tabs-flow');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');
    const dialog = new CustomizeBrandingDialog(page);
    await dialog.open();

    // Default tab = Company.
    await expect(dialog.previewCompany).toBeVisible();

    await dialog.clickTab('job');
    await expect(dialog.previewJob).toBeVisible();

    await dialog.clickTab('chat');
    await expect(dialog.previewChat).toBeVisible();

    await dialog.clickTab('company');
    await expect(dialog.previewCompany).toBeVisible();
  });

  test('low-contrast gate: Save disabled until acknowledgement, then save succeeds', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'brand-lowcontrast-flow');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');
    const dialog = new CustomizeBrandingDialog(page);
    await dialog.open();

    // #6C9DA7 (sage blue) is ~2.99:1 against white — below WCAG AA 4.5
    // but above the backend's 1.5:1 hard floor, so it can be saved when the
    // user explicitly acknowledges the override. Picked deliberately to
    // mirror customize-branding-dialog.spec.ts so future palette changes
    // surface here AND there.
    await dialog.fillBrandColor('#6C9DA7');
    await expect(dialog.lowContrastCheckbox).toBeVisible();
    await expect(dialog.saveButton).toBeDisabled();

    await dialog.acknowledgeLowContrast();
    await expect(dialog.saveButton).toBeEnabled();
    await dialog.save();
    await dialog.expectClosed();

    // Round-trip — reopen, the override-saved color must persist.
    await dialog.open();
    const persisted = await dialog.brandColorHex.inputValue();
    expect(persisted.toUpperCase()).toBe('#6C9DA7');
  });

  test('Cancel discards local edits without persisting', async ({ page, request }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'brand-cancel-flow');
    test.skip(!admin.token, 'register failed');

    await setAuthAndNavigate(page, admin.token, 'company/profile');
    const dialog = new CustomizeBrandingDialog(page);
    await dialog.open();

    const throwaway = `discarded-${Date.now()}`;
    await dialog.taglineInput.fill(throwaway);
    await expect(dialog.taglineInput).toHaveValue(throwaway);

    await dialog.cancel();
    await dialog.expectClosed();

    // Reopen — the dialog must re-seed from the (still default-empty) server
    // state, NOT keep the throwaway tagline.
    await dialog.open();
    const persistedTagline = await dialog.taglineInput.inputValue();
    expect(persistedTagline).not.toBe(throwaway);
  });
});
