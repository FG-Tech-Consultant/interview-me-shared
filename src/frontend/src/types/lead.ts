export type ApplicationStatus =
  | 'ONBOARDING'
  | 'SUBMITTED'
  | 'UNDER_REVIEW'
  | 'SHORTLISTED'
  | 'REJECTED'
  | 'WITHDRAWN';

export type ApplicationSource = 'CHATBOT' | 'LINKEDIN_IMPORT' | 'DIRECT';

export interface LeadChatMessage {
  id: number;
  role: 'USER' | 'ASSISTANT' | 'SYSTEM';
  content: string;
  createdAt: string;
}

export interface Lead {
  id: number;
  jobPostingId: number;
  jobTitle: string | null;
  jobSlug: string | null;
  candidateName: string;
  candidateEmail: string;
  status: ApplicationStatus;
  source: ApplicationSource;
  fitScore: number | null;
  matchedSkills: string[] | null;
  gapSkills: string[] | null;
  phone: string | null;
  linkedin: string | null;
  otherLinks: string[] | null;
  notes: string | null;
  chatSessionToken: string | null;
  createdAt: string;
  updatedAt: string;
}
