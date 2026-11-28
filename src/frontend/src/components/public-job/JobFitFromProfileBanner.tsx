import { useEffect, useState } from 'react';
import axios from 'axios';
import { attachUiLocale } from '../../api/uiLocale';
import { Link as RouterLink } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  Box,
  Button,
  Stack,
  Typography,
  Paper,
  Divider,
} from '@mui/material';
import { useTheme, alpha } from '@mui/material/styles';
import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import EditNoteIcon from '@mui/icons-material/EditNote';
import type { JobFitScore } from '../../types/publicJob';
import JobFitScoreBadge from './JobFitScoreBadge';
import JobFitTestDialog from './JobFitTestDialog';

interface Props {
  slug: string;
  jobTitle?: string;
  onScoreUpdate?: (score: JobFitScore | null) => void;
  /**
   * Opens the public-job apply dialog. Wired by PublicJobPage so the banner's
   * post-fit CTAs can trigger the same flow as the page-level Apply buttons.
   */
  onApply?: () => void;
  /**
   * Optional company brand color. When set, the banner adopts the brand
   * (primary) palette via BrandedThemeProvider. When null/undefined, the
   * banner keeps its original `success` (green) palette so the default
   * Interview Me look stays distinct from a configured brand.
   */
  brandColor?: string | null;
}

const softAuthClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(softAuthClient);

type AuthState = 'unknown' | 'anonymous' | 'authed-candidate' | 'authed-other';
type Bucket = 'high' | 'medium' | 'low';

function bucketFor(score: number): Bucket {
  if (score >= 75) return 'high';
  if (score >= 50) return 'medium';
  return 'low';
}

/**
 * Public-job banner that surfaces a single CTA — "Test fit" — which opens
 * the JobFitTestDialog. Once a score is computed, the dialog auto-closes
 * and the banner expands to show:
 *   - the score badge,
 *   - a bucket-aware (high/medium/low) headline,
 *   - bucket × auth-state-conditional CTAs (apply, register, improve profile),
 *   - a retest button.
 *
 * Palette is conditional:
 *   - brandColor set  → uses theme.palette.primary (brand-aware).
 *   - brandColor null → keeps the original MUI `success` (green) palette.
 *
 * Authed-other roles (COMPANY_ADMIN / ADMIN) do not see the banner.
 */
export default function JobFitFromProfileBanner({ slug, jobTitle, onScoreUpdate, onApply, brandColor }: Props) {
  const { t } = useTranslation('public-job');
  const theme = useTheme();
  const [authState, setAuthState] = useState<AuthState>('unknown');
  const [score, setScore] = useState<JobFitScore | null>(null);
  const [dialogOpen, setDialogOpen] = useState(false);

  const useBrand = Boolean(brandColor);
  const accent: 'primary' | 'success' = useBrand ? 'primary' : 'success';
  const accentBg = useBrand ? alpha(theme.palette.primary.main, 0.08) : 'success.50';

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
        // Only USER role is a candidate that can self-fit. COMPANY_ADMIN /
        // ADMIN have no candidate profile and shouldn't see the banner.
        setAuthState(res.data.role === 'USER' ? 'authed-candidate' : 'authed-other');
      })
      .catch(() => { if (!cancelled) setAuthState('anonymous'); });
    return () => { cancelled = true; };
  }, []);

  if (authState === 'unknown') return null;
  if (authState === 'authed-other') return null;

  const isCandidate = authState === 'authed-candidate';

  function handleScoreUpdate(next: JobFitScore | null) {
    setScore(next);
    onScoreUpdate?.(next);
  }

  const bucket = score ? bucketFor(score.overallScore) : null;
  const registerParam = `?fromFit=${encodeURIComponent(slug)}`;
  const applyRegisterParam = `?applyTo=${encodeURIComponent(slug)}`;

  return (
    <>
      <Paper
        elevation={1}
        sx={{
          p: 2,
          mb: 2,
          borderLeft: '4px solid',
          borderLeftColor: `${accent}.main`,
          bgcolor: accentBg,
        }}
        data-testid="job-fit-from-profile-banner"
      >
        <Stack
          direction={{ xs: 'column', sm: 'row' }}
          spacing={1.5}
          alignItems={{ xs: 'flex-start', sm: 'center' }}
          justifyContent="space-between"
        >
          <Stack direction="row" spacing={1.25} alignItems="center">
            <AutoAwesomeIcon color={accent} />
            <Box>
              <Typography variant="subtitle2" fontWeight={700}>
                {bucket ? t(`fitTest.buckets.${bucket}.title`) : t('fitTest.bannerTitle')}
              </Typography>
              <Typography variant="caption" color="text.secondary">
                {bucket
                  ? t(`fitTest.buckets.${bucket}.subtitle`)
                  : isCandidate
                    ? t('fitTest.bannerSubtitleAuthed')
                    : t('fitTest.bannerSubtitleAnonymous')}
              </Typography>
            </Box>
          </Stack>
          <Button
            variant={score ? 'outlined' : 'contained'}
            color={accent}
            size="small"
            startIcon={<AutoAwesomeIcon />}
            onClick={() => setDialogOpen(true)}
            data-testid="job-fit-test-open"
          >
            {score ? t('fitTest.ctaRetest') : t('fitTest.cta')}
          </Button>
        </Stack>

        {score && bucket && (
          <Box sx={{ mt: 2 }}>
            <JobFitScoreBadge score={score} />
            <Divider sx={{ my: 2 }} />
            <BucketCTAs
              bucket={bucket}
              isCandidate={isCandidate}
              accent={accent}
              applyRegisterParam={applyRegisterParam}
              registerParam={registerParam}
              onApply={onApply}
            />
          </Box>
        )}
      </Paper>

      <JobFitTestDialog
        open={dialogOpen}
        onClose={() => setDialogOpen(false)}
        slug={slug}
        jobTitle={jobTitle}
        onScoreUpdate={handleScoreUpdate}
      />
    </>
  );
}

