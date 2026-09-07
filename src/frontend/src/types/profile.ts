export interface Profile {
  id: number;
  tenantId: number;
  userId: number;
  fullName: string;
  headline: string | null;
  summary: string | null;
  /** Spec 051 — agent-only context, never rendered on the public profile. */
  beyondWork: string | null;
  location: string | null;
  languages: string[];
  professionalLinks: Record<string, string>;
  careerPreferences: Record<string, unknown>;
  defaultVisibility: string;
  slug: string | null;
  slugChangeCount: number;
  viewCount: number;
  version: number;
  createdAt: string;
  updatedAt: string;
  agentName: string | null;
  // 2026-05-06 PM feedback (Profile Info CPF) — formatted CPF
  // ("123.456.789-00") when the requesting user owns the profile;
  // null when reading another user's profile (LGPD guard) or when
  // a legacy user has no CPF on file.
  cpf: string | null;
  jobs: JobExperience[];
  education: Education[];
}

export interface JobExperience {
  id: number;
  tenantId: number;
  profileId: number;
  company: string;
  role: string;
  startDate: string;
  endDate: string | null;
  isCurrent: boolean;
  location: string | null;
  employmentType: string | null;
  responsibilities: string | null;
  achievements: string | null;
  techStack: string | null;
  metrics: Record<string, unknown>;
  workLanguage: string | null;
  visibility: string;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface Education {
  id: number;
  tenantId: number;
  profileId: number;
  degree: string;
  institution: string;
  startDate: string | null;
  endDate: string;
  fieldOfStudy: string | null;
  gpa: string | null;
  notes: string | null;
  visibility: string;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface CreateProfileRequest {
  fullName: string;
  headline?: string;
  summary?: string;
  beyondWork?: string;
  location?: string;
  languages?: string[];
  professionalLinks?: Record<string, string>;
  careerPreferences?: Record<string, unknown>;
  defaultVisibility?: string;
}

export interface UpdateProfileRequest {
  fullName: string;
  headline?: string;
  summary?: string;
  beyondWork?: string;
  location?: string;
  languages?: string[];
  professionalLinks?: Record<string, string>;
  careerPreferences?: Record<string, unknown>;
  defaultVisibility?: string;
  agentName?: string | null;
  version: number;
}

export interface CreateJobExperienceRequest {
  company: string;
  role: string;
  startDate: string;
  endDate?: string;
  isCurrent?: boolean;
  location?: string;
  employmentType?: string;
  responsibilities?: string;
  achievements?: string;
  techStack?: string;
  metrics?: Record<string, unknown>;
  workLanguage?: string;
  visibility?: string;
}

export interface UpdateJobExperienceRequest {
  company: string;
  role: string;
  startDate: string;
  endDate?: string;
  isCurrent?: boolean;
  location?: string;
  employmentType?: string;
  responsibilities?: string;
  achievements?: string;
  techStack?: string;
  metrics?: Record<string, unknown>;
  workLanguage?: string;
  visibility?: string;
  version: number;
}

export interface CreateEducationRequest {
  degree: string;
  institution: string;
  startDate?: string;
  endDate: string;
  fieldOfStudy?: string;
  gpa?: string;
  notes?: string;
  visibility?: string;
}

export interface UpdateEducationRequest {
  degree: string;
  institution: string;
  startDate?: string;
  endDate: string;
  fieldOfStudy?: string;
  gpa?: string;
  notes?: string;
  visibility?: string;
  version: number;
}
