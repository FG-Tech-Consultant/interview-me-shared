// Wave 33 / Spec 030 — Public-facing HiringManager profile API client.
//
// Uses a separate axios instance (no JWT request interceptor, no
// 401-redirect response interceptor) — per im-implementer hard rule #3,
// public pages MUST NOT trip the global 401-to-/login flow when the
// candidate is anonymous.
import axios from 'axios';
import { attachUiLocale } from './uiLocale';
import type { PublicHiringManager } from '../types/hiringManager';

const publicClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(publicClient);

export const publicHiringManagerApi = {
  getBySlugs: async (
    companySlug: string,
    hmSlug: string,
  ): Promise<PublicHiringManager> => {
    const response = await publicClient.get<PublicHiringManager>(
      `/public/companies/${encodeURIComponent(companySlug)}/hiring-managers/${encodeURIComponent(hmSlug)}`,
    );
    return response.data;
  },
};
