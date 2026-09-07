import React from 'react';
import {
  Box,
  Button,
  Card,
  CardContent,
  Typography,
  Avatar,
  Chip,
  Stack,
  Paper,
  Divider,
} from '@mui/material';
import { useTheme, alpha } from '@mui/material/styles';
import ChatBubbleOutlineIcon from '@mui/icons-material/ChatBubbleOutline';
import LaunchIcon from '@mui/icons-material/Launch';
import WorkOutlineIcon from '@mui/icons-material/WorkOutline';
import LocationOnIcon from '@mui/icons-material/LocationOn';
import AttachMoneyIcon from '@mui/icons-material/AttachMoney';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import ChatIcon from '@mui/icons-material/Chat';
import CloseIcon from '@mui/icons-material/Close';
import { useTranslation } from 'react-i18next';
import { isValidHex } from '../../../utils/wcagContrast';

/**
 * Wave 30.4 — the 3 mocks (Company / Job / Chat) extracted from the standalone
 * branding preview page so they can be reused inside the Customize Branding
 * dialog. Each mock receives a {@link BrandingSnapshot} prop and renders
 * brand-aware (falls back to MUI primary when brandColor is unset/invalid).
 *
 * Wave 30.5 (Issue C) — JobMock beefed up to mirror PublicJobPage:
 * brand-bordered hero card, title + meta chips (location/salary/level),
 * description section with borderLeft accent, mini Apply button, and a
 * mini JobFitCTA replicating the gradient + hover pattern from JobFitCTA.
 */

export interface BrandingSnapshot {
  name: string;
  slug: string;
  brandColor: string;
  tagline: string;
  agentName: string;
  logoUrl: string;
  heroImageUrl: string;
  description: string;
}

export const EMPTY_SNAPSHOT: BrandingSnapshot = {
  name: '',
  slug: 'preview',
  brandColor: '',
  tagline: '',
  agentName: '',
  logoUrl: '',
  heroImageUrl: '',
  description: '',
};

function initialsFor(name: string): string {
  return (name || '?')
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();
}

function useDerived(snapshot: BrandingSnapshot) {
  const { t } = useTranslation('company');
  const safeColor = isValidHex(snapshot.brandColor) ? snapshot.brandColor : null;
  const accent = safeColor ?? '#1976d2';
  const initials = initialsFor(snapshot.name);
  const agentLabel =
    (snapshot.agentName || '').trim() ||
    t('branding.previewDefaultAgent', { defaultValue: 'your AI agent' });
  const displayName =
    snapshot.name || t('branding.preview.companyPlaceholder', { defaultValue: 'Your Company' });
  return { safeColor, accent, initials, agentLabel, displayName, t };
}

export const CompanyMock: React.FC<{ snapshot: BrandingSnapshot }> = ({ snapshot }) => {
  const { safeColor, accent, initials, agentLabel, displayName, t } = useDerived(snapshot);
  return (
    <Card
      variant="outlined"
      sx={{
        mb: 3,
        overflow: 'hidden',
        ...(safeColor ? { borderTop: `4px solid ${safeColor}` } : {}),
      }}
      data-testid="preview-section-company"
    >
      <CardContent>
        <Typography variant="overline" color="text.secondary">
          {t('branding.preview.companyMockTitle', { defaultValue: 'Company page' })}
        </Typography>
        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 2 }}>
          {t('branding.preview.companyMockSubtitle', {
            defaultValue: 'How candidates see your company at /companies/{{slug}}',
            slug: snapshot.slug,
          })}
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
          label={t('branding.previewAgentChip', {
            defaultValue: 'Talk to {{agentName}}',
            agentName: agentLabel,
          })}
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
  );
};

/**
 * Mini JobFitCTA — clones JobFitCTA.tsx gradient + hover pattern using
 * theme.palette.primary (BrandedThemeProvider sets it from snapshot.brandColor).
 * Static — no real interactivity. Pure visual fidelity for the preview pane.
 */
