import { useEffect, useRef, useState } from 'react';
import { jobPostingApi } from '../api/jobPostingApi';
import type {
  JobTransparencyBadge,
  ReverseFitFieldsPayload,
} from '../types/jobPosting';

/**
 * Spec 029 / Wave 32 — live Reverse Fit Score preview hook.
 *
 * <p>Backend-authoritative: posts the current form state to
 * {@code POST /api/v1/jobs/preview-transparency} on every input change
 * (debounced 300ms) and returns the deterministic badge. Drift-proof
 * by construction — frontend never re-implements the weights table.
 *
 * <p>The endpoint is stateless and cheap (≤50ns of math, no DB hit).
 * Calling it on every keystroke is intentional.
 *
 * <p>Failures (network, 401, 422 from cross-field validation) are
 * swallowed silently — the meter just doesn't update. The save path
 * surfaces the same fieldErrors via the form-level validation flow.
 */
export interface UseTransparencyScoreInput
    extends ReverseFitFieldsPayload {
  salaryMin?: number | null;
  salaryMax?: number | null;
  salaryCurrency?: string | null;
  salaryPublish?: boolean | null;
}

export function useTransparencyScore(
  input: UseTransparencyScoreInput,
  enabled: boolean = true,
  debounceMs: number = 300,
): JobTransparencyBadge | null {
  const [badge, setBadge] = useState<JobTransparencyBadge | null>(null);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const lastReqIdRef = useRef(0);

  // Stable serialization for the dependency array — re-fetch only when
  // a scored field actually changes value.
  const key = JSON.stringify(input);

  useEffect(() => {
    if (!enabled) return;
    if (timerRef.current) clearTimeout(timerRef.current);
    timerRef.current = setTimeout(() => {
      const reqId = ++lastReqIdRef.current;
      jobPostingApi
        .previewTransparency(input)
        .then((b) => {
          // Out-of-order guard: only commit if this request is still the latest.
          if (reqId === lastReqIdRef.current) {
            setBadge(b);
          }
        })
        .catch(() => {
          // Silent: see jsdoc above.
        });
    }, debounceMs);
    return () => {
      if (timerRef.current) clearTimeout(timerRef.current);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, enabled, debounceMs]);

  return badge;
}
