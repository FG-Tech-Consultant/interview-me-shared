import axios from 'axios';
import { attachUiLocale } from './uiLocale';

const baseClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(baseClient);

export type LocationType = 'city' | 'admin1' | 'country';

export interface LocationAutocompleteResult {
  type: LocationType;
  geonamesId: number | null;
  name: string;
  asciiName: string;
  admin1Code: string | null;
  admin1Name: string | null;
  countryIso2: string;
  countryName: string;
  population: number | null;
  latitude: number | null;
  longitude: number | null;
  displayLabel: string;
}

export const locationApi = {
  autocomplete: async (
    q: string,
    type: LocationType = 'city',
    country?: string,
    limit = 10
  ): Promise<LocationAutocompleteResult[]> => {
    const params: Record<string, string | number> = { q, type, limit };
    if (country) params.country = country;
    const { data } = await baseClient.get<{ results: LocationAutocompleteResult[] }>(
      '/v1/locations/autocomplete',
      { params }
    );
    return data.results;
  },
};
