import { defineConfig, devices } from '@playwright/test';

const envConfig = {
  dev: 'https://dev-apps.fhgomes.com/interviewme-app/',
  prod: 'https://apps.fhgomes.com/interviewme-app/',
  local: 'http://localhost:8081/interviewme-app/',
};
const testEnv = (process.env.TEST_ENV || 'dev') as keyof typeof envConfig;
const baseURL = process.env.BASE_URL || envConfig[testEnv];

export default defineConfig({
  testDir: './src/tests',
  globalTeardown: './src/global-teardown.ts',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 2 : 0,
  workers: process.env.CI ? 1 : undefined,
  reporter: [
    ['html', { open: 'never' }],
    ['list'],
  ],
  timeout: 60_000,
  expect: {
    timeout: 10_000,
  },

  use: {
    baseURL,
    headless: true,
    trace: 'on-first-retry',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure',
    actionTimeout: 10_000,
    navigationTimeout: 15_000,
  },

  projects: [
    // Auth setup - runs first to create storage state
    {
      name: 'setup',
      testMatch: /.*\.setup\.ts/,
      use: { ...devices['Desktop Chrome'] },
    },
    // Unauthenticated tests (smoke, auth pages, public profile)
    {
      name: 'no-auth',
      testMatch: /\b(smoke|auth|public-profile|legal)\.spec\.ts/,
      use: { ...devices['Desktop Chrome'] },
    },
    // Self-contained flow tests (handle their own auth)
    {
      name: 'flow',
      testMatch: /\b(full-flow|public-slug|duplicate-slug|settings-delete|profile-associations|skills-crud|projects-crud|public-chat|public-profile-i18n|public-profile-i18n-es|persona-fernando|persona-romulo|linkedin-import|linkedin-analyzer|languages|visitor-tracking|admin-dashboard|ai-settings|visitor-chat|admin-route-gate|admin-leads|oauth2-audit|profile-editor|settings-byok|usage-endpoints|locale-switch|job-apply-logged-in)\.spec\.ts/,
      use: { ...devices['Desktop Chrome'] },
    },
    // OAuth2 / Public API tests (Wave 21) — self-contained, register their own tenants
    {
      name: 'oauth',
      testMatch: /oauth[\\/].*\.spec\.ts/,
      use: { ...devices['Desktop Chrome'] },
    },
    // Wave 27 + Wave 30 coverage — branding extras, URL hierarchy,
    // location autocomplete, sitemap, chat widget branding, orphan-job
    // regression. Self-contained: register their own tenants via API.
    {
      name: 'wave27-30',
      testMatch: /\b(tenant-branding-extras|job-url-hierarchy|location-autocomplete|sitemap|job-fit-chat-widget-branding|orphan-job-companyid|job-fit-test-dialog)\.spec\.ts/,
      use: { ...devices['Desktop Chrome'] },
    },
    // RAG tests - single worker to avoid duplicate beforeAll setup.
    // chat-guardrail-behavior runs the REAL LLM (off-topic + injection cases).
    {
      name: 'rag',
      testMatch: /\b(rag-chat-quality|chat-guardrail-behavior)\.spec\.ts/,
      use: { ...devices['Desktop Chrome'] },
      fullyParallel: false,
    },
    // Spec 037 / 038 LLM-resilience — self-contained API tests that
    // register their own tenants and skip when `/actuator/info` reports
    // `llmMode != "fake"` (PROD or pre-037 builds). No `setup` dep so
    // they run independently of the shared auth state.
    {
      name: 'llm-resilience',
      testMatch: /\b(llm-failure-modes|llm-resilience-contract-[a-z0-9-]+|spec048-quota-incident)\.spec\.ts/,
      use: { ...devices['Desktop Chrome'] },
    },
    // Authenticated tests - depend on setup
    {
      name: 'chromium',
      testIgnore: /\b(smoke|auth|public-profile|legal|full-flow|public-slug|duplicate-slug|settings-delete|profile-associations|skills-crud|projects-crud|public-chat|public-profile-i18n|public-profile-i18n-es|persona-fernando|persona-romulo|linkedin-import|linkedin-analyzer|languages|visitor-tracking|admin-dashboard|ai-settings|rag-chat-quality|chat-guardrail-behavior|job-fit-test-dialog|visitor-chat|admin-route-gate|admin-leads|oauth2-audit|profile-editor|settings-byok|usage-endpoints|locale-switch|llm-failure-modes|llm-resilience-contract-[a-z0-9-]+|spec048-quota-incident|job-apply-logged-in)\.spec\.ts|oauth[\\/]/,
      use: {
        ...devices['Desktop Chrome'],
        storageState: 'src/fixtures/.auth/user.json',
      },
      dependencies: ['setup'],
    },
  ],
});
