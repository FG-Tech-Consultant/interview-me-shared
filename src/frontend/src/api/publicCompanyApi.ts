import axios from 'axios';
import { attachUiLocale } from './uiLocale';
import type { PublicCompanyResponse } from '../types/publicCompany';

const publicClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(publicClient);

export const publicCompanyApi = {
  getBySlug: async (slug: string): Promise<PublicCompanyResponse> => {
    const response = await publicClient.get<PublicCompanyResponse>(`/public/companies/${slug}`);
    return response.data;
  },
};
