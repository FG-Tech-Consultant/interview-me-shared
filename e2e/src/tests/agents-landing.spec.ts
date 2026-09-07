import { test, expect } from '@playwright/test';
import { AgentsLandingPage } from '../pages/AgentsLandingPage';

/**
 * Spec 032 — `/agents` landing page (overnight A2 partial slice).
 *
 * Covers:
 *  - Page renders all primary sections (hero, why-us, tools, footer)
 *  - 10 tool cards present (mirrors mcp/tools.json single-source-of-truth)
 *  - "Coming soon" badge visible while backend tools haven't shipped
 *  - "Connect with Claude" CTA on each tool card uses a mailto: bridge
 *  - Subpath rule: relative `goto('agents')` resolves to /interviewme-app/agents
 */
test.describe('Agents landing page (spec 032)', () => {
  test('renders hero, why-us, tools-list and footer', async ({ page }) => {
    const agents = new AgentsLandingPage(page);
    await agents.goto();
    await expect(page).toHaveURL(/\/interviewme-app\/agents/);
    await agents.expectPageLoaded();
    await agents.expectAllSectionsRendered();
  });

  test('renders the full MCP tool catalog with coming-soon badges', async ({ page }) => {
    const agents = new AgentsLandingPage(page);
    await agents.goto();
    // tools.json ships 10 tools (spec 032 FR-5 — synced with spec 031 names).
    await agents.expectToolCount(10);
    // None of the backend tools have shipped yet → coming-soon badges visible.
    await agents.expectComingSoonBadgesPresent();
  });

  test('every tool card exposes a mailto Connect-with-Claude CTA', async ({ page }) => {
    const agents = new AgentsLandingPage(page);
    await agents.goto();
    // Spot-check three representative tools across phases & billing tiers.
    await agents.expectMailtoBridge('search_candidates');
    await agents.expectMailtoBridge('get_candidate');
    await agents.expectMailtoBridge('interview_candidate');
  });

  test('hero CTA Become a design partner is a mailto link', async ({ page }) => {
    const agents = new AgentsLandingPage(page);
    await agents.goto();
    const href = await agents.heroCtaSecondary.getAttribute('href');
    expect(href).toBeTruthy();
    expect(href).toMatch(/^mailto:tech\.fernando\.gomes@gmail\.com\?/);
  });

  test('back link returns to the public root', async ({ page }) => {
    const agents = new AgentsLandingPage(page);
    await agents.goto();
    await expect(agents.backLink).toBeVisible();
    const href = await agents.backLink.getAttribute('href');
    expect(href).toMatch(/\/interviewme-app\/?$/);
  });
});
