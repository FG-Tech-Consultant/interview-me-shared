import { test, expect, type Page, type APIRequestContext } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  getCompanyProfile,
  registerViaAPI,
  uniqueEmail,
} from '../utils/helpers';
import { TEST_USER } from '../fixtures/test-data';
import { JobFitTestDialog, PublicJobPage } from '../pages';

/**
 * v1.59.x — JobFitTestDialog UX coverage.
 *
 * Behaviors under test:
 *   1. Anonymous golden path (open → skills → calculate → auto-close → banner CTAs)
 *   2. Bucket-conditional CTAs surface with stable data-testids
 *   3. Retest reopens dialog at the choose view (not the previous result)
 *   4. Authed-candidate dialog branches into the 'choose-authed' view
 *   5. pt-BR locale stability — banner + dialog copy switch to Portuguese
 *
 * Each test seeds its own COMPANY_ADMIN tenant + ACTIVE job posting so the suite
 * is self-contained. The LLM round-trip on DEV can take 15-30s, hence the
 * generous per-test timeouts. Score buckets are non-deterministic (LLM-driven),
 * so assertions avoid bucket-specific copy and lean on structural data-testids.
 *
 * NOTE: the LLM-side i18n (recommendation text in pt-BR) is owned by Agent A's
 * v1.60.x work. This suite only validates the UI string layer for now.
 */

interface SeededJob {
  companySlug: string;
  jobSlug: string;
}

/**
 * Register a fresh COMPANY_ADMIN tenant + ACTIVE job posting and return both
 * slugs. The tenant slug is auto-generated from the company name; the job
 * slug carries a per-call random suffix to avoid the global slug-uniqueness
 * collision the soft-deleted-rows comment in createJobPostingViaAPI calls out.
 */
async function seedJob(request: APIRequestContext, prefix: string): Promise<SeededJob | null> {
  const admin = await registerCompanyAdminViaAPI(request, prefix);
  const profile = await getCompanyProfile(request, admin.token);
  const companySlug = profile.slug as string;
  if (!companySlug) return null;
  const job = await createJobPostingViaAPI(request, admin.token);
  if (!job.slug) return null;
  return { companySlug, jobSlug: job.slug };
}

/** Strip any persisted JWT so the banner renders the anonymous variant. */
async function ensureAnonymous(page: Page): Promise<void> {
  await page.goto('./');
  await page.evaluate(() => {
    localStorage.removeItem('token');
  });
}

