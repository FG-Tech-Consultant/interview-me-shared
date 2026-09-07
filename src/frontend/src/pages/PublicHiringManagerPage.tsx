// Wave 33 / Spec 030 — Public hiring-manager profile page.
//
// Route: /m/:companySlug/:hmSlug (no auth, public).
//
// Defense in depth: server-side HiringManagerSanitizer already rejects
// raw HTML / javascript:/data: URLs in bio at write time. Client renders
// the bio as PRE-WRAP plain text (no raw-HTML injection, no markdown
// HTML expansion) — mirrors how PublicJobPage renders job.description.
//
// Subpath rule: every internal URL uses ${import.meta.env.BASE_URL}.
//
// SEO meta tags via React Helmet: <title>, og:type=profile, og:image,
// og:title, og:description, twitter:card.
//
// BrandedThemeProvider wraps the page so the company's brandColor flows
// through MUI's primary palette (Wave 30.3 integration).
import React from 'react';
import { useParams } from 'react-router-dom';
import {
  Alert, Avatar, Box, Button, Chip, CircularProgress, Container, Dialog,
  DialogActions, DialogContent, DialogContentText, DialogTitle, Grid,
  Link as MuiLink, Paper, Stack, Typography,
} from '@mui/material';
import { Helmet } from 'react-helmet-async';
import { useTranslation } from 'react-i18next';
import LinkIcon from '@mui/icons-material/Link';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import LinkedInIcon from '@mui/icons-material/LinkedIn';
import GitHubIcon from '@mui/icons-material/GitHub';
import TwitterIcon from '@mui/icons-material/Twitter';
import LanguageIcon from '@mui/icons-material/Language';
import { publicHiringManagerApi } from '../api/publicHiringManagerApi';
import type { PublicHiringManager } from '../types/hiringManager';
import BrandedThemeProvider from '../theme/BrandedThemeProvider';

