// Wave 31 — accumulated state across the 5-step job-creation wizard.

import { normalizeLocale, type UiLocale } from '../../constants/locales';

export interface WizardState {
  // Step 1
  title: string;
  seedContext: string;
  outputLocale: UiLocale;
  // Step 2
  roleFamily: string;
  seniority: string;
  // Step 3
  locationDisplay: string;
  countryIso2: string;
  admin1Code: string;
  workModel: string;
  openToRelocation: boolean;
  // Step 4
  salaryCurrency: string;
  salaryMin: number | null;
  salaryMax: number | null;
  salaryPublish: boolean;
  salaryReasoning: string;
  // Step 5
  description: string;
  requirements: string;
  benefits: string;
  requiredSkills: string[];
  niceToHaveSkills: string[];
}

export const INITIAL_WIZARD_STATE: WizardState = {
  title: '',
  seedContext: '',
  outputLocale: normalizeLocale(typeof navigator !== 'undefined' ? navigator.language : undefined),
  roleFamily: '',
  seniority: '',
  locationDisplay: '',
  countryIso2: '',
  admin1Code: '',
  workModel: '',
  openToRelocation: false,
  salaryCurrency: '',
  salaryMin: null,
  salaryMax: null,
  salaryPublish: true,
  salaryReasoning: '',
  description: '',
  requirements: '',
  benefits: '',
  requiredSkills: [],
  niceToHaveSkills: [],
};
