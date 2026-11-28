import type { AxiosInstance } from 'axios';
import i18n from '../i18n';
import { normalizeLocale } from '../constants/locales';

/**
 * The backend LocaleResolverService reads Accept-Language to localize copy and
 * LLM output. The browser's own header reflects the OS language, not the UI
 * language the user picked, so every client that talks to our API sends the
 * active UI locale (en | pt-BR | es) explicitly.
 */
export function uiLocaleHeader(): { 'Accept-Language': string } {
  return { 'Accept-Language': normalizeLocale(i18n.language) };
}

/** Adds the UI-locale Accept-Language header to every request of an axios instance. */
export function attachUiLocale(instance: AxiosInstance): AxiosInstance {
  instance.interceptors.request.use((config) => {
    config.headers['Accept-Language'] = normalizeLocale(i18n.language);
    return config;
  });
  return instance;
}
