/**
 * Spec 040 — shared consent state for the anonymous JobFit surfaces (the
 * floating chat widget AND the "Test my fit" wizard). Both hit the gated
 * `/api/public/jobs/{slug}/chat` endpoint, so they share ONE client-minted
 * visitor token per job slug — consent recorded from either surface unlocks the
 * other in the same browser session.
 */

const visitorKey = (slug: string) => `jobfit_visitor_${slug}`;
const consentKey = (slug: string) => `jobfit_consent_${slug}`;

/** Stable per-visitor token minted up front (JobFit has no identify step). */
export function getOrCreateJobFitVisitor(slug: string): string {
  try {
    const existing = sessionStorage.getItem(visitorKey(slug));
    if (existing) return existing;
    const token =
      typeof crypto !== 'undefined' && crypto.randomUUID
        ? crypto.randomUUID()
        : `v-${Date.now()}-${Math.random().toString(36).slice(2)}`;
    sessionStorage.setItem(visitorKey(slug), token);
    return token;
  } catch {
    return `v-${Date.now()}`;
  }
}

export function hasJobFitConsent(slug: string): boolean {
  try {
    return !!sessionStorage.getItem(consentKey(slug));
  } catch {
    return false;
  }
}

export function markJobFitConsent(slug: string): void {
  try {
    sessionStorage.setItem(consentKey(slug), '1');
  } catch {
    // sessionStorage unavailable — consent still recorded server-side
  }
}
