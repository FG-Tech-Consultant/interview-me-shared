import apiClient from './client';

export type ReindexScope = 'ALL' | 'PROFILE' | 'JOB_POSTING';
export type ReindexStatus = 'RUNNING' | 'COMPLETED' | 'FAILED';

export interface ReindexCounts {
  profiles: number;
  skills: number;
  jobs: number;
  education: number;
  projects: number;
  stories: number;
  jobPostings: number;
  errors: number;
}

export interface ReindexJob {
  id: string;
  scope: ReindexScope;
  targetId: number | null;
  requestedByUserId: number | null;
  status: ReindexStatus;
  startedAt: string | null;
  finishedAt: string | null;
  error: string | null;
  counts: ReindexCounts;
}

/**
 * ADMIN-only RAG reindex controls. Every POST kicks off an async job and
 * returns its initial state; poll {@link listJobs}/{@link getJob} for progress.
 */
export const indexingApi = {
  reindexAll: async (): Promise<ReindexJob> => {
    const { data } = await apiClient.post<ReindexJob>('admin/indexing/reindex/all');
    return data;
  },
  reindexProfile: async (profileId: number): Promise<ReindexJob> => {
    const { data } = await apiClient.post<ReindexJob>(`admin/indexing/reindex/profile/${profileId}`);
    return data;
  },
  reindexJobPosting: async (jobPostingId: number): Promise<ReindexJob> => {
    const { data } = await apiClient.post<ReindexJob>(`admin/indexing/reindex/job-posting/${jobPostingId}`);
    return data;
  },
  listJobs: async (): Promise<ReindexJob[]> => {
    const { data } = await apiClient.get<{ jobs: ReindexJob[] }>('admin/indexing/reindex/jobs');
    return data.jobs;
  },
  getJob: async (jobId: string): Promise<ReindexJob> => {
    const { data } = await apiClient.get<ReindexJob>(`admin/indexing/reindex/jobs/${jobId}`);
    return data;
  },
};
