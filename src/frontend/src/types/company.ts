export interface CompanyProfile {
  id: number;
  name: string;
  cnpj: string | null;
  website: string | null;
  sector: string | null;
  size: string | null;
  description: string | null;
  logoUrl: string | null;
  country: string | null;
  city: string | null;
  countries: string[] | null;
  active: boolean;
  createdAt: string;
  updatedAt: string;
  // Wave 27 — branding + custom AI agent name
  brandColor: string | null;
  heroImageUrl: string | null;
  tagline: string | null;
  agentName: string | null;
  // Wave 30 — public companySlug (frozen once a public job is live).
  slug?: string | null;
}

export interface CompanyRegistrationRequest {
  companyName: string;
  sector?: string;
  size?: string;
  website?: string;
  country?: string;
  city?: string;
  description?: string;
  adminName: string;
  email: string;
  password: string;
  /** Spec 039 — explicit Terms/Privacy acceptance (must be true). */
  termsAccepted: boolean;
  /** Spec 039 — locale recorded on the consent audit row. */
  locale?: string;
}

export interface CompanyRegistrationResponse {
  companyId: number;
  token: string;
  message: string;
}

export interface CompanyUpdateRequest {
  name: string;
  cnpj?: string;
  website?: string;
  sector?: string;
  size?: string;
  description?: string;
  logoUrl?: string;
  country?: string;
  city?: string;
  countries?: string[];
  // Wave 27 — branding + custom AI agent name
  brandColor?: string | null;
  heroImageUrl?: string | null;
  tagline?: string | null;
  agentName?: string | null;
  /**
   * Issue D (2026-05-06) — when true, the backend skips the WCAG AA
   * (4.5:1) contrast gate on brandColor (still rejects below the 1.5:1
   * hard floor). Only set true when the user has explicitly checked
   * "I understand the contrast risk and want to save anyway".
   */
  acknowledgeLowContrast?: boolean;
}

export interface CompanyDashboard {
  companyName: string;
  activeJobs: number;
  totalCandidates: number;
  profileViews: number;
}
