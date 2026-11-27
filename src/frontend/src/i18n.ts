import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import LanguageDetector from 'i18next-browser-languagedetector';

import commonEn from './locales/en/common.json';
import authEn from './locales/en/auth.json';
import profileEn from './locales/en/profile.json';
import skillsEn from './locales/en/skills.json';
import experienceEn from './locales/en/experience.json';
import billingEn from './locales/en/billing.json';
import exportsEn from './locales/en/exports.json';
import linkedinEn from './locales/en/linkedin.json';
import chatEn from './locales/en/chat.json';
import dashboardEn from './locales/en/dashboard.json';
import publicProfileEn from './locales/en/public-profile.json';
import errorsEn from './locales/en/errors.json';
import settingsEn from './locales/en/settings.json';
import visitorsEn from './locales/en/visitors.json';
import adminEn from './locales/en/admin.json';
import aiDashboardEn from './locales/en/aiDashboard.json';
import aiDashboardCostsEn from './locales/en/aiDashboardCosts.json';
import aiDashboardQualityEn from './locales/en/aiDashboardQuality.json';
import aiDashboardSecurityEn from './locales/en/aiDashboardSecurity.json';
import aboutEn from './locales/en/about.json';
import landingEn from './locales/en/landing.json';
import publicJobEn from './locales/en/public-job.json';
import recruiterContactEn from './locales/en/recruiter-contact.json';
import publicCompanyEn from './locales/en/public-company.json';
import companyEn from './locales/en/company.json';
import oauth2En from './locales/en/oauth2.json';
import locationEn from './locales/en/location.json';
import jobsEn from './locales/en/jobs.json';
import jobWizardEn from './locales/en/jobWizard.json';
import agentsEn from './locales/en/agents.json';
import reverseFitEn from './locales/en/reverseFit.json';
import linkedinDraftEn from './locales/en/linkedinDraft.json';
import hiringManagerEn from './locales/en/hiringManager.json';
import aiPromptsEn from './locales/en/aiPrompts.json';
import legalEn from './locales/en/legal.json';

import commonPtBR from './locales/pt-BR/common.json';
import authPtBR from './locales/pt-BR/auth.json';
import profilePtBR from './locales/pt-BR/profile.json';
import skillsPtBR from './locales/pt-BR/skills.json';
import experiencePtBR from './locales/pt-BR/experience.json';
import billingPtBR from './locales/pt-BR/billing.json';
import exportsPtBR from './locales/pt-BR/exports.json';
import linkedinPtBR from './locales/pt-BR/linkedin.json';
import chatPtBR from './locales/pt-BR/chat.json';
import dashboardPtBR from './locales/pt-BR/dashboard.json';
import publicProfilePtBR from './locales/pt-BR/public-profile.json';
import errorsPtBR from './locales/pt-BR/errors.json';
import settingsPtBR from './locales/pt-BR/settings.json';
import visitorsPtBR from './locales/pt-BR/visitors.json';
import adminPtBR from './locales/pt-BR/admin.json';
import aiDashboardPtBR from './locales/pt-BR/aiDashboard.json';
import aiDashboardCostsPtBR from './locales/pt-BR/aiDashboardCosts.json';
import aiDashboardQualityPtBR from './locales/pt-BR/aiDashboardQuality.json';
import aiDashboardSecurityPtBR from './locales/pt-BR/aiDashboardSecurity.json';
import aboutPtBR from './locales/pt-BR/about.json';
import landingPtBR from './locales/pt-BR/landing.json';
import publicJobPtBR from './locales/pt-BR/public-job.json';
import recruiterContactPtBR from './locales/pt-BR/recruiter-contact.json';
import publicCompanyPtBR from './locales/pt-BR/public-company.json';
import companyPtBR from './locales/pt-BR/company.json';
import oauth2PtBR from './locales/pt-BR/oauth2.json';
import locationPtBR from './locales/pt-BR/location.json';
import jobsPtBR from './locales/pt-BR/jobs.json';
import jobWizardPtBR from './locales/pt-BR/jobWizard.json';
import agentsPtBR from './locales/pt-BR/agents.json';
import reverseFitPtBR from './locales/pt-BR/reverseFit.json';
import linkedinDraftPtBR from './locales/pt-BR/linkedinDraft.json';
import hiringManagerPtBR from './locales/pt-BR/hiringManager.json';
import aiPromptsPtBR from './locales/pt-BR/aiPrompts.json';
import legalPtBR from './locales/pt-BR/legal.json';

