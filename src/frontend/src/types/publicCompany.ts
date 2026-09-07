import type { PublicJobPosting } from './publicJob';

export interface PublicCompanyResponse {
  slug: string;
  name: string;
  website: string | null;
  sector: string | null;
  size: string | null;
  description: string | null;
  logoUrl: string | null;
  country: string | null;
  city: string | null;
  countries: string[];
  activeJobs: PublicJobPosting[];
  // Wave 27 — branding + agent name
  brandColor: string | null;
  heroImageUrl: string | null;
  tagline: string | null;
  agentName: string | null;
}