interface BucketCTAsProps {
  bucket: Bucket;
  isCandidate: boolean;
  accent: 'primary' | 'success';
  applyRegisterParam: string;
  registerParam: string;
  onApply?: () => void;
}

/**
 * Renders bucket × auth-conditional CTAs:
 *   - anon HIGH    → "Create account & apply"     + "Just create account"
 *   - anon MEDIUM  → "Create account & improve"   + "Apply anyway"
 *   - anon LOW     → "Create account, train"      + "Apply anyway" (link)
 *   - authed HIGH  → "Apply now"
 *   - authed MED   → "Improve my profile"         + "Apply anyway"
 *   - authed LOW   → "Improve & train"            + "Apply anyway" (link)
 */
function BucketCTAs({ bucket, isCandidate, accent, applyRegisterParam, registerParam, onApply }: BucketCTAsProps) {
  const { t } = useTranslation('public-job');

  // Authed candidate flows
  if (isCandidate) {
    if (bucket === 'high') {
      return (
        <Stack spacing={1} data-testid="job-fit-banner-ctas">
          <Button
            fullWidth
            variant="contained"
            color={accent}
            size="large"
            startIcon={<HowToRegIcon />}
            onClick={onApply}
            data-testid="job-fit-banner-cta-primary"
          >
            {t('fitTest.ctas.authedHighPrimary')}
          </Button>
        </Stack>
      );
    }
    const primaryKey = bucket === 'medium' ? 'authedMediumPrimary' : 'authedLowPrimary';
    const secondaryKey = bucket === 'medium' ? 'authedMediumSecondary' : 'authedLowSecondary';
    return (
      <Stack spacing={1} data-testid="job-fit-banner-ctas">
        <RouterLink to="/profile" style={{ textDecoration: 'none' }}>
          <Button
            fullWidth
            variant="contained"
            color={accent}
            size="large"
            startIcon={<EditNoteIcon />}
            data-testid="job-fit-banner-cta-primary"
          >
            {t(`fitTest.ctas.${primaryKey}`)}
          </Button>
        </RouterLink>
        <Button
          fullWidth
          variant={bucket === 'low' ? 'text' : 'outlined'}
          color={accent}
          size={bucket === 'low' ? 'small' : 'medium'}
          onClick={onApply}
          data-testid="job-fit-banner-cta-secondary"
        >
          {t(`fitTest.ctas.${secondaryKey}`)}
        </Button>
        <Typography variant="caption" color="text.secondary" sx={{ textAlign: 'center' }}>
          {t('fitTest.ctaHelpAuthed')}
        </Typography>
      </Stack>
    );
  }

  // Anonymous flows
  const primaryKey =
    bucket === 'high' ? 'anonHighPrimary' : bucket === 'medium' ? 'anonMediumPrimary' : 'anonLowPrimary';
  const secondaryKey =
    bucket === 'high' ? 'anonHighSecondary' : bucket === 'medium' ? 'anonMediumSecondary' : 'anonLowSecondary';
  const primaryHref = bucket === 'high' ? `/register${applyRegisterParam}` : `/register${registerParam}`;

  return (
    <Stack spacing={1} data-testid="job-fit-banner-ctas">
      <RouterLink to={primaryHref} style={{ textDecoration: 'none' }}>
        <Button
          fullWidth
          variant="contained"
          color={accent}
          size="large"
          startIcon={<HowToRegIcon />}
          data-testid="job-fit-banner-cta-primary"
        >
          {t(`fitTest.ctas.${primaryKey}`)}
        </Button>
      </RouterLink>
      {bucket === 'high' ? (
        <RouterLink to={`/register${registerParam}`} style={{ textDecoration: 'none' }}>
          <Button
            fullWidth
            variant="outlined"
            color={accent}
            size="medium"
            data-testid="job-fit-banner-cta-secondary"
          >
            {t(`fitTest.ctas.${secondaryKey}`)}
          </Button>
        </RouterLink>
      ) : (
        <Button
          fullWidth
          variant={bucket === 'low' ? 'text' : 'outlined'}
          color={accent}
          size={bucket === 'low' ? 'small' : 'medium'}
          onClick={onApply}
          data-testid="job-fit-banner-cta-secondary"
        >
          {t(`fitTest.ctas.${secondaryKey}`)}
        </Button>
      )}
      <Typography variant="caption" color="text.secondary" sx={{ textAlign: 'center' }}>
        {t('fitTest.ctaHelpAnon')}
      </Typography>
    </Stack>
  );
}
