import React from 'react';
import { Box, MenuItem, TextField, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material';
import { useTranslation } from 'react-i18next';
import { ROLE_FAMILIES, SENIORITY_LEVELS } from './wizardConstants';

interface Props {
  roleFamily: string;
  onRoleFamilyChange: (value: string) => void;
  seniority: string;
  onSeniorityChange: (value: string) => void;
}

/**
 * Wave 31 — wizard step 2. Role family + seniority picker.
 * Both are structured signals fed back to the LLM prompt and used as
 * cache-key components for the salary suggestion.
 */
export const SeniorityPicker: React.FC<Props> = ({
  roleFamily, onRoleFamilyChange, seniority, onSeniorityChange,
}) => {
  const { t } = useTranslation('jobWizard');

  return (
    <Box sx={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
      <Typography variant="h6">{t('step2.title')}</Typography>
      <TextField
        select
        label={t('step2.roleFamilyLabel')}
        value={roleFamily}
        onChange={(e) => onRoleFamilyChange(e.target.value)}
        fullWidth
        inputProps={{ 'data-testid': 'wizard-role-family' }}
      >
        <MenuItem value="">—</MenuItem>
        {ROLE_FAMILIES.map((r) => (
          <MenuItem key={r} value={r}>{t(`step2.roleFamily.${r}`, { defaultValue: r })}</MenuItem>
        ))}
      </TextField>
      <Box>
        <Typography variant="body2" sx={{ mb: 1 }}>{t('step2.seniorityLabel')}</Typography>
        <ToggleButtonGroup
          value={seniority}
          exclusive
          onChange={(_, value) => { if (value) onSeniorityChange(value); }}
          aria-label={t('step2.seniorityLabel') as string}
          sx={{ flexWrap: 'wrap' }}
        >
          {SENIORITY_LEVELS.map((s) => (
            <ToggleButton key={s} value={s} data-testid={`wizard-seniority-${s}`}>
              {t(`step2.seniority.${s}`, { defaultValue: s })}
            </ToggleButton>
          ))}
        </ToggleButtonGroup>
      </Box>
    </Box>
  );
};