const MiniJobFitCTA: React.FC = () => {
  const { t } = useTranslation('company');
  const theme = useTheme();
  const primary = theme.palette.primary.main;
  const primaryDark = theme.palette.primary.dark;
  return (
    <Box
      sx={{
        mt: 2,
        p: 2,
        borderRadius: 2,
        background: `linear-gradient(135deg, ${primary} 0%, ${primaryDark} 50%, ${primaryDark} 100%)`,
        color: theme.palette.primary.contrastText,
        transition: 'transform 0.2s, box-shadow 0.2s',
        '&:hover': {
          transform: 'translateY(-2px)',
          boxShadow: `0 6px 18px ${alpha(primary, 0.4)}`,
        },
      }}
      data-testid="preview-job-fit-cta"
    >
      <Stack direction="row" alignItems="center" spacing={1.5}>
        <ChatIcon sx={{ fontSize: 28 }} />
        <Box sx={{ flex: 1, minWidth: 0 }}>
          <Typography variant="subtitle2" fontWeight={700} sx={{ lineHeight: 1.2 }}>
            {t('branding.preview.jobMockFitCtaTitle', {
              defaultValue: 'Talk to the AI about this role',
            })}
          </Typography>
          <Typography variant="caption" sx={{ opacity: 0.9, display: 'block' }}>
            {t('branding.preview.jobMockFitCtaSubtitle', {
              defaultValue: 'Get an instant fit score and tailored questions.',
            })}
          </Typography>
        </Box>
        <Button
          size="small"
          variant="contained"
          tabIndex={-1}
          sx={{
            bgcolor: 'white',
            color: 'primary.dark',
            fontWeight: 700,
            textTransform: 'none',
            whiteSpace: 'nowrap',
            '&:hover': { bgcolor: 'rgba(255,255,255,0.9)' },
          }}
          data-testid="preview-job-fit-cta-button"
        >
          {t('branding.preview.jobMockFitCtaButton', { defaultValue: 'Start chat' })}
        </Button>
      </Stack>
    </Box>
  );
};

