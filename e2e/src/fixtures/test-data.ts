/**
 * Centralized test data for all E2E tests.
 */

export const TEST_USER = {
  email: 'e2e-test@interview-me.dev',
  password: 'TestPassword123!',
  tenantName: 'E2E Test Tenant',
};

export const TEST_PROFILE = {
  firstName: 'E2E',
  lastName: 'Tester',
  headline: 'Senior Software Engineer | E2E Testing',
  summary: 'Experienced engineer with a passion for quality.',
  slug: 'e2e-tester',
  linkedinUrl: 'https://linkedin.com/in/e2e-tester',
  githubUrl: 'https://github.com/e2e-tester',
  websiteUrl: 'https://e2e-tester.dev',
};

export const TEST_JOB = {
  company: 'E2E Corp',
  title: 'Senior Software Engineer',
  startDate: '2022-01-01',
  endDate: '2024-12-31',
  description: 'Led a team of 5 engineers building microservices.',
  location: 'San Francisco, CA',
  isCurrent: false,
};

export const TEST_EDUCATION = {
  institution: 'E2E University',
  degree: 'Bachelor of Science',
  fieldOfStudy: 'Computer Science',
  startDate: '2014-09-01',
  endDate: '2018-06-01',
};

export const TEST_EDUCATION_REAL = {
  institution: 'Federal University of Technology - Parana',
  degree: 'Technologist, Development of Information Systems',
  startDate: '2006-02-01',
  endDate: '2011-12-25',
  notes: 'Course Completion Work: Bidirectional Communication between Client and WEB Server Using Ajax Reverse.',
};

export const TEST_JOB_REAL = {
  company: 'InComm Payments',
  role: 'Senior Software Engineer',
  location: 'USA',
  startDate: '2025-09-01',
  isCurrent: true,
  employmentType: 'Full-time',
  responsibilities: 'Excited to deliver real contributions to the Software Engineering team, helping expand the company\'s business efficiently and making a strong impact in the finance industry.\n\nFrom digital wallets to online payments, we\'re delivering innovative point-of-sale solutions through the power of a single integration—for over 1,000 global brand partners at more than 525 points of retail distribution. Our payment solutions seamlessly and securely handle more than $50 billion in annual transaction volume.',
  achievements: 'Modernization of a huge main legacy app from jdk11 and spring 2.x to java 21 and spring 3.x\nreduced the support tickets and incidents from 30/month to 5/month and zero incidents',
};

export const TEST_SKILL = {
  name: 'TypeScript',
  category: 'Languages',
  proficiencyDepth: 4,
  yearsOfExperience: 5,
};

export const TEST_SKILL_ADD = {
  proficiencyDepth: 4,
  yearsOfExperience: 5,
  confidenceLevel: 'HIGH',
  visibility: 'public',
};

export const ROUTES = {
  login: 'login',
  register: 'register',
  dashboard: 'dashboard',
  profile: 'profile',
  skills: 'skills',
  exports: 'exports',
  linkedinAnalyzer: 'linkedin-analyzer',
  linkedinImport: 'linkedin-import',
  billing: 'billing',
  settings: 'settings',
  visitors: 'visitors',
  admin: 'admin',
  claim: 'claim',
  publicProfile: (slug: string) => `p/${slug}`,
};

export const API = {
  auth: {
    login: 'api/auth/login',
    register: 'api/auth/register',
    me: 'api/auth/me',
  },
  profiles: 'api/profiles',
  skills: {
    catalog: 'api/v1/skills/catalog',
    user: 'api/v1/skills/user',
  },
  exports: 'api/exports',
  billing: 'api/billing',
  linkedin: 'api/v1/linkedin',
  linkedinImport: {
    upload: 'api/v1/linkedin/import/upload',
    confirm: 'api/v1/linkedin/import/confirm',
    history: 'api/v1/linkedin/import/history',
  },
  visitors: {
    list: 'api/v1/visitors',
    stats: 'api/v1/visitors/stats',
    sessions: (visitorId: number) => `api/v1/visitors/${visitorId}/sessions`,
    sessionMessages: (sessionId: number) => `api/v1/visitors/sessions/${sessionId}/messages`,
    reveal: (visitorId: number) => `api/v1/visitors/${visitorId}/reveal`,
    identify: (slug: string) => `api/public/visitors/${slug}/identify`,
  },
  admin: {
    globalStats: 'api/admin/global-stats',
    accounts: 'api/admin/accounts',
    visitors: 'api/admin/visitors',
    visitorSessions: (visitorId: number) => `api/admin/visitors/${visitorId}/sessions`,
    sessionMessages: (sessionId: number) => `api/admin/sessions/${sessionId}/messages`,
  },
  settingsAi: 'api/settings/ai',
  publicProfile: (slug: string) => `api/public/profiles/${slug}`,
  publicChat: (slug: string) => `api/public/chat/${slug}/messages`,
};

