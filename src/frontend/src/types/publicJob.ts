import type { HiringManagerPreview } from './hiringManager';

// Spec 029 / Wave 32 — Reverse Fit Score badge surfaced on the public
// job DTO. Backwards compatible: legacy v1.48.x payloads omit it
// → frontend treats it as null and hides the panel.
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
  missingFieldHints: string[];
}

export interface PublicJobPosting {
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
  requiredSkills: string[] | null;
  niceToHaveSkills: string[] | null;
  createdAt: string;
  companySlug?: string | null;
  companyName?: string | null;
  /** Wave 27 — denorm from Company for /jobs/:slug rendering. */
  companyBrandColor?: string | null;
  companyAgentName?: string | null;
  companyLogoUrl?: string | null;
  companyTagline?: string | null;
  companyHeroImageUrl?: string | null;
  // Spec 029 / Wave 32 — Reverse Fit Score raw fields. Backend persists,
  // panel renders them per-category. All optional.
  equityPctMin?: number | null;
  equityPctMax?: number | null;
  signingBonusDisclosed?: boolean | null;
  signingBonusAmount?: number | null;
  workRegime?: 'REMOTE' | 'HYBRID' | 'ONSITE' | null;
  timezoneOverlapHours?: number | null;
  travelPercent?: number | null;
  teamSize?: number | null;
  asyncSync?: 'ASYNC_FIRST' | 'SYNC_FIRST' | 'MIXED' | null;
  oncallExpectation?: 'NONE' | 'BUSINESS_HOURS' | 'ROTATION_24_7' | null;
  engPmRatio?: string | null;
  engProductRatio?: string | null;
  primaryStack?: string[] | null;
  secondaryStack?: string[] | null;
  interviewStagesCount?: number | null;
  interviewTotalHoursEstimate?: number | null;
  takehome?: boolean | null;
  takehomeHours?: number | null;
  // Spec 029 / Wave 32 — computed-on-read badge.
  transparencyBadge?: JobTransparencyBadge | null;
  /** Spec 030 / Wave 33 — embedded HM preview, null when unlinked. */
  hiringManager?: HiringManagerPreview | null;
}

export interface JobFitScore {
  overallScore: number;
  matchedSkills: string[];
  gapSkills: string[];
  recommendation: string;
}

export interface JobFitChatMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  timestamp: number;
}

export interface JobFitChatResponse {
  message: string;
  sessionToken: string;
  fitScore: JobFitScore | null;
  /**
   * Spec 038 — discriminator surfaced by the backend so the chat widgets can
   * tell apart a normal LLM-driven turn (`'LLM'`) from a graceful-fallback
   * degraded reply (`'DEGRADED_CHAT'`) returned when the LLM provider is
   * unavailable. Optional for back-compat with cached old responses.
   */
  source?: 'LLM' | 'DEGRADED_CHAT' | 'NO_PROFILE';
}

export interface JobFitChatRequest {
  message: string;
  sessionToken?: string | null;
  /** Spec 040 — client-minted token the consent gate is keyed by. */
  visitorToken?: string | null;
}