export const JobMock: React.FC<{ snapshot: BrandingSnapshot }> = ({ snapshot }) => {
  const { safeColor, initials, displayName, t } = useDerived(snapshot);
  const headingAccent = safeColor ?? undefined;
  return (
    <Card
      variant="outlined"
      sx={{
        mb: 3,
        overflow: 'hidden',
        ...(safeColor ? { borderTop: `4px solid ${safeColor}` } : {}),
      }}
      data-testid="preview-section-job"
    >
      <CardContent>
        <Typography variant="overline" color="text.secondary">
          {t('branding.preview.jobMockTitle', { defaultValue: 'Job posting page' })}
        </Typography>
        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 2 }}>
          {t('branding.preview.jobMockSubtitle', {
            defaultValue: 'How a job listing appears at /jobs/{{slug}}/...',
            slug: snapshot.slug,
          })}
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
              <Typography
                variant="h6"
                fontWeight={700}
                sx={{ mt: 0.5 }}
                data-testid="preview-job-title"
              >
                {t('branding.preview.jobMockExampleTitle', {
                  defaultValue: 'Senior Engineer (preview)',
                })}
              </Typography>
              <Stack direction="row" spacing={1} sx={{ mt: 0.75, flexWrap: 'wrap' }} useFlexGap>
                <Chip
                  label={t('branding.preview.jobMockStatusActive', { defaultValue: 'ACTIVE' })}
                  size="small"
                  color="success"
                  icon={<WorkOutlineIcon />}
                />
                <Chip
                  icon={<LocationOnIcon />}
                  label={t('branding.preview.jobMockExampleLocation', {
                    defaultValue: 'Remote · Worldwide',
                  })}
                  size="small"
                  variant="outlined"
                />
                <Chip
                  icon={<AttachMoneyIcon />}
                  label={t('branding.preview.jobMockExampleSalary', {
                    defaultValue: '$120k – $160k',
                  })}
                  size="small"
                  variant="outlined"
                />
                <Chip
                  label={t('branding.preview.jobMockExampleSeniority', {
                    defaultValue: 'Senior',
                  })}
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
            <Button
              variant="contained"
              color="primary"
              size="small"
              startIcon={<HowToRegIcon />}
              tabIndex={-1}
              sx={{
                whiteSpace: 'nowrap',
                alignSelf: 'flex-start',
                textTransform: 'none',
                fontWeight: 600,
              }}
              data-testid="preview-job-apply-button"
            >
              {t('branding.preview.jobMockApplyCta', { defaultValue: 'Apply now' })}
            </Button>
          </Stack>

          {/* Description section — borderLeft heading accent matches W30.3 deep-render contract */}
          <Box sx={{ mt: 2.5 }}>
            <Typography
              variant="subtitle2"
              fontWeight={700}
              sx={{
                mb: 1,
                ...(headingAccent
                  ? { borderLeft: `3px solid ${headingAccent}`, pl: 1.5 }
                  : { pl: 0 }),
              }}
              data-testid="preview-job-section-description"
            >
              {t('branding.preview.jobMockDescriptionHeading', { defaultValue: 'About the job' })}
            </Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
              {t('branding.preview.jobMockDescriptionBody', {
                defaultValue:
                  "We're hiring a senior engineer to help us scale our platform. You'll own end-to-end delivery, mentor teammates, and shape the technical direction.",
              })}
            </Typography>
            <Typography variant="body2" color="text.secondary">
              {t('branding.preview.jobMockDescriptionBody2', {
                defaultValue:
                  "You'll work with a small, senior team that values pragmatism, fast feedback loops, and shipping product that customers actually use.",
              })}
            </Typography>
          </Box>

          {/* Required skills section — 2 outlined chips with brand-color border */}
          <Box sx={{ mt: 2 }}>
            <Typography
              variant="subtitle2"
              fontWeight={700}
              sx={{
                mb: 1,
                ...(headingAccent
                  ? { borderLeft: `3px solid ${headingAccent}`, pl: 1.5 }
                  : { pl: 0 }),
              }}
              data-testid="preview-job-section-skills"
            >
              {t('branding.preview.jobMockSkillsHeading', { defaultValue: 'Required skills' })}
            </Typography>
            <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap' }} useFlexGap>
              <Chip
                label={t('branding.preview.jobMockSkill1', { defaultValue: 'TypeScript' })}
                size="small"
                variant="outlined"
                sx={safeColor ? { borderColor: safeColor, color: safeColor } : {}}
                data-testid="preview-job-skill-1"
              />
              <Chip
                label={t('branding.preview.jobMockSkill2', { defaultValue: 'React' })}
                size="small"
                variant="outlined"
                sx={safeColor ? { borderColor: safeColor, color: safeColor } : {}}
                data-testid="preview-job-skill-2"
              />
            </Stack>
          </Box>

          {/* Mini JobFitCTA — gradient + hover replicating JobFitCTA.tsx */}
          <MiniJobFitCTA />

          {/* Hint at requirements / benefits sections (don't replicate fully — out of scope) */}
          <Divider sx={{ my: 2 }} />
          <Typography
            variant="caption"
            color="text.secondary"
            sx={{ display: 'block', fontStyle: 'italic' }}
          >
            {t('branding.preview.jobMockMoreSections', {
              defaultValue: 'Requirements, benefits, and other sections appear below on the live page.',
            })}
          </Typography>
        </Paper>
      </CardContent>
    </Card>
  );
};

export const ChatMock: React.FC<{ snapshot: BrandingSnapshot }> = ({ snapshot }) => {
  const { safeColor, initials, agentLabel, displayName, t } = useDerived(snapshot);
  return (
    <Card variant="outlined" sx={{ mb: 3 }} data-testid="preview-section-chat">
      <CardContent>
        <Typography variant="overline" color="text.secondary">
          {t('branding.preview.chatMockTitle', { defaultValue: 'Chat widget' })}
        </Typography>
        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 2 }}>
          {t('branding.preview.chatMockSubtitle', {
            defaultValue: 'How the AI chat widget appears to candidates.',
          })}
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
                sx={{
                  width: 32,
                  height: 32,
                  bgcolor: 'rgba(255,255,255,0.2)',
                  color: '#fff',
                  fontSize: '0.75rem',
                  fontWeight: 700,
                }}
              >
                {initials}
              </Avatar>
              <Box>
                <Typography variant="subtitle2" fontWeight={700}>
                  {t('branding.previewAgentChip', {
                    defaultValue: 'Talk to {{agentName}}',
                    agentName: agentLabel,
                  })}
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
                  defaultValue:
                    "Hi! I'm {{agentName}}. How can I help you learn more about {{companyName}}?",
                  agentName: agentLabel,
                  companyName: displayName,
                })}
              </Typography>
            </Box>
          </Box>
        </Paper>
      </CardContent>
    </Card>
  );
};
