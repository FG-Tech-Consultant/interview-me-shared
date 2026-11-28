import axios from 'axios';
import { normalizeLocale } from '../constants/locales';

/**
 * Spec 061 follow-up — when the signed-in owner switches UI language, store it on their
 * profile (`PUT /api/profiles/me/locale`) so owner-facing output that has no request of its
 * own (e-mails to the owner) follows the language they picked.
 *
 * Fire-and-forget and deliberately NOT through `apiClient`: its 401 interceptor redirects to
 * /login, and a stale token must never bounce a visitor off a public page just because they
 * changed language. Anonymous visitors (no token) send nothing — their language travels on
 * every request as Accept-Language.
 */
export function syncOwnerLocale(language: string): void {
  const token = localStorage.getItem('token');
  if (!token) return;
  const locale = normalizeLocale(language);
  axios
    .put(
      `${import.meta.env.BASE_URL}api/profiles/me/locale`,
      { locale },
      {
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json',
          'Accept-Language': locale,
        },
      },
    )
    .catch(() => {
      // Best effort: the UI language is already switched locally; the next switch retries.
    });
}
