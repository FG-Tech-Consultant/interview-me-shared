import React, { useEffect, useState } from 'react';
import {
  Box,
  Container,
  Card,
  CardContent,
  Typography,
  Avatar,
  Chip,
  Stack,
  Alert,
  Paper,
  Divider,
} from '@mui/material';
import ChatBubbleOutlineIcon from '@mui/icons-material/ChatBubbleOutline';
import LaunchIcon from '@mui/icons-material/Launch';
import WorkOutlineIcon from '@mui/icons-material/WorkOutline';
import CloseIcon from '@mui/icons-material/Close';
import { Helmet } from 'react-helmet-async';
import { useTranslation } from 'react-i18next';
import { isValidHex, meetsAAAgainstWhite } from '../utils/wcagContrast';

/**
 * Wave 30.2 — standalone branding preview opened in a new tab/window from
 * CompanyProfilePage. Reads the initial snapshot from sessionStorage and
 * subscribes to a same-origin BroadcastChannel for live form-edit updates.
 */

interface BrandingSnapshot {
  name: string;
  slug: string;
  brandColor: string;
  tagline: string;
  agentName: string;
  logoUrl: string;
  heroImageUrl: string;
  description: string;
}

const STORAGE_KEY = 'branding-preview-state';
const CHANNEL_NAME = 'interview-me-branding-preview';

const EMPTY: BrandingSnapshot = {
  name: '',
  slug: 'preview',
  brandColor: '',
  tagline: '',
  agentName: '',
  logoUrl: '',
  heroImageUrl: '',
  description: '',
};

function readSnapshot(): BrandingSnapshot {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    if (!raw) return EMPTY;
    const parsed = JSON.parse(raw);
    return { ...EMPTY, ...parsed };
  } catch {
    return EMPTY;
  }
}

function initialsFor(name: string): string {
  return (name || '?')
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();
}

