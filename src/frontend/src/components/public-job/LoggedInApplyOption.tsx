import { useEffect, useState } from 'react';
import axios from 'axios';
import { attachUiLocale } from '../../api/uiLocale';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { Box, Button, Typography, CircularProgress, Alert } from '@mui/material';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import { applicationApi } from '../../api/applicationApi';

/**
 * Bug fix 2026-05-09 — when a logged-in candidate clicks Apply on the public
 * job page, the JobApplyDialog used to only offer Register / Login. The
 * existing session was discarded and the user was forced through the
 * applyTo=:slug round-trip just to land back on the same job they were
 * already authenticated for. The application was never created and the
 * recruiter was never notified.
 *
 * This component is rendered at the top of JobApplyDialog when (and only
 * when) the visitor has a JWT in localStorage AND `/auth/me` confirms the
 * USER role (candidate). It bypasses the auth round-trip and POSTs directly
 * to /v1/jobs/{slug}/apply. The backend (AuthenticatedApplicationController)
 * is idempotent — re-applying returns alreadyExisted=true.
 *
 * For COMPANY_ADMIN / ADMIN visitors and anonymous visitors this component
 * renders nothing, so the legacy Register / Login CTAs remain the only
 * options (they have no candidate profile to apply with).
 *
 * Auth detection mirrors JobFitFromProfileBanner: a soft-auth axios client
 * that does NOT trigger the apiClient interceptor's 401 → /login redirect,
 * so an expired token simply degrades to anonymous CTAs.
 */

interface Props {
  jobSlug: string;
  onApplied: (alreadyExisted: boolean) => void;
}

const softAuthClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(softAuthClient);

type AuthState = 'unknown' | 'anonymous' | 'authed-candidate' | 'authed-other';

export default function LoggedInApplyOption({ jobSlug, onApplied }: Props) {
  const { t } = useTranslation('public-job');
  const navigate = useNavigate();
  const [authState, setAuthState] = useState<AuthState>('unknown');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const token = localStorage.getItem('token');
    if (!token) {
      setAuthState('anonymous');
      return;
    }
    let cancelled = false;
    softAuthClient
      .get<{ role: string }>('/auth/me', { headers: { Authorization: `Bearer ${token}` } })
      .then((res) => {
        if (cancelled) return;
        setAuthState(res.data.role === 'USER' ? 'authed-candidate' : 'authed-other');
      })
      .catch(() => { if (!cancelled) setAuthState('anonymous'); });
    return () => { cancelled = true; };
  }, []);

  if (authState !== 'authed-candidate') return null;

  const handleApply = async () => {
    setSubmitting(true);
    setError(null);
    try {
      const app = await applicationApi.applyToJob(jobSlug);
      onApplied(app.alreadyExisted);
      // Reload the public job route with the applied banner flag so the
      // user lands on the same toast experience used by the post-login
      // applyTo=:slug round-trip (LoginPage navigates the same way).
      navigate(`/jobs/${app.jobSlug}?applied=${app.alreadyExisted ? 'existing' : 'new'}`);
    } catch (err: unknown) {
      const status = (err as { response?: { status?: number } })?.response?.status;
      if (status === 404) {
        setError(t('apply.loggedIn.errorJobNotFound'));
      } else {
        setError(t('apply.loggedIn.errorGeneric'));
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Box data-testid="job-apply-with-profile-block" sx={{ mb: 1 }}>
      <Button
        variant="contained"
        color="primary"
        size="large"
        fullWidth
        startIcon={submitting ? <CircularProgress size={20} color="inherit" /> : <HowToRegIcon />}
        onClick={handleApply}
        disabled={submitting}
        data-testid="job-apply-with-profile-cta"
      >
        {submitting ? t('apply.loggedIn.submitting') : t('apply.loggedIn.cta')}
      </Button>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5, ml: 1 }}>
        {t('apply.loggedIn.help')}
      </Typography>
      {error && (
        <Alert severity="error" sx={{ mt: 1 }} data-testid="job-apply-with-profile-error">
          {error}
        </Alert>
      )}
    </Box>
  );
}