test.describe('v1.59.x — JobFitTestDialog auto-close + bucket CTAs', () => {
  // The LLM scoring round-trip can stretch past the default 60s test budget
  // when DEV is warm-starting models. 3min is generous enough to absorb that
  // and still flag a hung backend.
  test.describe.configure({ timeout: 180_000 });

  test('anonymous golden path: dialog auto-closes, banner shows score + bucket CTAs', async ({ page, request }) => {
    const seed = await seedJob(request, 'fittest-anon');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    await ensureAnonymous(page);
    const publicJob = new PublicJobPage(page);
    const dialog = new JobFitTestDialog(page);

    await publicJob.goto(seed!.companySlug, seed!.jobSlug);
    await publicJob.expectLoaded();
    await publicJob.expectFitBannerVisible();

    // Pre-score: open button shows the "Test my fit" / "Fazer teste de fit" copy.
    const openLabelBefore = await publicJob.openButtonLabel();
    expect(openLabelBefore.length, 'open button should render a label').toBeGreaterThan(0);

    await publicJob.openFitTestDialog();
    await dialog.expectOpen();
    await dialog.expectChooseAnonymousVisible();

    // Anonymous fit → 3-step stepper.
    await dialog.anonymousFitButton.click();
    await expect(dialog.stepper).toBeVisible({ timeout: 5_000 });

    // Step 0 — skills (required).
    await dialog.fillSkillsAndAdvance('TypeScript, React, Node.js, PostgreSQL, Docker');
    // Step 1 — experience (skip / Next).
    await dialog.skipExperienceStep();
    // Step 2 — calculate.
    await dialog.clickCalculate();

    await dialog.expectComputing();
    // LLM round-trip — generous timeout, then assert the result view rendered.
    await dialog.expectResultVisible(60_000);

    // Auto-close: result view lasts ~1.5s, banner takes over after.
    // Allow up to 5s tolerance (Playwright auto-retries within toBeHidden).
    await dialog.expectClosed(5_000);

    // Banner now exposes the score + bucket-conditional CTAs.
    await publicJob.expectScoreBadgeVisible();
    await publicJob.expectBannerCtasVisible();

    // Open button label flipped to retest copy.
    const openLabelAfter = await publicJob.openButtonLabel();
    expect(
      openLabelAfter,
      'open button should flip to retest copy after a score is computed',
    ).not.toBe(openLabelBefore);
  });

  test('bucket-conditional CTAs render via stable data-testids regardless of score', async ({ page, request }) => {
    const seed = await seedJob(request, 'fittest-bucket');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    await ensureAnonymous(page);
    const publicJob = new PublicJobPage(page);
    const dialog = new JobFitTestDialog(page);

    await publicJob.goto(seed!.companySlug, seed!.jobSlug);
    await publicJob.expectFitBannerVisible();
    await publicJob.openFitTestDialog();
    await dialog.expectOpen();

    await dialog.anonymousFitButton.click();
    await dialog.fillSkillsAndAdvance('Python, Django, FastAPI');
    await dialog.skipExperienceStep();
    await dialog.clickCalculate();

    await dialog.expectResultVisible(60_000);
    await dialog.expectClosed(5_000);

    // Score-bucket text is LLM-driven (varies per run). We assert the
    // structural primary CTA is wired up and the wrapper is visible.
    await expect(publicJob.fitBannerCtas).toBeVisible();
    await expect(publicJob.fitBannerCtaPrimary).toBeVisible();

    // Secondary CTA only renders for medium / low buckets (HIGH bucket is
    // primary-only). Just assert at most one secondary; do NOT assume
    // visibility — that depends on the LLM-derived score.
    const secondaryCount = await publicJob.fitBannerCtaSecondary.count();
    expect(secondaryCount).toBeLessThanOrEqual(1);
  });

  test('retest reopens dialog at the choose view (not the previous result)', async ({ page, request }) => {
    const seed = await seedJob(request, 'fittest-retest');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    await ensureAnonymous(page);
    const publicJob = new PublicJobPage(page);
    const dialog = new JobFitTestDialog(page);

    await publicJob.goto(seed!.companySlug, seed!.jobSlug);
    await publicJob.expectFitBannerVisible();
    await publicJob.openFitTestDialog();
    await dialog.expectOpen();
    await dialog.anonymousFitButton.click();
    await dialog.fillSkillsAndAdvance('Go, Kubernetes, gRPC');
    await dialog.skipExperienceStep();
    await dialog.clickCalculate();
    await dialog.expectResultVisible(60_000);
    await dialog.expectClosed(5_000);

    // Score landed → banner button is now "retest" labelled. Click it to
    // re-open.
    await publicJob.openFitTestDialog();
    await dialog.expectOpen();

    // Critical: dialog must reset to the choose view, NOT show the previous
    // result. v1.59.3 fixed an effect-rerun bug that snapped this back.
    await dialog.expectChooseAnonymousVisible();
    await expect(dialog.result).toBeHidden();

    // Closing via the X icon dismisses the dialog cleanly.
    await dialog.close();
    await dialog.expectClosed(5_000);
  });

  test('authed candidate sees the choose-authed view with from-profile CTA', async ({ page, request }) => {
    const seed = await seedJob(request, 'fittest-authed');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    // Register a fresh USER (candidate) — separate from the COMPANY_ADMIN
    // tenant we just used to seed the job. /api/auth/register defaults to
    // role=USER.
    const candidateEmail = uniqueEmail('fittest-cand');
    const tenantName = `FitTest Cand ${Date.now()}`;
    const token = await registerViaAPI(page, candidateEmail, TEST_USER.password, tenantName);
    expect(token, 'candidate registration must return a JWT').toBeTruthy();

    // Seed localStorage with the JWT so the public job banner reads it as
    // 'authed-candidate'. /auth/me will return role=USER.
    await page.goto('./');
    await page.evaluate((t) => localStorage.setItem('token', t), token);

    const publicJob = new PublicJobPage(page);
    const dialog = new JobFitTestDialog(page);

    await publicJob.goto(seed!.companySlug, seed!.jobSlug);
    await publicJob.expectLoaded();
    await publicJob.expectFitBannerVisible();
    await publicJob.openFitTestDialog();
    await dialog.expectOpen();

    // The dialog probes /auth/me on open; for role=USER it lands on the
    // 'choose-authed' view and exposes 'Use my saved profile' + 'Customize'.
    await dialog.expectChooseAuthedVisible();
    await expect(dialog.fromProfileButton).toBeVisible();
    await expect(dialog.customizeButton).toBeVisible();

    // We deliberately stop here. Running the actual fit-from-profile flow
    // requires a fully populated candidate profile (the endpoint returns
    // 422 NO_PROFILE otherwise) which Agent C / future profile-seeding
    // helpers will provide. The test's value is verifying the dialog
    // branches correctly off /auth/me — the post-score auto-close +
    // banner-CTA handoff is identical to the anonymous flow already
    // covered above.

    await dialog.close();
    await dialog.expectClosed(5_000);
  });
});

