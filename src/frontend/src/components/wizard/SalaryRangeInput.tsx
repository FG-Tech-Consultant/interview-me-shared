import React from 'react';
import {
  Accordion, AccordionDetails, AccordionSummary, Alert, Box, Checkbox,
  CircularProgress, FormControlLabel, MenuItem, TextField, Typography,
} from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { salaryApi } from '../../api/salaryApi';
import type { SalarySuggestion } from '../../types/jobPosting';
import { COMMON_CURRENCIES, currencyFromCountry } from './wizardConstants';

interface Props {
  roleFamily: string;
  seniority: string;
  countryIso2: string;
  admin1Code: string;
  workModel: string;
  currency: string;
  onCurrencyChange: (value: string) => void;
  min: number | null;
  onMinChange: (value: number | null) => void;
  max: number | null;
  onMaxChange: (value: number | null) => void;
  publish: boolean;
  onPublishChange: (value: boolean) => void;
  reasoning: string;
  onReasoningChange: (value: string) => void;
}

/**
 * Wave 31 — wizard step 4. Salary range with LLM-backed pre-fill.
 *
 * Behaviour:
 * - On mount (when role+seniority+country+workModel all set), calls
 *   {@code POST /api/v1/jobs/suggest-salary}.
 * - On {@code source: "LLM"} → pre-fills currency/min/max + shows the
 *   one-sentence reasoning in a collapsed "Why this range?" accordion.
 * - On {@code source: "FALLBACK"} → shows a warning Alert and lets the
 *   recruiter type values manually.
 * - User edits override the suggestion; toggling "Display publicly"
 *   does NOT clear the values (they're still recorded for analytics
 *   per spec §6.1).
 */
export const SalaryRangeInput: React.FC<Props> = ({
  roleFamily, seniority, countryIso2, admin1Code, workModel,
  currency, onCurrencyChange,
  min, onMinChange, max, onMaxChange,
  publish, onPublishChange,
  reasoning, onReasoningChange,
}) => {
  const { t } = useTranslation('jobWizard');
  const [suggestion, setSuggestion] = React.useState<SalarySuggestion | null>(null);
  const [missingPrereqs, setMissingPrereqs] = React.useState(false);

  const suggestMutation = useMutation({
    mutationFn: () => salaryApi.suggest({
      roleFamily, seniority, countryIso2,
      admin1Code: admin1Code || undefined,
      workModel,
      currency: currency || undefined,
    }),
    onSuccess: (data) => {
      setSuggestion(data);
      if (data.source === 'LLM' && data.min != null && data.max != null) {
        if (!currency) onCurrencyChange(data.currency || currencyFromCountry(countryIso2));
        if (min == null) onMinChange(data.min);
        if (max == null) onMaxChange(data.max);
        onReasoningChange(data.reasoning ?? '');
      }
    },
  });

  // Auto-fetch on mount when all 4 pre-reqs are present.
  React.useEffect(() => {
    if (roleFamily && seniority && countryIso2 && workModel) {
      setMissingPrereqs(false);
      suggestMutation.mutate();
    } else {
      setMissingPrereqs(true);
    }
    // Intentionally only run on mount-equivalent (the wizard step is
    // unmounted/remounted as steps change so this is fine).
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Default currency from country if user hasn't picked one.
  React.useEffect(() => {
    if (!currency && countryIso2) {
      onCurrencyChange(currencyFromCountry(countryIso2));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [countryIso2]);

  const showFallbackAlert =
    suggestion?.source === 'FALLBACK' || (suggestMutation.isError && !missingPrereqs);
  const fromCacheLabel =
    suggestion?.fromCache ? t('step4.fromCache')
    : suggestion?.source === 'LLM' ? t('step4.fromLLM')
    : '';

  return (
    <Box sx={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
      <Typography variant="h6">{t('step4.title')}</Typography>

      {missingPrereqs && (
        <Alert severity="info" data-testid="wizard-salary-missing-prereqs">
          {t('step4.missingPrereqs')}
        </Alert>
      )}

      {suggestMutation.isPending && (
        <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }} data-testid="wizard-salary-loading">
          <CircularProgress size={18} />
          <Typography variant="body2">{t('step4.loading')}</Typography>
        </Box>
      )}

      {showFallbackAlert && (
        <Alert severity="warning" data-testid="wizard-salary-fallback">
          {t('step4.fallbackAlert')}
        </Alert>
      )}

      <Box sx={{ display: 'flex', gap: 2, flexWrap: 'wrap' }}>
        <TextField
          select
          label={t('step4.currencyLabel')}
          value={currency}
          onChange={(e) => onCurrencyChange(e.target.value)}
          sx={{ minWidth: 120 }}
          inputProps={{ 'data-testid': 'wizard-salary-currency' }}
        >
          {COMMON_CURRENCIES.map((c) => (
            <MenuItem key={c} value={c}>{c}</MenuItem>
          ))}
        </TextField>
        <TextField
          label={t('step4.minLabel')}
          type="number"
          value={min ?? ''}
          onChange={(e) => onMinChange(e.target.value ? Number(e.target.value) : null)}
          sx={{ flex: 1, minWidth: 140 }}
          inputProps={{ 'data-testid': 'wizard-salary-min', min: 0 }}
        />
        <TextField
          label={t('step4.maxLabel')}
          type="number"
          value={max ?? ''}
          onChange={(e) => onMaxChange(e.target.value ? Number(e.target.value) : null)}
          sx={{ flex: 1, minWidth: 140 }}
          inputProps={{ 'data-testid': 'wizard-salary-max', min: 0 }}
        />
      </Box>

      <FormControlLabel
        control={
          <Checkbox
            checked={publish}
            onChange={(e) => onPublishChange(e.target.checked)}
            data-testid="wizard-salary-publish"
          />
        }
        label={t('step4.publishLabel') as string}
      />

      {fromCacheLabel && (
        <Typography variant="caption" color="text.secondary" data-testid="wizard-salary-source">
          {fromCacheLabel}
        </Typography>
      )}

      {reasoning && (
        <Accordion data-testid="wizard-salary-why">
          <AccordionSummary expandIcon={<ExpandMoreIcon />}>
            <Typography variant="body2">{t('step4.whyThisRange')}</Typography>
          </AccordionSummary>
          <AccordionDetails>
            <Typography variant="body2" color="text.secondary">{reasoning}</Typography>
          </AccordionDetails>
        </Accordion>
      )}
    </Box>
  );
};
