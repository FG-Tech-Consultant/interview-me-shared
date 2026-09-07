import { useState, useEffect } from 'react';
import { useParams, useSearchParams, Link as RouterLink } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  Box,
  Container,
  Typography,
  Paper,
  Chip,
  Stack,
  Button,
  CircularProgress,
  Alert,
  Divider,
  Link as MuiLink,
} from '@mui/material';
import LocationOnIcon from '@mui/icons-material/LocationOn';
import WorkOutlineIcon from '@mui/icons-material/WorkOutline';
import AttachMoneyIcon from '@mui/icons-material/AttachMoney';
import TrendingUpIcon from '@mui/icons-material/TrendingUp';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import BusinessIcon from '@mui/icons-material/Business';
import { Helmet } from 'react-helmet-async';
import { publicJobApi } from '../api/publicJobApi';
import type { PublicJobPosting, JobFitScore } from '../types/publicJob';
import AboutJobAssistant from '../components/public-job/AboutJobAssistant';
import JobFitCTA from '../components/public-job/JobFitCTA';
import JobFitChatWidget from '../components/public-job/JobFitChatWidget';
import JobFitFromProfileBanner from '../components/public-job/JobFitFromProfileBanner';
import JobApplyDialog from '../components/public-job/JobApplyDialog';
import TransparencyPanel from '../components/public-job/TransparencyPanel';
import HiringManagerCard from '../components/public-job/HiringManagerCard';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import BrandedThemeProvider from '../theme/BrandedThemeProvider';
import { tintBackground } from '../utils/wcagContrast';

function splitToBullets(raw: string | null | undefined): string[] {
  if (!raw) return [];
  return raw
    .split(/\r?\n+/)
    .map((s) => s.replace(/^[\s•\-*–]+/, '').trim())
    .filter((s) => s.length > 0);
}

interface MarkdownSection {
  heading: string | null;
  body: string;
}

/**
 * Parse a description / requirements blob into ordered ## heading sections.
 * Anything before the first `## ` heading becomes a leading section with
 * `heading: null`. Falls back gracefully on plain text (one section, no
 * heading).
 */