test.describe('v1.59.x — JobFitTestDialog pt-BR locale', () => {
  test.use({ locale: 'pt-BR' });
  test.describe.configure({ timeout: 180_000 });

  test('banner + dialog copy renders in Portuguese when context locale is pt-BR', async ({ page, request }) => {
    const seed = await seedJob(request, 'fittest-ptbr');
    test.skip(!seed, 'Could not seed COMPANY_ADMIN + job — DEV may be down');

    await ensureAnonymous(page);
    const publicJob = new PublicJobPage(page);
    const dialog = new JobFitTestDialog(page);

    await publicJob.goto(seed!.companySlug, seed!.jobSlug);
    await publicJob.expectLoaded();
    await publicJob.expectFitBannerVisible();

    // Banner button — pt-BR fitTest.cta = "Fazer teste de fit"
    await expect(publicJob.fitTestOpenButton).toContainText(/Fazer teste de fit/i);

    await publicJob.openFitTestDialog();
    await dialog.expectOpen();
    await dialog.expectChooseAnonymousVisible();

    // Dialog title — pt-BR fitTest.title = "Testar seu fit"
    await expect(dialog.dialog).toContainText(/Testar seu fit/i);
    // Anonymous-fit button — pt-BR fitTest.anonymousFit = "Fazer fit rápido (sem cadastro)"
    await expect(dialog.anonymousFitButton).toContainText(/Fazer fit rápido/i);

    await dialog.anonymousFitButton.click();
    await expect(dialog.stepper).toBeVisible({ timeout: 5_000 });

    // Stepper Next button — pt-BR fitTest.next = "Próximo"
    await expect(dialog.nextButton).toContainText(/Próximo/i);

    await dialog.fillSkillsAndAdvance('Java, Spring Boot, Kafka');
    await dialog.skipExperienceStep();

    // Calculate button — pt-BR fitTest.calculate = "Calcular fit"
    await expect(dialog.calculateButton).toContainText(/Calcular fit/i);
    await dialog.clickCalculate();

    await dialog.expectResultVisible(60_000);
    // Auto-close hint — pt-BR fitTest.scoreCalculated = "Score calculado! Fechando…"
    await expect(dialog.resultAutoCloseHint).toContainText(/Score calculado/i);

    await dialog.expectClosed(5_000);

    // Banner retest button — pt-BR fitTest.ctaRetest = "Testar novamente"
    await expect(publicJob.fitTestOpenButton).toContainText(/Testar novamente/i);

    // TODO (Agent A v1.60.x): once the LLM-side i18n locale fix lands,
    // also assert that the score's recommendation text + bucket subtitle
    // render in pt-BR. For now we only validate the UI-string layer.
  });
});
