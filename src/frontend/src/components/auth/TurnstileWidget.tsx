import { useEffect, useRef } from 'react';
import { Box } from '@mui/material';

/**
 * Cloudflare Turnstile widget — vanilla loader, no npm dep.
 *
 * Why vanilla and not @marsidev/react-turnstile? Saves ~5KB in the bundle
 * and avoids a transitive dep churn. Cloudflare's API is stable and small.
 *
 * Renders nothing if `siteKey` is empty (local dev with no key configured) —
 * the parent should treat that case as "captcha bypassed".
 *
 * PM feedback 2026-05-06 #6.
 */
interface TurnstileWidgetProps {
  siteKey: string;
  onVerify: (token: string) => void;
  onExpire?: () => void;
  onError?: () => void;
  testId?: string;
}

const SCRIPT_SRC = 'https://challenges.cloudflare.com/turnstile/v0/api.js';
const SCRIPT_ID = 'cf-turnstile-script';

declare global {
  interface Window {
    turnstile?: {
      render: (
        container: HTMLElement,
        options: {
          sitekey: string;
          callback?: (token: string) => void;
          'expired-callback'?: () => void;
          'error-callback'?: () => void;
          theme?: 'light' | 'dark' | 'auto';
        }
      ) => string;
      reset: (widgetId?: string) => void;
      remove: (widgetId: string) => void;
    };
  }
}

function ensureScriptLoaded(): Promise<void> {
  return new Promise((resolve, reject) => {
    if (typeof window === 'undefined') {
      reject(new Error('window unavailable'));
      return;
    }
    if (window.turnstile) {
      resolve();
      return;
    }
    const existing = document.getElementById(SCRIPT_ID) as HTMLScriptElement | null;
    if (existing) {
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => reject(new Error('script error')), { once: true });
      return;
    }
    const script = document.createElement('script');
    script.id = SCRIPT_ID;
    script.src = SCRIPT_SRC;
    script.async = true;
    script.defer = true;
    script.addEventListener('load', () => resolve(), { once: true });
    script.addEventListener('error', () => reject(new Error('script error')), { once: true });
    document.head.appendChild(script);
  });
}

export default function TurnstileWidget({
  siteKey,
  onVerify,
  onExpire,
  onError,
  testId = 'turnstile-widget',
}: TurnstileWidgetProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const widgetIdRef = useRef<string | null>(null);

  useEffect(() => {
    if (!siteKey) return;
    let cancelled = false;

    ensureScriptLoaded()
      .then(() => {
        if (cancelled || !containerRef.current || !window.turnstile) return;
        widgetIdRef.current = window.turnstile.render(containerRef.current, {
          sitekey: siteKey,
          callback: (token: string) => onVerify(token),
          'expired-callback': () => {
            if (onExpire) onExpire();
          },
          'error-callback': () => {
            if (onError) onError();
          },
        });
      })
      .catch(() => {
        if (onError) onError();
      });

    return () => {
      cancelled = true;
      if (widgetIdRef.current && window.turnstile) {
        try {
          window.turnstile.remove(widgetIdRef.current);
        } catch {
          // widget may already be unmounted; safe to ignore
        }
        widgetIdRef.current = null;
      }
    };
    // siteKey is the only meaningful input; callbacks are handled via stable
    // refs from the parent's state setters.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [siteKey]);

  if (!siteKey) return null;

  return (
    <Box
      ref={containerRef}
      data-testid={testId}
      sx={{ display: 'flex', justifyContent: 'center', mt: 2 }}
    />
  );
}