const resources = {
  en: {
    aiDashboard: aiDashboardEn,
    aiDashboardCosts: aiDashboardCostsEn,
    aiDashboardQuality: aiDashboardQualityEn,
    aiDashboardSecurity: aiDashboardSecurityEn,
    common: commonEn,
    auth: authEn,
    profile: profileEn,
    skills: skillsEn,
    experience: experienceEn,
    billing: billingEn,
    exports: exportsEn,
    linkedin: linkedinEn,
    chat: chatEn,
    dashboard: dashboardEn,
    'public-profile': publicProfileEn,
    errors: errorsEn,
    settings: settingsEn,
    visitors: visitorsEn,
    admin: adminEn,
    about: aboutEn,
    landing: landingEn,
    'public-job': publicJobEn,
    'recruiter-contact': recruiterContactEn,
    'public-company': publicCompanyEn,
    company: companyEn,
    oauth2: oauth2En,
    location: locationEn,
    jobs: jobsEn,
    jobWizard: jobWizardEn,
    agents: agentsEn,
    reverseFit: reverseFitEn,
    linkedinDraft: linkedinDraftEn,
    hiringManager: hiringManagerEn,
    aiPrompts: aiPromptsEn,
    legal: legalEn,
  },
  'pt-BR': {
    aiDashboard: aiDashboardPtBR,
    aiDashboardCosts: aiDashboardCostsPtBR,
    aiDashboardQuality: aiDashboardQualityPtBR,
    aiDashboardSecurity: aiDashboardSecurityPtBR,
    common: commonPtBR,
    auth: authPtBR,
    profile: profilePtBR,
    skills: skillsPtBR,
    experience: experiencePtBR,
    billing: billingPtBR,
    exports: exportsPtBR,
    linkedin: linkedinPtBR,
    chat: chatPtBR,
    dashboard: dashboardPtBR,
    'public-profile': publicProfilePtBR,
    errors: errorsPtBR,
    settings: settingsPtBR,
    visitors: visitorsPtBR,
    admin: adminPtBR,
    about: aboutPtBR,
    landing: landingPtBR,
    'public-job': publicJobPtBR,
    'recruiter-contact': recruiterContactPtBR,
    'public-company': publicCompanyPtBR,
    company: companyPtBR,
    oauth2: oauth2PtBR,
    location: locationPtBR,
    jobs: jobsPtBR,
    jobWizard: jobWizardPtBR,
    agents: agentsPtBR,
    reverseFit: reverseFitPtBR,
    linkedinDraft: linkedinDraftPtBR,
    hiringManager: hiringManagerPtBR,
    aiPrompts: aiPromptsPtBR,
    legal: legalPtBR,
  },
};

i18n
  .use(LanguageDetector)
  .use(initReactI18next)
  .init({
    resources,
    fallbackLng: 'en',
    supportedLngs: ['en', 'pt-BR'],
    ns: [
      'aiDashboard',
      'aiDashboardCosts',
      'aiDashboardQuality',
      'aiDashboardSecurity',
      'common',
      'auth',
      'profile',
      'skills',
      'experience',
      'billing',
      'exports',
      'linkedin',
      'chat',
      'dashboard',
      'public-profile',
      'errors',
      'settings',
      'visitors',
      'admin',
      'about',
      'landing',
      'public-job',
      'recruiter-contact',
      'public-company',
      'company',
      'oauth2',
      'location',
      'jobs',
      'jobWizard',
      'agents',
      'reverseFit',
      'linkedinDraft',
      'hiringManager',
      'aiPrompts',
    ],
    defaultNS: 'common',
    detection: {
      order: ['localStorage', 'navigator'],
      lookupLocalStorage: 'i18nextLng',
      caches: ['localStorage'],
    },
    interpolation: {
      // React already escapes rendered strings; escaping here too showed "/" as "&#x2F;"
      // (Spec 057 dashboard dates and "Spec 039/040"). No t() output reaches dangerouslySetInnerHTML.
      escapeValue: false,
    },
    react: {
      useSuspense: false,
    },
  });

export default i18n;
