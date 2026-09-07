// Wave 31 — shared constants for the job-creation wizard.

export const ROLE_FAMILIES = [
  'Backend',
  'Frontend',
  'Full-stack',
  'DevOps',
  'Data',
  'ML',
  'PM',
  'Design',
  'QA',
  'Mobile',
  'Other',
] as const;

export const SENIORITY_LEVELS = [
  'Junior',
  'Mid',
  'Senior',
  'Lead',
  'Principal',
  'Staff',
  'Architect',
] as const;

export const WORK_MODELS = ['Remote', 'Hybrid', 'On-site'] as const;

export const SEED_CONTEXT_MAX = 2000;
export const SEED_CONTEXT_WARN_AT = 1800;

// Top-30 country → default currency map (covers 90%+ of usage; user can
// override via the dropdown in step 4).
export const COUNTRY_TO_CURRENCY: Record<string, string> = {
  BR: 'BRL', US: 'USD', GB: 'GBP', CA: 'CAD', AU: 'AUD',
  DE: 'EUR', FR: 'EUR', IT: 'EUR', ES: 'EUR', NL: 'EUR',
  PT: 'EUR', IE: 'EUR', BE: 'EUR', AT: 'EUR', FI: 'EUR',
  GR: 'EUR', LU: 'EUR', SK: 'EUR', SI: 'EUR', LT: 'EUR',
  CH: 'CHF', SE: 'SEK', NO: 'NOK', DK: 'DKK', PL: 'PLN',
  IN: 'INR', JP: 'JPY', CN: 'CNY', MX: 'MXN', AR: 'ARS',
};

export const COMMON_CURRENCIES = [
  'USD', 'EUR', 'BRL', 'GBP', 'CAD', 'AUD', 'CHF', 'JPY',
  'INR', 'MXN', 'SEK', 'NOK',
];

export function currencyFromCountry(iso2?: string | null): string {
  if (!iso2) return 'USD';
  return COUNTRY_TO_CURRENCY[iso2.toUpperCase()] ?? 'USD';
}
