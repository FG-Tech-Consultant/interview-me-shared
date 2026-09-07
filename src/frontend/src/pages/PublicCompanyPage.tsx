import { useEffect, useState } from 'react';
import { useParams, Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  Box,
  Container,
  Typography,
  Paper,
  Chip,
  Stack,
  CircularProgress,
  Alert,
  Avatar,
  Divider,
  Card,
  CardContent,
  CardActionArea,
} from '@mui/material';
import LocationOnIcon from '@mui/icons-material/LocationOn';
import LanguageIcon from '@mui/icons-material/Language';
import GroupsIcon from '@mui/icons-material/Groups';
import CategoryIcon from '@mui/icons-material/Category';
import PublicIcon from '@mui/icons-material/Public';
import WorkOutlineIcon from '@mui/icons-material/WorkOutline';
import { Helmet } from 'react-helmet-async';
import { publicCompanyApi } from '../api/publicCompanyApi';
import type { PublicCompanyResponse } from '../types/publicCompany';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import BrandedThemeProvider from '../theme/BrandedThemeProvider';
import { tintBackground } from '../utils/wcagContrast';

export default function PublicCompanyPage() {
  const { slug } = useParams<{ slug: string }>();
  const { t } = useTranslation('public-company');
  const [company, setCompany] = useState<PublicCompanyResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!slug) return;
    let cancelled = false;
    setLoading(true);
    publicCompanyApi
      .getBySlug(slug)
      .then((data) => {
        if (!cancelled) {
          setCompany(data);
          setError(null);
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setError(err?.response?.status === 404 ? t('notFound') : t('loadError'));
        }
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [slug, t]);

  if (loading) {
    return (
      <Box sx={{ minHeight: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        <CircularProgress />
      </Box>
    );
  }

  if (error || !company) {
    return (
      <Container maxWidth="sm" sx={{ py: 8 }}>
        <Alert severity="warning" data-testid="public-company-error">{error ?? t('notFound')}</Alert>
      </Container>
    );
  }

  const headquarters = [company.city, company.country].filter(Boolean).join(', ');
  const initials = company.name
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();

  const bodyTint = tintBackground(company.brandColor, 0.06) ?? '#f5f5f5';
  const headingAccent = company.brandColor ?? undefined;

  return (
    <BrandedThemeProvider brandColor={company.brandColor}>
    <Box sx={{ minHeight: '100vh', bgcolor: (t) => t.palette.mode === 'dark' ? t.palette.background.default : bodyTint, py: 4 }} data-testid="public-company-body">
      <Helmet>
        <title>{`${company.name} — Interview Me`}</title>
        {company.description && (
          <meta name="description" content={company.description.slice(0, 160)} />
        )}
      </Helmet>

      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>

      <Container maxWidth="md">
        {company.heroImageUrl && (
          <Box
            sx={{
              height: { xs: 120, md: 200 },
              width: '100%',
              backgroundImage: `linear-gradient(rgba(0,0,0,0.15), rgba(0,0,0,0.15)), url(${company.heroImageUrl})`,
              backgroundSize: 'cover',
              backgroundPosition: 'center',
              borderRadius: 1,
              mb: 2,
            }}
            data-testid="public-company-hero-banner"
          />
        )}
        <Paper
          elevation={2}
          sx={{
            p: { xs: 3, md: 4 },
            mb: 3,
            ...(company.brandColor ? { borderTop: `4px solid ${company.brandColor}` } : {}),
          }}
          data-testid="public-company-header"
        >
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} alignItems={{ xs: 'flex-start', md: 'center' }}>
            <Avatar
              src={company.logoUrl ?? undefined}
              sx={{
                width: 96,
                height: 96,
                bgcolor: company.brandColor || 'secondary.main',
                fontSize: '2rem',
                fontWeight: 700,
              }}
            >
              {initials}
            </Avatar>
            <Box sx={{ flex: 1 }}>
              <Typography variant="h4" fontWeight={700} gutterBottom data-testid="public-company-name">
                {company.name}
              </Typography>
              {company.tagline && (
                <Typography
                  variant="subtitle1"
                  color="text.secondary"
                  sx={{ mb: 1 }}
                  data-testid="public-company-tagline"
                >
                  {company.tagline}
                </Typography>
              )}
              <Stack direction="row" spacing={2} flexWrap="wrap" useFlexGap>
                {headquarters && (
                  <Stack direction="row" alignItems="center" spacing={0.5}>
                    <LocationOnIcon fontSize="small" color="action" />
                    <Typography variant="body2" color="text.secondary">{headquarters}</Typography>
                  </Stack>
                )}
                {company.sector && (
                  <Stack direction="row" alignItems="center" spacing={0.5}>
                    <CategoryIcon fontSize="small" color="action" />
                    <Typography variant="body2" color="text.secondary">{company.sector}</Typography>
                  </Stack>
                )}
                {company.size && (
                  <Stack direction="row" alignItems="center" spacing={0.5}>
                    <GroupsIcon fontSize="small" color="action" />
                    <Typography variant="body2" color="text.secondary">{company.size}</Typography>
                  </Stack>
                )}
                {company.website && (
                  <Stack direction="row" alignItems="center" spacing={0.5}>
                    <LanguageIcon fontSize="small" color="action" />
                    <a
                      href={company.website}
                      target="_blank"
                      rel="noopener noreferrer"
                      style={{ color: 'inherit', textDecoration: 'underline' }}
                      data-testid="public-company-website"
                    >
                      <Typography variant="body2" color="text.secondary" component="span">
                        {company.website.replace(/^https?:\/\//, '')}
                      </Typography>
                    </a>
                  </Stack>
                )}
              </Stack>
            </Box>
          </Stack>
        </Paper>

        {company.description && (
          <Paper elevation={1} sx={{ p: 3, mb: 3 }}>
            <Typography
              variant="h6"
              fontWeight={600}
              gutterBottom
              sx={headingAccent ? { borderLeft: `3px solid ${headingAccent}`, pl: 1.5 } : undefined}
              data-testid="public-company-section-about"
            >{t('section.about')}</Typography>
            <Typography variant="body1" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>
              {company.description}
            </Typography>
          </Paper>
        )}

        {company.countries.length > 0 && (
          <Paper elevation={1} sx={{ p: 3, mb: 3 }} data-testid="public-company-countries">
            <Stack direction="row" alignItems="center" spacing={1} sx={{ mb: 2 }}>
              <PublicIcon color="secondary" />
              <Typography variant="h6" fontWeight={600}>
                {t('section.countries', { count: company.countries.length })}
              </Typography>
            </Stack>
            <Stack direction="row" flexWrap="wrap" gap={0.5}>
              {company.countries.map((c) => (
                <Chip
                  key={c}
                  label={c}
                  size="small"
                  variant={c === company.country ? 'filled' : 'outlined'}
                  color={c === company.country ? 'secondary' : 'default'}
                />
              ))}
            </Stack>
          </Paper>
        )}

        <Paper elevation={1} sx={{ p: 3, mb: 3 }} data-testid="public-company-jobs">
          <Stack direction="row" alignItems="center" spacing={1} sx={{ mb: 2 }}>
            <WorkOutlineIcon color="primary" />
            <Typography variant="h6" fontWeight={600}>
              {t('section.jobs', { count: company.activeJobs.length })}
            </Typography>
          </Stack>

          {company.activeJobs.length === 0 ? (
            <Typography variant="body2" color="text.secondary">
              {t('jobs.empty')}
            </Typography>
          ) : (
            <Stack spacing={1.5}>
              {company.activeJobs.map((job, idx) => (
                <Box key={job.id}>
                  {idx > 0 && <Divider sx={{ mb: 1.5 }} />}
                  <Card variant="outlined" data-testid={`public-company-job-${job.slug}`}>
                    <CardActionArea component={Link} to={`/jobs/${job.slug}`}>
                      <CardContent>
                        <Typography variant="subtitle1" fontWeight={600}>
                          {job.title}
                        </Typography>
                        <Stack direction="row" spacing={1.5} flexWrap="wrap" useFlexGap sx={{ mt: 0.5 }}>
                          {job.location && (
                            <Typography variant="caption" color="text.secondary">
                              {job.location}
                            </Typography>
                          )}
                          {job.workModel && (
                            <Chip label={job.workModel} size="small" variant="outlined" />
                          )}
                          {job.experienceLevel && (
                            <Chip label={job.experienceLevel} size="small" color="primary" variant="outlined" />
                          )}
                        </Stack>
                        {job.requiredSkills && job.requiredSkills.length > 0 && (
                          <Stack direction="row" flexWrap="wrap" gap={0.5} sx={{ mt: 1 }}>
                            {job.requiredSkills.slice(0, 5).map((s) => (
                              <Chip key={s} label={s} size="small" />
                            ))}
                            {job.requiredSkills.length > 5 && (
                              <Chip label={`+${job.requiredSkills.length - 5}`} size="small" variant="outlined" />
                            )}
                          </Stack>
                        )}
                      </CardContent>
                    </CardActionArea>
                  </Card>
                </Box>
              ))}
            </Stack>
          )}
        </Paper>
      </Container>
    </Box>
    </BrandedThemeProvider>
  );
}
