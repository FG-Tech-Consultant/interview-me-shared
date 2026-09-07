import React from 'react';
import { Box, Card, Typography, Avatar, Chip, Stack, Alert } from '@mui/material';
import ChatBubbleOutlineIcon from '@mui/icons-material/ChatBubbleOutline';
import { useTranslation } from 'react-i18next';
import { isValidHex, meetsAAAgainstWhite } from '../../utils/wcagContrast';

interface BrandingPreviewProps {
  name: string;
  logoUrl: string;
  brandColor: string;
  heroImageUrl: string;
  tagline: string;
  agentName: string;
}

/**
 * Wave 30.1 — sticky live-preview pane on CompanyProfilePage Custom Branding.
 * Mirrors the hero rendering of /companies/:slug. Memoized so we only re-render
 * when one of the watched form fields changes.
 */
const BrandingPreviewInner: React.FC<BrandingPreviewProps> = ({
  name,
  logoUrl,
  brandColor,
  heroImageUrl,
  tagline,
  agentName,
}) => {
  const { t } = useTranslation('company');

  const safeColor = isValidHex(brandColor) ? brandColor : null;
  const contrastBad = Boolean(brandColor) && isValidHex(brandColor) && !meetsAAAgainstWhite(brandColor);

  const initials = (name || '?')
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();

  const agentLabel = (agentName || '').trim() || t('branding.previewDefaultAgent', { defaultValue: 'your AI agent' });

  return (
    <Card
      variant="outlined"
      sx={{
        position: { md: 'sticky' },
        top: { md: 16 },
        overflow: 'hidden',
        ...(safeColor ? { borderTop: `4px solid ${safeColor}` } : {}),
      }}
      data-testid="company-branding-preview"
    >
      <Typography variant="overline" sx={{ display: 'block', px: 2, pt: 1.5, color: 'text.secondary' }}>
        {t('branding.previewLabel', { defaultValue: 'Live preview' })}
      </Typography>
      <Box
        sx={{
          height: 100,
          width: '100%',
          backgroundImage: heroImageUrl
            ? `linear-gradient(rgba(0,0,0,0.15), rgba(0,0,0,0.15)), url(${heroImageUrl})`
            : `linear-gradient(135deg, ${safeColor ?? '#1976d2'} 0%, ${safeColor ?? '#1976d2'}66 100%)`,
          backgroundSize: 'cover',
          backgroundPosition: 'center',
        }}
        data-testid="company-branding-preview-hero"
      />
      <Box sx={{ p: 2 }}>
        <Stack direction="row" spacing={2} alignItems="center" sx={{ mb: 1 }}>
          <Avatar
            src={logoUrl || undefined}
            sx={{
              width: 56,
              height: 56,
              bgcolor: safeColor ?? 'secondary.main',
              fontSize: '1.25rem',
              fontWeight: 700,
            }}
          >
            {initials}
          </Avatar>
          <Box sx={{ flex: 1, minWidth: 0 }}>
            <Typography variant="h6" fontWeight={700} noWrap>
              {name || '—'}
            </Typography>
            {tagline && (
              <Typography
                variant="body2"
                color="text.secondary"
                noWrap
                data-testid="company-branding-preview-tagline"
              >
                {tagline}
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
          data-testid="company-branding-preview-agent-chip"
        />
        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
          {t('branding.previewHelper', {
            defaultValue: 'Updates as you type. This is what candidates will see on your public company page.',
          })}
        </Typography>
        {contrastBad && (
          <Alert
            severity="warning"
            sx={{ mt: 1.5 }}
            data-testid="company-branding-preview-color-warning"
          >
            {t('branding.previewContrastWarning', {
              defaultValue: 'Color contrast is below WCAG AA — text on chat headers may be hard to read.',
            })}
          </Alert>
        )}
      </Box>
    </Card>
  );
};

export const BrandingPreview = React.memo(BrandingPreviewInner);
