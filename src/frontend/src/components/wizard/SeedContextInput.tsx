import React from 'react';
import { Box, TextField, Typography, Chip } from '@mui/material';
import { useTranslation } from 'react-i18next';
import { SEED_CONTEXT_MAX, SEED_CONTEXT_WARN_AT } from './wizardConstants';

interface Props {
  title: string;
  onTitleChange: (value: string) => void;
  seed: string;
  onSeedChange: (value: string) => void;
}

/**
 * Wave 31 — wizard step 1. Title (required) + free-form seed context
 * (optional, 2000-char hard cap). Char counter goes amber at 1800.
 *
 * Server-side enforcement: {@code @Size(max=2000)} on
 * {@code AiJobDescriptionRequest.seedContext} → 400
 * {@code application/problem+json} {@code code: "context_too_long"}.
 * UI cap is a friendlier first line of defence.
 */
export const SeedContextInput: React.FC<Props> = ({ title, onTitleChange, seed, onSeedChange }) => {
  const { t } = useTranslation('jobWizard');
  const length = seed.length;
  const overWarn = length >= SEED_CONTEXT_WARN_AT;
  const overCap = length >= SEED_CONTEXT_MAX;

  return (
    <Box sx={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
      <Typography variant="h6">{t('step1.title')}</Typography>
      <Typography variant="body2" color="text.secondary">{t('step1.helper')}</Typography>
      <TextField
        label={t('step1.titleLabel')}
        value={title}
        onChange={(e) => onTitleChange(e.target.value)}
        required
        fullWidth
        placeholder={t('step1.titlePlaceholder') as string}
        inputProps={{ 'data-testid': 'wizard-job-title' }}
      />
      <Box>
        <TextField
          label={t('step1.seedLabel')}
          value={seed}
          onChange={(e) => onSeedChange(e.target.value.slice(0, SEED_CONTEXT_MAX))}
          fullWidth
          multiline
          minRows={6}
          placeholder={t('step1.placeholder') as string}
          inputProps={{ maxLength: SEED_CONTEXT_MAX, 'data-testid': 'wizard-seed-context' }}
        />
        <Box sx={{ display: 'flex', justifyContent: 'space-between', mt: 0.5 }}>
          <Typography variant="caption" color="text.secondary">
            {t('step1.charCount', { count: length, max: SEED_CONTEXT_MAX })}
          </Typography>
          {overWarn && (
            <Chip
              label={overCap ? t('step1.atLimit') : t('step1.warnAtLimit')}
              color={overCap ? 'error' : 'warning'}
              size="small"
              data-testid="wizard-seed-warn"
            />
          )}
        </Box>
      </Box>
    </Box>
  );
};
