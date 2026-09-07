import apiClient from './client';

export type AiPromptSlot =
  // Recruiter-side (original)
  | 'JOB_DESCRIPTION'
  | 'SALARY_EXPLAINER'
  | 'FIT_CHAT_PERSONA'
  | 'AGENT_DISAMBIGUATION'
  | 'LINKEDIN_POST_DRAFT'
  | 'COLD_OUTREACH'
  // Career-assistant / candidate-side (Wave 40)
  | 'LINKEDIN_PROFILE_SCORER'
  | 'CAREER_POSITIONING'
  | 'CAREER_HEADLINE'
  | 'CAREER_ABOUT'
  | 'CAREER_EXPERIENCE_REWRITE'
  | 'CAREER_KEYWORDS_ATS'
  | 'CAREER_FEATURED_CASES'
  | 'CAREER_BANNER_PROMPTS'
  | 'CAREER_CV_BUILDER'
  | 'CAREER_OUTREACH'
  | 'CAREER_INTERVIEW_PREP'
  | 'CAREER_CONTENT_STRATEGY'
  | 'CAREER_GUARDIAN';

export interface AiPromptSlotSummary {
  slot: AiPromptSlot;
  customized: boolean;
  updatedAt: string | null;
  promptLength: number;
}

export interface AiPromptDetail {
  slot: AiPromptSlot;
  defaultPrompt: string;
  overridePrompt: string | null;
  updatedAt: string | null;
  updatedBy: number | null;
}

export const aiPromptsApi = {
  list: async (): Promise<AiPromptSlotSummary[]> => {
    const { data } = await apiClient.get<AiPromptSlotSummary[]>('v1/ai-prompts');
    return data;
  },
  get: async (slot: AiPromptSlot): Promise<AiPromptDetail> => {
    const { data } = await apiClient.get<AiPromptDetail>(`v1/ai-prompts/${slot}`);
    return data;
  },
  save: async (slot: AiPromptSlot, promptText: string): Promise<AiPromptDetail> => {
    const { data } = await apiClient.put<AiPromptDetail>(`v1/ai-prompts/${slot}`, {
      promptText,
    });
    return data;
  },
  reset: async (slot: AiPromptSlot): Promise<void> => {
    await apiClient.delete(`v1/ai-prompts/${slot}`);
  },
};
