import React from 'react';
import { Box, LinearProgress, Stack, Typography, Chip, Tooltip } from '@mui/material';
import { useTranslation } from 'react-i18next';
import type { JobTransparencyBadge } from '../../types/jobPosting';

/**
 * Spec 029 / Wave 32 — live Reverse Fit Score meter for the admin job
 * form. Renders above (or alongside) the Reverse Fit Details accordion;
 * the score updates as the recruiter fills fields.
 *
 * <p>Color tiers match the public {@code TransparencyPanel}:
 *   green ≥ 80 (Transparent), amber 50–79, gray < 50.
 *
 * <p>Subpath-aware by default: this component renders no internal links.
 */
export interface TransparencyMeterProps {
  badge: JobTransparencyBadge | null;
}

function colorForScore(score: number): 'success' | 'warning' | 'inherit' {
  if (score >= 80) return 'success';
  if (score >= 50) return 'warning';
  return 'inherit';
}

export const TransparencyMeter: React.FC<TransparencyMeterProps> = ({ badge }) => {
  const { t } = useTranslation('reverseFit');
  if (badge === null) {
    return (
      <Box
        data-testid="transparency-meter-loading"
        sx={{
          mt: 2, mb: 2, p: 2,
          border: '1px dashed',
          borderColor: 'divider',
          borderRadius: 1,
        }}
      >
        <Typography variant="body2" color="text.secondary">
          {t('meter.loading')}
        </Typography>
      </Box>
    );
  }
  const color = colorForScore(badge.score);
  return (
    <Box
      data-testid="transparency-meter"
      sx={{
        mt: 2, mb: 2, p: 2,
        border: '1px solid',
        borderColor: 'divider',
        borderRadius: 1,
        bgcolor: 'background.paper',
      }}
    >
      <Stack direction="row" alignItems="center" justifyContent="space-between" spacing={2}>
        <Stack direction="row" alignItems="center" spacing={1}>
          <Typography variant="subtitle1" fontWeight={600}>
            {t('meter.title')}
          </Typography>
          <Tooltip title={t('meter.tooltip')}>
            <Typography
              variant="body2"
              color="text.secondary"
              data-testid="transparency-meter-score"
              sx={{ fontWeight: 700 }}
            >
              {badge.score}%
            </Typography>
          </Tooltip>
        </Stack>
        {badge.isTransparent && (
          <Chip
            label={t('meter.transparentBadge')}
            color="success"
            size="small"
            data-testid="transparency-meter-transparent-chip"
          />
        )}
      </Stack>
      <LinearProgress
        variant="determinate"
        value={badge.score}
        color={color}
        sx={{ mt: 1.5, height: 8, borderRadius: 4 }}
      />
      {!badge.isTransparent && badge.missingFieldHints.length > 0 && (
        <Stack direction="row" spacing={0.5} flexWrap="wrap" useFlexGap sx={{ mt: 1.5 }}>
          <Typography variant="caption" color="text.secondary" sx={{ mr: 0.5 }}>
            {t('meter.fillToReach')}
          </Typography>
          {badge.missingFieldHints.map((f) => (
            <Chip
              key={f}
              label={t(`meter.hints.${f}`, { defaultValue: f })}
              size="small"
              variant="outlined"
              data-testid={`transparency-meter-hint-${f}`}
            />
          ))}
        </Stack>
      )}
    </Box>
  );
};

export default TransparencyMeter;
