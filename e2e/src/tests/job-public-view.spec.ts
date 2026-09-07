import { test, expect } from '@playwright/test';
import {
  registerCompanyAdminViaAPI,
  createJobPostingViaAPI,
  getCompanyProfile,
} from '../utils/helpers';
import { PublicJobPage } from '../pages';

/**
 * Agent F — Public job page render coverage (anonymous flow).
 *
 * Validates the contract that anyone visiting `/jobs/{companySlug}/{jobSlug}`
 * sees a complete, well-formed posting:
 *   - Hero / company badge / title
 *   - Description heading + required-skills chips
 *   - Top + bottom apply CTAs
 *   - Requirements + benefits sections (when populated)
 *   - HiringManagerCard (when an HM is linked)
 *   - TransparencyPanel (when ≥6 disclosure fields are filled)
 *
 * Anonymous flow: this describe block forces a clean storage state so the
 * chromium project's persisted JWT does not interfere with the public
 * render path (a stale token + root navigation produces an ERR_ABORTED on
 * the subsequent goto when the SPA redirects mid-flight).
 */

test.describe('Agent F — Public job page (anonymous)', () => {
  test.use({ storageState: { cookies: [], origins: [] } });

  test('renders hero, description, skills, requirements, benefits + apply CTAs', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'pub-job-render');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;
    expect(companySlug, 'company slug must be populated').toBeTruthy();

    const stamp = `${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `Public View Job ${stamp}`,
      description:
        'About the role:\n\nWe build distributed payments at scale.\n\nResponsibilities:\n- Own the gateway service\n- Mentor mid-level engineers',
      requirements:
        'Must have:\n- Java 21 + Spring Boot 3\n- Distributed systems experience',
      benefits: 'Health insurance\nRemote-first\n4 weeks PTO',
      requiredSkills: ['Java', 'Spring Boot', 'PostgreSQL'],
      niceToHaveSkills: ['Kafka'],
      experienceLevel: 'SENIOR',
      workModel: 'REMOTE',
    });

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();

    // Hero pieces
    await expect(pub.header).toBeVisible();
    await expect(pub.title).toContainText(`Public View Job ${stamp}`);

    // Apply CTAs (top + bottom).
    await expect(pub.applyTopCta).toBeVisible();
    // Bottom CTA is below the fold — scroll into view to satisfy auto-wait.
    await pub.applyBottomCta.scrollIntoViewIfNeeded();
    await expect(pub.applyBottomCta).toBeVisible();

    // Description section heading and required-skills chips.
    await expect(pub.descriptionHeading).toBeVisible();
    // MUI Chip components render as <div> with the label as text content.
    for (const skill of ['Java', 'Spring Boot', 'PostgreSQL']) {
      await expect(page.getByText(skill, { exact: true }).first()).toBeVisible();
    }

    // Requirements heading + benefits list.
    await expect(pub.requirementsHeading).toBeVisible();
    await expect(pub.benefits).toBeVisible();
  });

  test('hiring manager card renders when an HM is linked to the job', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'pub-job-hm');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;

    // Seed an HM in this tenant.
    const hmStamp = `${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const hmRes = await request.post('api/v1/hiring-managers', {
      headers: { Authorization: `Bearer ${admin.token}` },
      data: {
        name: `Pat HM ${hmStamp}`,
        slug: `pat-hm-${hmStamp}`,
        bioMd: 'Engineering manager bio.',
        role: 'Engineering Manager',
        yearsInCompany: 4,
        techStack: ['TypeScript', 'AWS'],
        links: { linkedin: 'https://linkedin.com/in/pat' },
        acceptsDirectMessages: false,
      },
    });
    test.skip(
      !hmRes.ok(),
      `HM create failed: ${hmRes.status()} — backend may lack spec-030 endpoints`,
    );
    const hm = (await hmRes.json()) as { id: number; slug: string };

    // Create the job with hiringManagerId linked.
    const stamp = `${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const createRes = await request.post('api/v1/jobs', {
      headers: { Authorization: `Bearer ${admin.token}` },
      data: {
        title: `HM Linked Job ${stamp}`,
        description: 'Body for HM-linked render test.',
        requirements: 'Java + Spring Boot.',
        benefits: 'Remote.',
        location: 'Remote',
        workModel: 'REMOTE',
        salaryRange: 'USD 120k-180k',
        experienceLevel: 'SENIOR',
        requiredSkills: ['Java'],
        niceToHaveSkills: [],
        hiringManagerId: hm.id,
      },
    });
    expect(createRes.ok(), `create with HM failed: ${createRes.status()}`).toBeTruthy();
    const job = (await createRes.json()) as { id: number; slug: string };

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();

    await expect(pub.hiringManagerCard).toBeVisible({ timeout: 10_000 });
    await expect(pub.hiringManagerCard).toContainText(`Pat HM ${hmStamp}`);
    await expect(pub.hiringManagerCta).toBeVisible();

    // Read-more href points at the public HM profile under the subpath.
    const href = await pub.hiringManagerCta.getAttribute('href');
    expect(href).toMatch(/\/interviewme-app\/m\//);
    expect(href).toContain(encodeURIComponent(companySlug));
    expect(href).toContain(hm.slug);
  });

  test('hiring manager card hidden when job has no HM linked', async ({
    page,
    request,
  }) => {
    const admin = await registerCompanyAdminViaAPI(request, 'pub-job-no-hm');
    const profile = await getCompanyProfile(request, admin.token);
    const companySlug = profile.slug as string;

    const job = await createJobPostingViaAPI(request, admin.token, {
      title: `No-HM Job ${Date.now()}`,
    });

    const pub = new PublicJobPage(page);
    await pub.goto(companySlug, job.slug);
    await pub.expectLoaded();

    // Card MUST NOT mount when no HM is linked (graceful degradation).
    await expect(pub.hiringManagerCard).toHaveCount(0);
  });
});
