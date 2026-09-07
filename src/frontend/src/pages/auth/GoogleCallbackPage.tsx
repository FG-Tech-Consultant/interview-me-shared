import { useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { Box, CircularProgress, Typography } from '@mui/material';
import { getCurrentUser } from '../../api/auth';

/**
 * Wave 26 (spec 018-google-oauth-signin) — bounce page that the backend
 * redirects to after a successful Google OIDC callback.
 *
 * <p>Flow:
 * <ol>
 *   <li>Backend (`GoogleAuthenticationSuccessHandler`) redirects here with
 *       <code>#token={jwt}&role={role}</code> in the URL fragment. Fragment
 *       (not query string) is used so the JWT never reaches nginx access logs
 *       or referer headers.</li>
 *   <li>This page reads <code>window.location.hash</code>, persists the token
 *       in <code>localStorage</code> (matching the email/password flow), and
 *       routes to the role-appropriate dashboard.</li>
 *   <li>2026-05-06 PM feedback #5 (gap A) — before going to /dashboard,
 *       check {@code GET /auth/me} for the {@code cpfRequired} flag. If
 *       true (Google-only candidate, no CPF on file) bounce to
 *       {@code /account/complete-profile}. COMPANY_ADMIN bypasses this
 *       check entirely (the gate doesn't apply to them).</li>
 *   <li>If the fragment is missing/malformed, redirect back to
 *       <code>/login?google_error=internal</code>.</li>
 * </ol>
 */
export default function GoogleCallbackPage() {
  const navigate = useNavigate();
  const { t } = useTranslation('auth');

  useEffect(() => {
    let cancelled = false;

    const run = async () => {
      const hash = window.location.hash || '';
      const params = new URLSearchParams(hash.startsWith('#') ? hash.slice(1) : hash);
      const token = params.get('token');
      const role = params.get('role') || 'USER';

      if (!token) {
        navigate('/login?google_error=internal', { replace: true });
        return;
      }

      localStorage.setItem('token', token);
      // Clear the hash so the JWT doesn't linger in the URL bar.
      if (window.history.replaceState) {
        window.history.replaceState(null, '', window.location.pathname);
      }

      // COMPANY_ADMIN bypasses the CPF gate entirely.
      if (role === 'COMPANY_ADMIN') {
        if (!cancelled) navigate('/company/dashboard', { replace: true });
        return;
      }

      // Candidate path — check the server-authoritative cpfRequired flag.
      // Network failure here falls back to /dashboard so we don't strand
      // the user; the in-app RequireCpf guard will catch the gap on the
      // next render.
      try {
        const me = await getCurrentUser();
        if (cancelled) return;
        if (me.cpfRequired) {
          navigate('/account/complete-profile', { replace: true });
        } else {
          navigate('/dashboard', { replace: true });
        }
      } catch {
        if (!cancelled) navigate('/dashboard', { replace: true });
      }
    };

    run();
    return () => {
      cancelled = true;
    };
  }, [navigate]);

  return (
    <Box
      sx={{
        minHeight: '100vh',
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        justifyContent: 'center',
        gap: 2,
      }}
      data-testid="google-callback-spinner"
    >
      <CircularProgress />
      <Typography variant="body1" color="text.secondary">
        {t('google.signingIn')}
      </Typography>
    </Box>
  );
}