const CompanyBrandingPreviewPage: React.FC = () => {
  const { t } = useTranslation('company');
  const [snapshot, setSnapshot] = useState<BrandingSnapshot>(() => readSnapshot());

  useEffect(() => {
    let channel: BroadcastChannel | null = null;
    try {
      channel = new BroadcastChannel(CHANNEL_NAME);
      channel.onmessage = (event) => {
        if (event.data && typeof event.data === 'object') {
          setSnapshot((prev) => ({ ...prev, ...event.data }));
        }
      };
    } catch {
      // BroadcastChannel may be unavailable; preview just stays static.
    }
    return () => {
      try {
        channel?.close();
      } catch {
        // ignore
      }
    };
  }, []);

  const safeColor = isValidHex(snapshot.brandColor) ? snapshot.brandColor : null;
  const accent = safeColor ?? '#1976d2';
  const contrastBad =
    Boolean(snapshot.brandColor) &&
    isValidHex(snapshot.brandColor) &&
    !meetsAAAgainstWhite(snapshot.brandColor);

  const initials = initialsFor(snapshot.name);
  const agentLabel =
    (snapshot.agentName || '').trim() ||
    t('branding.previewDefaultAgent', { defaultValue: 'your AI agent' });
  const displayName = snapshot.name || t('branding.preview.companyPlaceholder', { defaultValue: 'Your Company' });

  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default', py: 4 }}>
      <Helmet>
        <title>{t('branding.preview.title', { defaultValue: 'Branding preview' })} — Interview Me</title>
      </Helmet>
      <Container maxWidth="md" sx={{ maxWidth: 900 }}>
        <Box sx={{ mb: 3 }}>
          <Typography variant="h4" fontWeight={700} gutterBottom data-testid="branding-preview-title">
            {t('branding.preview.title', { defaultValue: 'Branding preview' })}
          </Typography>
          <Typography variant="body1" color="text.secondary">
            {t('branding.preview.subtitle', {
              defaultValue: 'Live preview of how your branding appears across the platform. Updates as you edit the form in the other tab.',
            })}
          </Typography>
        </Box>

        {contrastBad && (
          <Alert severity="warning" sx={{ mb: 3 }} data-testid="branding-preview-wcag-warning">
            {t('branding.preview.wcagWarning', {
              defaultValue: 'Brand color contrast is below WCAG AA — text on chat headers and chips may be hard to read.',
            })}
          </Alert>
        )}

        {/* Section 1 — Company page mock */}
        <Card
          variant="outlined"
          sx={{ mb: 3, overflow: 'hidden', ...(safeColor ? { borderTop: `4px solid ${safeColor}` } : {}) }}
          data-testid="preview-section-company"
        >
          <CardContent>
            <Typography variant="overline" color="text.secondary">
              {t('branding.preview.companyMockTitle', { defaultValue: 'Company page' })}
            </Typography>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 2 }}>
              {t('branding.preview.companyMockSubtitle', { defaultValue: 'How candidates see your company at /companies/{{slug}}', slug: snapshot.slug })}
            </Typography>
            <Box
              sx={{
                height: 140,
                width: '100%',
                borderRadius: 1,
                backgroundImage: snapshot.heroImageUrl
                  ? `linear-gradient(rgba(0,0,0,0.15), rgba(0,0,0,0.15)), url(${snapshot.heroImageUrl})`
                  : `linear-gradient(135deg, ${accent} 0%, ${accent}66 100%)`,
                backgroundSize: 'cover',
                backgroundPosition: 'center',
                mb: 2,
              }}
              data-testid="preview-company-hero"
            />
            <Stack direction="row" spacing={2} alignItems="center" sx={{ mb: 1.5 }}>
              <Avatar
                src={snapshot.logoUrl || undefined}
                sx={{
                  width: 80,
                  height: 80,
                  bgcolor: safeColor ?? 'secondary.main',
                  fontSize: '1.5rem',
                  fontWeight: 700,
                }}
              >
                {initials}
              </Avatar>
              <Box sx={{ flex: 1, minWidth: 0 }}>
                <Typography variant="h5" fontWeight={700} noWrap>
                  {displayName}
                </Typography>
                {snapshot.tagline && (
                  <Typography variant="subtitle2" color="text.secondary" noWrap>
                    {snapshot.tagline}
                  </Typography>
                )}
              </Box>
            </Stack>
            <Chip
              icon={<ChatBubbleOutlineIcon />}
              label={t('branding.previewAgentChip', { defaultValue: 'Talk to {{agentName}}', agentName: agentLabel })}
              size="small"
              sx={{
                ...(safeColor
                  ? {
                      bgcolor: safeColor,
                      color: '#fff',
                      '& .MuiChip-icon': { color: '#fff' },
                      '&:hover': { bgcolor: safeColor },
                    }
                  : {}),
              }}
            />
            {snapshot.description && (
              <>
                <Divider sx={{ my: 2 }} />
                <Typography variant="body2" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>
                  {snapshot.description.slice(0, 240)}
                  {snapshot.description.length > 240 ? '…' : ''}
                </Typography>
              </>
            )}
          </CardContent>
        </Card>

        {/* Section 2 — Job posting page mock */}
        <Card variant="outlined" sx={{ mb: 3 }} data-testid="preview-section-job">
          <CardContent>
            <Typography variant="overline" color="text.secondary">
              {t('branding.preview.jobMockTitle', { defaultValue: 'Job posting page' })}
            </Typography>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 2 }}>
              {t('branding.preview.jobMockSubtitle', { defaultValue: 'How a job listing appears at /jobs/{{slug}}/...', slug: snapshot.slug })}
            </Typography>
            <Paper
              variant="outlined"
              sx={{
                p: 2.5,
                ...(safeColor ? { borderLeft: `4px solid ${safeColor}` } : {}),
              }}
            >
              <Stack direction="row" spacing={2} alignItems="flex-start">
                <Avatar
                  src={snapshot.logoUrl || undefined}
                  variant="rounded"
                  sx={{
                    width: 48,
                    height: 48,
                    bgcolor: safeColor ?? 'secondary.main',
                    fontSize: '1rem',
                    fontWeight: 700,
                  }}
                >
                  {initials}
                </Avatar>
                <Box sx={{ flex: 1, minWidth: 0 }}>
                  <Stack direction="row" spacing={1} alignItems="center" sx={{ flexWrap: 'wrap' }}>
                    <Typography
                      variant="body2"
                      sx={{
                        color: safeColor ?? 'primary.main',
                        fontWeight: 600,
                        display: 'inline-flex',
                        alignItems: 'center',
                        gap: 0.5,
                      }}
                    >
                      <LaunchIcon fontSize="inherit" /> {displayName}
                    </Typography>
                  </Stack>
                  <Typography variant="h6" fontWeight={700} sx={{ mt: 0.5 }}>
                    {t('branding.preview.jobMockExampleTitle', { defaultValue: 'Senior Engineer (preview)' })}
                  </Typography>
                  <Stack direction="row" spacing={1} sx={{ mt: 0.5, flexWrap: 'wrap' }}>
                    <Chip
                      label={t('branding.preview.jobMockStatusActive', { defaultValue: 'ACTIVE' })}
                      size="small"
                      color="success"
                      icon={<WorkOutlineIcon />}
                    />
                    <Chip
                      label={t('branding.preview.jobMockExampleLocation', { defaultValue: 'Remote · Worldwide' })}
                      size="small"
                      variant="outlined"
                    />
                  </Stack>
                  {snapshot.tagline && (
                    <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
                      {snapshot.tagline}
                    </Typography>
                  )}
                </Box>
              </Stack>
            </Paper>
          </CardContent>
        </Card>

        {/* Section 3 — Chat widget mock */}
        <Card variant="outlined" sx={{ mb: 3 }} data-testid="preview-section-chat">
          <CardContent>
            <Typography variant="overline" color="text.secondary">
              {t('branding.preview.chatMockTitle', { defaultValue: 'Chat widget' })}
            </Typography>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 2 }}>
              {t('branding.preview.chatMockSubtitle', { defaultValue: 'How the AI chat widget appears to candidates.' })}
            </Typography>
            <Paper
              elevation={4}
              sx={{
                width: { xs: '100%', sm: 360 },
                maxWidth: '100%',
                borderRadius: 2,
                overflow: 'hidden',
                mx: { xs: 0, sm: 'auto' },
              }}
            >
              <Box
                sx={{
                  bgcolor: safeColor ?? 'primary.main',
                  color: '#fff',
                  px: 2,
                  py: 1.5,
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                }}
              >
                <Stack direction="row" alignItems="center" spacing={1}>
                  <Avatar
                    src={snapshot.logoUrl || undefined}
                    sx={{ width: 32, height: 32, bgcolor: 'rgba(255,255,255,0.2)', color: '#fff', fontSize: '0.75rem', fontWeight: 700 }}
                  >
                    {initials}
                  </Avatar>
                  <Box>
                    <Typography variant="subtitle2" fontWeight={700}>
                      {t('branding.previewAgentChip', { defaultValue: 'Talk to {{agentName}}', agentName: agentLabel })}
                    </Typography>
                    <Typography variant="caption" sx={{ opacity: 0.85 }}>
                      {displayName}
                    </Typography>
                  </Box>
                </Stack>
                <CloseIcon fontSize="small" sx={{ opacity: 0.7 }} />
              </Box>
              <Box sx={{ bgcolor: '#fafafa', p: 2, minHeight: 140 }}>
                <Box
                  sx={{
                    display: 'inline-block',
                    bgcolor: '#fff',
                    border: '1px solid',
                    borderColor: 'divider',
                    px: 1.5,
                    py: 1,
                    borderRadius: 2,
                    maxWidth: '80%',
                  }}
                >
                  <Typography variant="body2">
                    {t('branding.preview.chatMockGreeting', {
                      defaultValue: 'Hi! I\'m {{agentName}}. How can I help you learn more about {{companyName}}?',
                      agentName: agentLabel,
                      companyName: displayName,
                    })}
                  </Typography>
                </Box>
              </Box>
            </Paper>
          </CardContent>
        </Card>
      </Container>
    </Box>
  );
};

export default CompanyBrandingPreviewPage;
