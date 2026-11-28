import axios from 'axios';
import i18n from '../i18n';
import { normalizeLocale } from '../constants/locales';

const apiClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: {
    'Content-Type': 'application/json'
  }
});

// Request interceptor — adds JWT token AND the user's i18n locale.
// Agent A: backend LocaleResolverService consumes Accept-Language as the
// fallback between profile.locale and company.locale, so the user's UI
// language toggle propagates into LLM-generated text (recommendations,
// chat replies, score reasoning).
apiClient.interceptors.request.use(
  (config) => {
    const token = localStorage.getItem('token');
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    const lang = normalizeLocale(i18n.language);
    config.headers['Accept-Language'] = lang;
    return config;
  },
  (error) => {
    return Promise.reject(error);
  }
);

// Response interceptor to handle 401 errors.
//
// Only auto-redirect to /login for SESSION-style 401s (an expired token on a
// protected endpoint). Auth endpoints (/auth/login, /auth/register) treat 401
// as a normal "wrong credentials" signal — the page that called them owns the
// error UI, and a full-page redirect there would wipe the error Alert before
// the user can read it.
apiClient.interceptors.response.use(
  (response) => response,
  (error) => {
    const url: string = error?.config?.url ?? '';
    const isAuthEndpoint = url.includes('/auth/login') || url.includes('/auth/register');
    if (error.response?.status === 401 && !isAuthEndpoint) {
      localStorage.removeItem('token');
      window.location.href = `${import.meta.env.BASE_URL}login`;
    }
    return Promise.reject(error);
  }
);

export default apiClient;
