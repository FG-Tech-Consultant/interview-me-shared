// Wave 33 / Spec 030 — Hiring Manager profile types.

export type HiringManagerLinks = Partial<Record<
  'linkedin' | 'github' | 'twitter' | 'mastodon' | 'website' | 'x' | 'bluesky',
  string
>>;

export interface HiringManager {
  id: number;
  name: string;
  slug: string;
  photoUrl: string | null;
  bioMd: string | null;
  role: string | null;
  yearsInCompany: number | null;
  techStack: string[] | null;
  links: HiringManagerLinks | null;
  acceptsDirectMessages: boolean;
  companyId: number;
  createdAt: string;
  updatedAt: string;
}

/** Embedded preview on JobPosting responses. */
export interface HiringManagerPreview {
  id: number;
  slug: string;
  name: string;
  photoUrl: string | null;
  role: string | null;
}

export interface HiringManagerCreateRequest {
  name: string;
  slug?: string;
  photoUrl?: string;
  bioMd?: string;
  role?: string;
  yearsInCompany?: number;
  techStack?: string[];
  links?: HiringManagerLinks;
  acceptsDirectMessages?: boolean;
  companyId?: number;
}

export interface HiringManagerUpdateRequest {
  name?: string;
  slug?: string;
  photoUrl?: string;
  bioMd?: string;
  role?: string;
  yearsInCompany?: number;
  techStack?: string[];
  links?: HiringManagerLinks;
  acceptsDirectMessages?: boolean;
}

/** Public-facing HM response — privacy-stripped. */
export interface PublicHiringManager {
  name: string;
  slug: string;
  photoUrl: string | null;
  bioMd: string | null;
  role: string | null;
  yearsInCompany: number | null;
  techStack: string[] | null;
  links: HiringManagerLinks | null;
  acceptsDirectMessages: boolean;
  company: {
    slug: string;
    name: string;
    logoUrl: string | null;
    brandColor: string | null;
  };
  openJobs: Array<{
    slug: string;
    companySlug: string;
    title: string;
    location: string | null;
    workModel: string | null;
  }>;
}