function parseSections(raw: string | null | undefined): MarkdownSection[] {
  if (!raw) return [];
  const lines = raw.split(/\r?\n/);
  const sections: MarkdownSection[] = [];
  let currentHeading: string | null = null;
  let currentBody: string[] = [];
  const flush = () => {
    const body = currentBody.join('\n').trim();
    if (body.length > 0 || currentHeading) {
      sections.push({ heading: currentHeading, body });
    }
  };
  for (const line of lines) {
    const m = line.match(/^##\s+(.+)$/);
    if (m) {
      flush();
      currentHeading = m[1].trim();
      currentBody = [];
    } else {
      currentBody.push(line);
    }
  }
  flush();
  return sections;
}

function looksLikeBulletList(body: string): boolean {
  const lines = body.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
  if (lines.length < 2) return false;
  return lines.every((l) => /^[-*•–]/.test(l));
}

export default function PublicJobPage() {
  // Wave 30 — both /jobs/:companySlug/:jobSlug (canonical) and /jobs/:slug
  // (legacy single-segment) route here. legacySlug never coexists with
  // jobSlug — legacy URL is intercepted by LegacyJobRedirect and 301'd.
  const params = useParams<{ companySlug?: string; jobSlug?: string; slug?: string }>();
  const lookupSlug = params.jobSlug ?? params.slug ?? '';
  const { t } = useTranslation('public-job');
  const [searchParams] = useSearchParams();
  const appliedFlag = searchParams.get('applied'); // 'new' | 'existing' | null
  const [job, setJob] = useState<PublicJobPosting | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [applyOpen, setApplyOpen] = useState(false);
  const [chatOpen, setChatOpen] = useState(false);
  const [, setLatestScore] = useState<JobFitScore | null>(null);

  useEffect(() => {
    if (!lookupSlug) return;
    let cancelled = false;
    setLoading(true);
    publicJobApi
      .getJob(lookupSlug)
      .then((data) => {
        if (!cancelled) {
          setJob(data);
          setError(null);
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setError(err?.response?.status === 404 ? t('notFound') : t('loadError'));
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [lookupSlug, t]);

  // Wave 36 — best-effort visit tracking for the COMPANY_ADMIN metrics
  // card. Idempotent per browser session via sessionStorage; the backend
  // also enforces (job_id, session_token) uniqueness so reloads can't
  // double-count. Runs after the job loads so we only count successful
  // 200 OK visits (404s on legacy slugs don't pollute metrics).
  useEffect(() => {
    if (!job?.slug) return;
    const storageKey = `im-visited-job-${job.slug}`;
    if (typeof window === 'undefined' || !window.sessionStorage) return;
    if (window.sessionStorage.getItem(storageKey)) return;

    // Reuse a stable per-session token across all jobs viewed in this
    // tab (lighter footprint, still dedupes per (job, session)).
    let token = window.sessionStorage.getItem('im-visit-session-token');
    if (!token) {
      token = (typeof crypto !== 'undefined' && 'randomUUID' in crypto)
        ? crypto.randomUUID()
        : `s-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
      window.sessionStorage.setItem('im-visit-session-token', token);
    }
    window.sessionStorage.setItem(storageKey, '1');
    void publicJobApi.recordVisit(job.slug, token);
  }, [job?.slug]);

  // Wave 30 — JSON-LD JobPosting structured data for Google Jobs ingestion.
  const jsonLd = job ? {
    '@context': 'https://schema.org',
    '@type': 'JobPosting',
    title: job.title,
    description: job.description,
    datePosted: job.createdAt,
    hiringOrganization: {
      '@type': 'Organization',
      name: job.companyName ?? '',
      sameAs: job.companySlug ? `https://apps.fhgomes.com/interviewme-app/companies/${job.companySlug}` : undefined,
    },
    jobLocation: {
      '@type': 'Place',
      address: {
        '@type': 'PostalAddress',
        addressLocality: job.location ?? undefined,
      },
    },
  } : null;

  if (loading) {
    return (
      <Box sx={{ minHeight: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        <CircularProgress />
      </Box>
    );
  }

  if (error || !job) {
    return (
      <Container maxWidth="sm" sx={{ py: 8 }}>
        <Alert severity="warning" data-testid="public-job-error">{error ?? t('notFound')}</Alert>
      </Container>
    );
  }

  const meta = [
    job.location && { icon: <LocationOnIcon fontSize="small" />, label: job.location },
    job.workModel && { icon: <WorkOutlineIcon fontSize="small" />, label: job.workModel },
    job.salaryRange && { icon: <AttachMoneyIcon fontSize="small" />, label: job.salaryRange },
    job.experienceLevel && { icon: <TrendingUpIcon fontSize="small" />, label: job.experienceLevel },
  ].filter(Boolean) as { icon: JSX.Element; label: string }[];

  const descriptionSections = parseSections(job.description);
  const requirementSections = parseSections(job.requirements);
  const benefitBullets = splitToBullets(job.benefits);

  const bodyTint = tintBackground(job.companyBrandColor, 0.06) ?? '#f5f5f5';
  const headingAccent = job.companyBrandColor ?? undefined;

  return (
    <BrandedThemeProvider brandColor={job.companyBrandColor}>
    <Box sx={{ minHeight: '100vh', bgcolor: (t) => t.palette.mode === 'dark' ? t.palette.background.default : bodyTint, py: 4 }} data-testid="public-job-body">
      <Helmet>
        <title>{`${job.title} — Interview Me`}</title>
        <meta name="description" content={job.description?.slice(0, 160)} />
        {job.companySlug && (
          <link rel="canonical" href={`https://apps.fhgomes.com/interviewme-app/jobs/${job.companySlug}/${job.slug}`} />
        )}
        {jsonLd && (
          <script type="application/ld+json">
            {JSON.stringify(jsonLd)}
          </script>
        )}
      </Helmet>

      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>

      <Container maxWidth="md">
        {appliedFlag && (
          <Alert
            severity={appliedFlag === 'existing' ? 'info' : 'success'}
            sx={{ mb: 3 }}
            data-testid="public-job-applied-banner"
          >
            {appliedFlag === 'existing' ? t('appliedBanner.existing') : t('appliedBanner.new')}
          </Alert>
        )}

        <Paper
          elevation={2}
          sx={{
            p: { xs: 3, md: 4 },
            mb: 3,
            borderTop: job.companyBrandColor ? `4px solid ${job.companyBrandColor}` : undefined,
          }}
          data-testid="public-job-header"
        >
          {job.companyHeroImageUrl && (
            <Box
              sx={{
                width: 'calc(100% + 64px)',
                ml: { xs: -3, md: -4 },
                mr: { xs: -3, md: -4 },
                mt: { xs: -3, md: -4 },
                mb: 2,
                height: 160,
                backgroundImage: `linear-gradient(to bottom, rgba(0,0,0,0.1), rgba(0,0,0,0.4)), url("${job.companyHeroImageUrl}")`,
                backgroundSize: 'cover',
                backgroundPosition: 'center',
                borderTopLeftRadius: 4,
                borderTopRightRadius: 4,
              }}
              data-testid="public-job-hero-banner"
            />
          )}
          <Stack
            direction={{ xs: 'column', md: 'row' }}
            spacing={2}
            alignItems={{ xs: 'flex-start', md: 'center' }}
            justifyContent="space-between"
          >
            <Box sx={{ flex: 1 }}>
              <Stack direction="row" alignItems="center" spacing={2} sx={{ mb: 1 }}>
                {job.companyLogoUrl && (
                  <Box
                    component="img"
                    src={job.companyLogoUrl}
                    alt={job.companyName ?? ''}
                    sx={{
                      width: 56,
                      height: 56,
                      objectFit: 'contain',
                      borderRadius: 1,
                      border: '1px solid',
                      borderColor: 'divider',
                      bgcolor: 'background.paper',
                      p: 0.5,
                    }}
                    data-testid="public-job-company-logo"
                    onError={(e) => { (e.currentTarget as HTMLImageElement).style.display = 'none'; }}
                  />
                )}
                <Box>
                  <Typography variant="h4" fontWeight={700} data-testid="public-job-title">
                    {job.title}
                  </Typography>
                  {job.companyName && (
                    <Stack direction="row" alignItems="center" spacing={0.5}>
                      <BusinessIcon
                        fontSize="small"
                        sx={{ color: job.companyBrandColor ?? 'text.secondary' }}
                      />
                      {job.companySlug ? (
                        <MuiLink
                          component={RouterLink}
                          to={`/companies/${job.companySlug}`}
                          underline="hover"
                          sx={{ color: job.companyBrandColor ?? 'text.secondary' }}
                          data-testid="public-job-company-link"
                        >
                          <Typography variant="subtitle1" fontWeight={500}>{job.companyName}</Typography>
                        </MuiLink>
                      ) : (
                        <Typography variant="subtitle1" color="text.secondary">{job.companyName}</Typography>
                      )}
                    </Stack>
                  )}
                  {job.companyTagline && (
                    <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }} data-testid="public-job-company-tagline">
                      {job.companyTagline}
                    </Typography>
                  )}
                </Box>
              </Stack>
              {meta.length > 0 && (
                <Stack direction="row" spacing={2} flexWrap="wrap" useFlexGap sx={{ mt: 0.5 }}>
                  {meta.map((m, i) => (
                    <Stack key={i} direction="row" alignItems="center" spacing={0.5} sx={{ color: 'text.secondary' }}>
                      {m.icon}
                      <Typography variant="body2" color="text.secondary">{m.label}</Typography>
                    </Stack>
                  ))}
                </Stack>
              )}
            </Box>
            <Button
              variant="contained"
              color="primary"
              size="large"
              startIcon={<HowToRegIcon />}
              onClick={() => setApplyOpen(true)}
              data-testid="public-job-apply-cta"
              sx={{ minWidth: { md: 200 } }}
            >
              {t('applyCta')}
            </Button>
          </Stack>
        </Paper>

        {/* Spec 029 / Wave 32 — Reverse Fit Score panel. Renders only when
            ≥ 6 fields are disclosed; legacy under-filled jobs hide it. */}
        <TransparencyPanel badge={job.transparencyBadge ?? null} job={job} />

        {/* Spec 030 / Wave 33 — Hiring manager card (hidden when no HM linked). */}
        {job.hiringManager && (
          <Box sx={{ mb: 3 }}>
            <HiringManagerCard hm={job.hiringManager} companySlug={job.companySlug ?? null} />
          </Box>
        )}

        <AboutJobAssistant jobTitle={job.title} />
        <JobFitFromProfileBanner
          slug={job.slug}
          jobTitle={job.title}
          onScoreUpdate={setLatestScore}
          onApply={() => setApplyOpen(true)}
          brandColor={job.companyBrandColor}
        />
        <JobFitCTA jobTitle={job.title} onChatOpen={() => setChatOpen(true)} />

        <Paper elevation={1} sx={{ p: 3, mb: 3 }}>
          <Typography
            variant="h6"
            fontWeight={600}
            gutterBottom
            sx={headingAccent ? { borderLeft: `3px solid ${headingAccent}`, pl: 1.5 } : undefined}
            data-testid="public-job-section-description"
          >{t('section.description')}</Typography>
          {descriptionSections.length === 0 || (descriptionSections.length === 1 && !descriptionSections[0].heading) ? (
            <Typography variant="body1" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>
              {job.description}
            </Typography>
          ) : (
            descriptionSections.map((s, i) => (
              <Box key={i} sx={{ mb: i === descriptionSections.length - 1 ? 0 : 2.5 }}>
                {s.heading && (
                  <Typography variant="subtitle2" fontWeight={600} sx={{ mt: i === 0 ? 0 : 1, mb: 1, textTransform: 'uppercase', letterSpacing: 0.5, color: 'text.primary' }}>
                    {s.heading}
                  </Typography>
                )}
                {looksLikeBulletList(s.body) ? (
                  <Box component="ul" sx={{ pl: 3, mt: 0, mb: 0 }}>
                    {splitToBullets(s.body).map((b, j) => (
                      <Typography component="li" variant="body2" color="text.secondary" key={j} sx={{ mb: 0.5 }}>
                        {b}
                      </Typography>
                    ))}
                  </Box>
                ) : (
                  <Typography variant="body2" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>
                    {s.body}
                  </Typography>
                )}
              </Box>
            ))
          )}

          {job.requiredSkills && job.requiredSkills.length > 0 && (
            <>
              <Divider sx={{ my: 3 }} />
              <Typography variant="subtitle2" fontWeight={600} gutterBottom sx={{ textTransform: 'uppercase', letterSpacing: 0.5 }}>
                {t('section.requiredSkills')}
              </Typography>
              <Stack direction="row" flexWrap="wrap" gap={0.5} sx={{ mb: 2 }}>
                {job.requiredSkills.map((s) => (
                  <Chip key={s} label={s} size="small" color="primary" />
                ))}
              </Stack>
            </>
          )}

          {job.niceToHaveSkills && job.niceToHaveSkills.length > 0 && (
            <>
              <Typography variant="subtitle2" fontWeight={600} gutterBottom sx={{ textTransform: 'uppercase', letterSpacing: 0.5 }}>
                {t('section.niceToHaveSkills')}
              </Typography>
              <Stack direction="row" flexWrap="wrap" gap={0.5} sx={{ mb: 2 }}>
                {job.niceToHaveSkills.map((s) => (
                  <Chip key={s} label={s} size="small" variant="outlined" />
                ))}
              </Stack>
            </>
          )}

          {requirementSections.length > 0 && (
            <>
              <Divider sx={{ my: 3 }} />
              <Typography variant="subtitle2" fontWeight={600} gutterBottom sx={{ textTransform: 'uppercase', letterSpacing: 0.5 }} data-testid="public-job-requirements">
                {requirementSections[0].heading ?? t('section.requirements')}
              </Typography>
              {requirementSections.map((s, i) => (
                <Box key={i} sx={{ mb: i === requirementSections.length - 1 ? 0 : 2 }}>
                  {i > 0 && s.heading && (
                    <Typography variant="caption" fontWeight={600} sx={{ display: 'block', mt: 1, mb: 0.5, textTransform: 'uppercase', letterSpacing: 0.5, color: 'text.primary' }}>
                      {s.heading}
                    </Typography>
                  )}
                  {looksLikeBulletList(s.body) ? (
                    <Box component="ul" sx={{ pl: 3, mt: 0, mb: 0 }}>
                      {splitToBullets(s.body).map((b, j) => (
                        <Typography component="li" variant="body2" color="text.secondary" key={j} sx={{ mb: 0.5 }}>
                          {b}
                        </Typography>
                      ))}
                    </Box>
                  ) : (
                    <Typography variant="body2" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>
                      {s.body}
                    </Typography>
                  )}
                </Box>
              ))}
            </>
          )}

          {benefitBullets.length > 0 && (
            <>
              <Divider sx={{ my: 3 }} />
              <Typography variant="subtitle2" fontWeight={600} gutterBottom sx={{ textTransform: 'uppercase', letterSpacing: 0.5 }}>
                {t('section.benefits')}
              </Typography>
              <Box component="ul" sx={{ pl: 3, mt: 0, mb: 0 }} data-testid="public-job-benefits">
                {benefitBullets.map((b, i) => (
                  <Typography component="li" variant="body2" color="text.secondary" key={i} sx={{ mb: 0.5 }}>
                    {b}
                  </Typography>
                ))}
              </Box>
            </>
          )}
        </Paper>

        <Box sx={{ textAlign: 'center', mb: 4 }}>
          <Button
            variant="contained"
            color="primary"
            size="large"
            startIcon={<HowToRegIcon />}
            onClick={() => setApplyOpen(true)}
            data-testid="public-job-apply-cta-bottom"
          >
            {t('applyCta')}
          </Button>
        </Box>
      </Container>

      <JobApplyDialog
        open={applyOpen}
        jobSlug={job.slug}
        jobTitle={job.title}
        onClose={() => setApplyOpen(false)}
      />

      <JobFitChatWidget
        slug={job.slug}
        jobTitle={job.title}
        companyName={job.companyName ?? undefined}
        agentName={job.companyAgentName ?? undefined}
        brandColor={job.companyBrandColor ?? undefined}
        open={chatOpen}
        onClose={() => setChatOpen(false)}
        onScoreUpdate={setLatestScore}
      />
    </Box>
    </BrandedThemeProvider>
  );
}