function plainSnippet(md: string | null | undefined, max: number): string {
  if (!md) return '';
  // Strip markdown link syntax + headings; collapse whitespace.
  const stripped = md
    .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    .replace(/[#*_`>]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return stripped.length > max ? stripped.slice(0, max - 1) + '…' : stripped;
}

const LINK_ICONS: Record<string, React.ReactNode> = {
  linkedin: <LinkedInIcon fontSize="small" />,
  github: <GitHubIcon fontSize="small" />,
  twitter: <TwitterIcon fontSize="small" />,
  x: <TwitterIcon fontSize="small" />,
  mastodon: <LinkIcon fontSize="small" />,
  bluesky: <LinkIcon fontSize="small" />,
  website: <LanguageIcon fontSize="small" />,
};

const PublicHiringManagerPage: React.FC = () => {
  const { companySlug, hmSlug } = useParams<{ companySlug: string; hmSlug: string }>();
  const { t } = useTranslation('hiringManager');
  const [hm, setHm] = React.useState<PublicHiringManager | null>(null);
  const [loading, setLoading] = React.useState(true);
  const [notFound, setNotFound] = React.useState(false);
  const [dmModalOpen, setDmModalOpen] = React.useState(false);

  const base = import.meta.env.BASE_URL;

  React.useEffect(() => {
    if (!companySlug || !hmSlug) return;
    let cancelled = false;
    setLoading(true);
    publicHiringManagerApi
      .getBySlugs(companySlug, hmSlug)
      .then((data) => {
        if (!cancelled) {
          setHm(data);
          setNotFound(false);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setNotFound(true);
        }
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [companySlug, hmSlug]);

  if (loading) {
    return (
      <Box sx={{ minHeight: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        <CircularProgress />
      </Box>
    );
  }

  if (notFound || !hm) {
    return (
      <Container maxWidth="sm" sx={{ py: 8 }}>
        <Alert severity="warning" data-testid="public-hm-not-found">
          <Typography variant="h6">{t('publicPage.notFound.title')}</Typography>
          <Typography>{t('publicPage.notFound.body')}</Typography>
        </Alert>
      </Container>
    );
  }

  const description = plainSnippet(hm.bioMd, 160);
  const ogImage = hm.photoUrl ?? hm.company.logoUrl ?? undefined;
  const canonical = `${typeof window !== 'undefined' ? window.location.origin : ''}${base}m/${hm.company.slug}/${hm.slug}`;
  const initials = (hm.name || '?').split(/\s+/).slice(0, 2).map((w) => w[0]).join('').toUpperCase();

  return (
    <BrandedThemeProvider brandColor={hm.company.brandColor}>
      <Helmet>
        <title>{`${hm.name} — Hiring Manager at ${hm.company.name} | Interview Me`}</title>
        {description && <meta name="description" content={description} />}
        <meta property="og:type" content="profile" />
        <meta property="og:title" content={`${hm.name} — Hiring Manager at ${hm.company.name}`} />
        {description && <meta property="og:description" content={description} />}
        {ogImage && <meta property="og:image" content={ogImage} />}
        <meta property="og:url" content={canonical} />
        <meta name="twitter:card" content="summary_large_image" />
        <meta name="twitter:title" content={`${hm.name} — Hiring Manager at ${hm.company.name}`} />
        {description && <meta name="twitter:description" content={description} />}
        {ogImage && <meta name="twitter:image" content={ogImage} />}
      </Helmet>

      <Box sx={{ minHeight: '100vh', py: 4 }} data-testid="public-hm-body">
        <Container maxWidth="md">
          {/* Hero */}
          <Paper
            elevation={2}
            sx={{
              p: { xs: 3, md: 4 },
              mb: 3,
              ...(hm.company.brandColor ? { borderTop: `4px solid ${hm.company.brandColor}` } : {}),
            }}
            data-testid="public-hm-hero"
          >
            <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} alignItems={{ md: 'center' }}>
              <Avatar
                src={hm.photoUrl ?? undefined}
                sx={{ width: 120, height: 120, fontSize: 36 }}
              >
                {initials}
              </Avatar>
              <Box sx={{ flex: 1, minWidth: 0 }}>
                <Typography variant="h4" sx={{ fontWeight: 700 }} data-testid="public-hm-name">
                  {hm.name}
                </Typography>
                {hm.role && (
                  <Typography variant="subtitle1" color="text.secondary" data-testid="public-hm-role">
                    {hm.role}
                  </Typography>
                )}
                <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
                  <MuiLink href={`${base}companies/${hm.company.slug}`.replace('//', '/')}>
                    {hm.company.name}
                  </MuiLink>
                  {hm.yearsInCompany != null && (
                    <Typography variant="caption" color="text.secondary">
                      • {t('publicPage.yearsAtCompany', { count: hm.yearsInCompany })}
                    </Typography>
                  )}
                </Stack>
                {hm.techStack && hm.techStack.length > 0 && (
                  <Box sx={{ mt: 2, display: 'flex', flexWrap: 'wrap', gap: 0.5 }}>
                    {hm.techStack.map((tag) => (
                      <Chip key={tag} label={tag} size="small" />
                    ))}
                  </Box>
                )}
                {hm.acceptsDirectMessages && (
                  <Box sx={{ mt: 2 }}>
                    <Button
                      variant="contained"
                      onClick={() => setDmModalOpen(true)}
                      data-testid="hm-direct-message-cta"
                    >
                      {t('publicPage.directMessage.cta', { name: hm.name })}
                    </Button>
                  </Box>
                )}
              </Box>
            </Stack>
          </Paper>

          {/* Bio */}
          {hm.bioMd && (
            <Paper sx={{ p: 3, mb: 3 }} data-testid="public-hm-bio">
              <Typography
                variant="body1"
                sx={{ whiteSpace: 'pre-wrap', lineHeight: 1.7 }}
              >
                {hm.bioMd}
              </Typography>
            </Paper>
          )}

          {/* Public links */}
          {hm.links && Object.keys(hm.links).length > 0 && (
            <Paper sx={{ p: 3, mb: 3 }} data-testid="public-hm-links">
              <Stack direction="row" spacing={1.5} sx={{ flexWrap: 'wrap' }}>
                {Object.entries(hm.links).map(([key, url]) =>
                  url ? (
                    <Button
                      key={key}
                      component="a"
                      href={url}
                      target="_blank"
                      rel="noopener noreferrer"
                      variant="outlined"
                      size="small"
                      startIcon={LINK_ICONS[key] ?? <LinkIcon fontSize="small" />}
                      data-testid={`public-hm-link-${key}`}
                    >
                      {key}
                    </Button>
                  ) : null,
                )}
              </Stack>
            </Paper>
          )}

          {/* Open jobs */}
          <Paper sx={{ p: 3 }} data-testid="public-hm-open-jobs">
            <Typography variant="h6" sx={{ mb: 2 }}>
              {t('publicPage.openJobs')}
            </Typography>
            {hm.openJobs.length === 0 ? (
              <Typography color="text.secondary">{t('publicPage.openJobsEmpty')}</Typography>
            ) : (
              <Grid container spacing={2}>
                {hm.openJobs.map((job) => (
                  <Grid item xs={12} sm={6} key={`${job.companySlug}-${job.slug}`}>
                    <Paper
                      variant="outlined"
                      sx={{ p: 2, '&:hover': { boxShadow: 2 } }}
                      data-testid={`public-hm-open-job-${job.slug}`}
                    >
                      <Typography variant="subtitle2" sx={{ fontWeight: 600 }}>{job.title}</Typography>
                      <Stack direction="row" spacing={1} sx={{ mt: 0.5 }}>
                        {job.location && <Chip label={job.location} size="small" />}
                        {job.workModel && <Chip label={job.workModel} size="small" variant="outlined" />}
                      </Stack>
                      <Box sx={{ mt: 1, textAlign: 'right' }}>
                        <Button
                          size="small"
                          component="a"
                          href={`${base}jobs/${job.companySlug}/${job.slug}`.replace('//', '/')}
                          endIcon={<OpenInNewIcon fontSize="small" />}
                        >
                          {t('card.readMore')}
                        </Button>
                      </Box>
                    </Paper>
                  </Grid>
                ))}
              </Grid>
            )}
          </Paper>
        </Container>
      </Box>

      <Dialog
        open={dmModalOpen}
        onClose={() => setDmModalOpen(false)}
        data-testid="hm-direct-message-modal"
      >
        <DialogTitle>{t('publicPage.directMessage.modalTitle')}</DialogTitle>
        <DialogContent>
          <DialogContentText>
            {t('publicPage.directMessage.modalBody', { name: hm.name })}
          </DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setDmModalOpen(false)}>
            {t('publicPage.directMessage.close')}
          </Button>
        </DialogActions>
      </Dialog>
    </BrandedThemeProvider>
  );
};

export default PublicHiringManagerPage;
