/**
 * UI locales supported by the frontend. Single source of truth for i18n.ts,
 * the language selectors, the ?lang= override and the locale-derived defaults
 * sent to the backend (Accept-Language, outputLocale, draft language, …).
 */
export const SUPPORTED_LOCALES = ['en', 'pt-BR', 'es'] as const;

export type UiLocale = (typeof SUPPORTED_LOCALES)[number];

export const DEFAULT_LOCALE: UiLocale = 'en';

/**
 * Maps any BCP-47-ish tag to a supported UI locale: `pt`, `pt-PT`, `pt_br` → `pt-BR`;
 * `es`, `es-MX`, `es-419` → `es`; `en-*` and anything unknown → `en`.
 */
export function normalizeLocale(tag: string | null | undefined): UiLocale {
  const lower = (tag ?? '').trim().toLowerCase().replace('_', '-');
  if (lower.startsWith('pt')) return 'pt-BR';
  if (lower === 'es' || lower.startsWith('es-')) return 'es';
  return DEFAULT_LOCALE;
}

/** Intl/Date locale tag for formatting dates and numbers in the current UI locale. */
export function intlLocale(tag: string | null | undefined): string {
  switch (normalizeLocale(tag)) {
    case 'pt-BR':
      return 'pt-BR';
    case 'es':
      return 'es';
    default:
      return 'en-US';
  }
}