export const TEST_PROJECT = {
  title: 'Launcher project',
  context: 'The main legacy workflow app used to create and launch new card projects',
  role: 'Tech lead BE java',
  teamSize: 4,
  techStack: ['Java', 'Spring Boot', 'Angular'],
  architectureType: 'Monolith',
  visibility: 'public',
};

export const ADMIN_USER = {
  email: 'admin@interview-me.dev',
  password: 'admin123',
};

// =====================================================================
// OAuth2 / Public API (Wave 21)
// =====================================================================

export const OAUTH2_TEST_SCOPES = {
  jobsRead: 'jobs:read',
  jobsWrite: 'jobs:write',
  applicationsRead: 'applications:read',
  applicationsWrite: 'applications:write',
  candidatesSearch: 'candidates:search',
  candidatesRead: 'candidates:read',
  profileRead: 'profile:read',
  profileWrite: 'profile:write',
  auditRead: 'audit:read',
} as const;

export const OAUTH2 = {
  tokenEndpoint: 'oauth2/token',
  apiClientsAdmin: 'api/v1/admin/api-clients',
  publicV1: {
    companies: (slug: string) => `api/public/v1/companies/${slug}`,
    jobs: 'api/public/v1/jobs',
    job: (id: number) => `api/public/v1/jobs/${id}`,
    jobApplications: (id: number) => `api/public/v1/jobs/${id}/applications`,
    applicationStatus: (id: number) => `api/public/v1/applications/${id}/status`,
    candidatesSearch: 'api/public/v1/candidates/search',
    candidate: (id: number) => `api/public/v1/candidates/${id}`,
    profileMe: 'api/public/v1/profile/me',
  },
  legacyPublic: {
    job: (slug: string) => `api/public/jobs/${slug}`,
    company: (slug: string) => `api/public/companies/${slug}`,
  },
} as const;

// =====================================================================
// Partner Provisioning API (Spec 041 — M2M professionals:provision)
// =====================================================================

export const PARTNER = {
  scope: 'professionals:provision',
  adminApiClients: 'api/v1/admin/api-clients',
  provision: 'api/public/v1/professionals',
  professional: (id: number) => `api/public/v1/professionals/${id}`,
  experiences: (id: number) => `api/public/v1/professionals/${id}/experiences`,
  skills: (id: number) => `api/public/v1/professionals/${id}/skills`,
  education: (id: number) => `api/public/v1/professionals/${id}/education`,
  certifications: (id: number) => `api/public/v1/professionals/${id}/certifications`,
  projects: (id: number, expId: number) =>
    `api/public/v1/professionals/${id}/experiences/${expId}/projects`,
  stories: (id: number, projId: number) =>
    `api/public/v1/professionals/${id}/projects/${projId}/stories`,
  claim: 'api/auth/claim',
} as const;

export const TEST_JOB_PAYLOAD = {
  title: 'Senior Backend Engineer',
  description: 'Build the OAuth2 public API.',
  requirements: 'Java 21, Spring Boot 3, REST.',
  benefits: 'Health insurance, remote.',
  location: 'Remote',
  workModel: 'REMOTE',
  salaryRange: 'USD 120k-180k',
  experienceLevel: 'SENIOR',
  requiredSkills: ['Java', 'Spring Boot'],
  niceToHaveSkills: ['Kafka', 'AWS'],
};


/** UI copy per locale, mirrored from src/frontend/src/locales/{en,pt-BR,es}/public-profile.json + legal.json. */
export const I18N_COPY = {
  en: { headings: ['Skills', 'Experience', 'Education'], chatCta: 'Start Chat', termsTitle: 'Terms of Use' },
  'pt-BR': { headings: ['Habilidades'], chatCta: 'Iniciar Chat', termsTitle: 'Termos de Uso' },
  es: {
    headings: ['Habilidades', 'Experiencia', 'Educación'],
    chatCta: 'Iniciar chat',
    termsTitle: 'Términos de Uso',
    termsVersionLine: /Versión \d+\.\d+/,
  },
} as const;
