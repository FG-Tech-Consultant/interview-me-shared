// Spec 029 / Wave 32 — Reverse Fit Score transparency enums.
export type WorkRegime = 'REMOTE' | 'HYBRID' | 'ONSITE';
export type AsyncSync = 'ASYNC_FIRST' | 'SYNC_FIRST' | 'MIXED';
export type OncallExpectation = 'NONE' | 'BUSINESS_HOURS' | 'ROTATION_24_7';

// Spec 030 / Wave 33 — Hiring Manager preview embedded on responses.
import type { HiringManagerPreview } from './hiringManager';

export interface JobPosting {
  id: number;
  title: string;
  slug: string;
  description: string;
  requirements: string | null;
  benefits: string | null;
  location: string | null;
  workModel: string | null;
  salaryRange: string | null;
  experienceLevel: string | null;
  status: string;
  requiredSkills: string[];
  niceToHaveSkills: string[];
  createdAt: string;
  // Wave 30 — canonical URL hierarchy + structured location fields.
  companySlug?: string | null;
  countryIso2?: string | null;
  admin1Code?: string | null;
  cityGeonamesId?: number | null;
  latitude?: number | null;
  longitude?: number | null;
  // Wave 31 — wizard structured fields.
  roleFamily?: string | null;
  seniority?: string | null;
  salaryCurrency?: string | null;
  salaryMin?: number | null;
  salaryMax?: number | null;
  salaryPublish?: boolean | null;
  // Spec 029 / Wave 32 — Reverse Fit Score transparency fields.
  // All optional; legacy jobs read back null.
  equityPctMin?: number | null;
  equityPctMax?: number | null;
  signingBonusDisclosed?: boolean | null;
  signingBonusAmount?: number | null;
  workRegime?: WorkRegime | null;
  timezoneOverlapHours?: number | null;
  travelPercent?: number | null;
  teamSize?: number | null;
  asyncSync?: AsyncSync | null;
  oncallExpectation?: OncallExpectation | null;
  engPmRatio?: string | null;
  engProductRatio?: string | null;
  primaryStack?: string[] | null;
  secondaryStack?: string[] | null;
  interviewStagesCount?: number | null;
  interviewTotalHoursEstimate?: number | null;
  takehome?: boolean | null;
  takehomeHours?: number | null;
  // Spec 030 / Wave 33 — Hiring Manager linkage.
  hiringManager?: HiringManagerPreview | null;
}

// Spec 029 / Wave 32 — Reverse Fit Score badge (computed-on-read, returned
// by GET /api/public/jobs/{slug} and POST /api/v1/jobs/preview-transparency).
export interface JobTransparencyBadge {
  score: number;                // 0–100
  isTransparent: boolean;       // score >= 80
  disclosedFieldCount: number;  // gate panel render: ≥6 to show
  categoryBreakdown: {
    compensation: number;
    regime: number;
    culture: number;
    stack: number;
    process: number;
  };
  hiddenByEmployerCategories: string[];
  missingFieldHints: string[];  // top-3 highest-weight missing fields
}

// Spec 029 — additive Reverse Fit Score transparency fields shared by
// Create + Update payloads. All optional; legacy callers omit them.
export interface ReverseFitFieldsPayload {
  equityPctMin?: number | null;
  equityPctMax?: number | null;
  signingBonusDisclosed?: boolean | null;
  signingBonusAmount?: number | null;
  workRegime?: WorkRegime | null;
  timezoneOverlapHours?: number | null;
  travelPercent?: number | null;
  teamSize?: number | null;
  asyncSync?: AsyncSync | null;
  oncallExpectation?: OncallExpectation | null;
  engPmRatio?: string | null;
  engProductRatio?: string | null;
  primaryStack?: string[] | null;
  secondaryStack?: string[] | null;
  interviewStagesCount?: number | null;
  interviewTotalHoursEstimate?: number | null;
  takehome?: boolean | null;
  takehomeHours?: number | null;
}

export interface CreateJobPostingRequest extends ReverseFitFieldsPayload {
  title: string;
  description: string;
  requirements?: string;
  benefits?: string;
  location?: string;
  workModel?: string;
  salaryRange?: string;
  experienceLevel?: string;
  requiredSkills?: string[];
  niceToHaveSkills?: string[];
  // Wave 31
  roleFamily?: string;
  seniority?: string;
  salaryCurrency?: string;
  salaryMin?: number;
  salaryMax?: number;
  salaryPublish?: boolean;
  // Spec 030 — link to a HiringManager at create time (optional).
  hiringManagerId?: number;
}

export interface UpdateJobPostingRequest extends ReverseFitFieldsPayload {
  title?: string;
  description?: string;
  requirements?: string;
  benefits?: string;
  location?: string;
  workModel?: string;
  salaryRange?: string;
  experienceLevel?: string;
  status?: string;
  requiredSkills?: string[];
  niceToHaveSkills?: string[];
  // Wave 31
  roleFamily?: string;
  seniority?: string;
  salaryCurrency?: string;
  salaryMin?: number;
  salaryMax?: number;
  salaryPublish?: boolean;
  // Spec 030 — null = no change; 0 = explicit unlink; >0 = link to HM.
  hiringManagerId?: number;
}

export interface AiJobDescriptionRequest {
  title: string;
  experienceLevel?: string;
  workModel?: string;
  requiredSkills?: string[];
  additionalContext?: string;
  // Wave 31
  seedContext?: string;
  roleFamily?: string;
  seniority?: string;
  countryIso2?: string;
  admin1Code?: string;
  salaryCurrency?: string;
  salaryMin?: number;
  salaryMax?: number;
  // Explicit output language picked by the recruiter in the wizard.
  // Overrides backend LocaleResolverService default (which falls back to 'en'
  // when company.locale is null — Fernando 2026-05-08 fix).
  outputLocale?: 'pt-BR' | 'en' | 'es';
}

export interface AiJobDescriptionResponse {
  description: string;
  requirements: string;
  benefits: string;
  suggestedSkills: string[];
  suggestedNiceToHave: string[];
}

// Wave 31 — salary suggestion request/response.
export interface SalarySuggestRequest {
  roleFamily: string;
  seniority: string;
  countryIso2: string;
  admin1Code?: string;
  workModel: string;
  currency?: string;
}

export type SalarySuggestionSource = 'LLM' | 'FALLBACK' | 'INTERNAL_BENCHMARK';

export interface SalarySuggestion {
  currency: string | null;
  min: number | null;
  max: number | null;
  source: SalarySuggestionSource;
  reasoning: string | null;
  generatedAt: string;
  fromCache: boolean;
}
