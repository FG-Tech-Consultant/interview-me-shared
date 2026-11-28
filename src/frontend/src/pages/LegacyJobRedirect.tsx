import React from 'react';
import { Navigate, useParams } from 'react-router-dom';
import axios from 'axios';
import { attachUiLocale } from '../api/uiLocale';
import { useTranslation } from 'react-i18next';
import { Box, CircularProgress, Typography } from '@mui/material';

/**
 * Wave 30 — legacy single-segment /jobs/:legacySlug route.
 *
 * Calls GET /api/public/jobs/{slug}/resolve to translate the old slug
 * into canonical (companySlug, jobSlug) — covers both the live job
 * table (jobs not yet renamed since Wave 30) and the slug_history
 * alias table (renamed within 30d TTL).
 *
 * Per AGENTS.md soft-auth probe rule: separate axios instance, NOT the
 * 401-redirecting global apiClient — public visitors with expired
 * tokens must not bounce off the public job page.
 */
const softClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(softClient);

const LegacyJobRedirect: React.FC = () => {
  const { legacySlug } = useParams<{ legacySlug: string }>();
  const { t } = useTranslation('public-job');
  const [target, setTarget] = React.useState<string | null>(null);
  const [notFound, setNotFound] = React.useState(false);

  React.useEffect(() => {
    if (!legacySlug) return;
    softClient
      .get<{ companySlug: string; jobSlug: string }>(`/public/jobs/${legacySlug}/resolve`)
      .then(({ data }) => {
        // React Router with basename="/interviewme-app" auto-prepends; the `to`
        // here must be router-relative (no BASE_URL) — otherwise we get
        // /interviewme-app/interviewme-app/jobs/... (doubled).
        setTarget(`/jobs/${data.companySlug}/${data.jobSlug}`);
      })
      .catch(() => setNotFound(true));
  }, [legacySlug]);

  if (notFound) {
    return (
      <Box sx={{ p: 4, textAlign: 'center' }} data-testid="legacy-job-redirect-not-found">
        <Typography variant="h5">{t('legacyRedirect.notFoundTitle')}</Typography>
        <Typography variant="body2" color="text.secondary">
          {t('legacyRedirect.notFoundBody')}
        </Typography>
      </Box>
    );
  }

  if (target) {
    return <Navigate to={target} replace />;
  }

  return (
    <Box sx={{ display: 'flex', justifyContent: 'center', mt: 8 }} data-testid="legacy-job-redirect">
      <CircularProgress />
    </Box>
  );
};

export default LegacyJobRedirect;
