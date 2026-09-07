import React from 'react';
import {
  Accordion, AccordionSummary, AccordionDetails,
  Box, Chip, FormControl, FormControlLabel, FormHelperText,
  Grid, InputLabel, MenuItem, Select, Switch, TextField, Typography,
} from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import { useTranslation } from 'react-i18next';
import type {
  AsyncSync, OncallExpectation, ReverseFitFieldsPayload, WorkRegime,
} from '../../types/jobPosting';

/**
 * Spec 029 / Wave 32 — Admin-form section for the Reverse Fit Score
 * transparency fields. Renders inside the existing JobPostingFormPage
 * (and reusable elsewhere — e.g. the JobCreateWizard review step) as a
 * collapsible accordion. Every field is optional UI-side too.
 *
 * The live transparency meter (showing "62% — fill 2 more fields…")
 * lives in a follow-up slice that adds the useTransparencyScore hook
 * mirroring the backend weights table.
 */
export interface ReverseFitFormSectionProps {
  value: ReverseFitFieldsPayload;
  onChange: (next: ReverseFitFieldsPayload) => void;
  defaultExpanded?: boolean;
}

const WORK_REGIME_VALUES: WorkRegime[] = ['REMOTE', 'HYBRID', 'ONSITE'];
const ASYNC_SYNC_VALUES: AsyncSync[] = ['ASYNC_FIRST', 'SYNC_FIRST', 'MIXED'];
const ONCALL_VALUES: OncallExpectation[] = ['NONE', 'BUSINESS_HOURS', 'ROTATION_24_7'];

function patch<K extends keyof ReverseFitFieldsPayload>(
  prev: ReverseFitFieldsPayload, key: K, val: ReverseFitFieldsPayload[K],
): ReverseFitFieldsPayload {
  return { ...prev, [key]: val };
}

function parseNumberOrNull(raw: string): number | null {
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const n = Number(trimmed);
  return Number.isFinite(n) ? n : null;
}

export const ReverseFitFormSection: React.FC<ReverseFitFormSectionProps> = ({
  value, onChange, defaultExpanded = false,
}) => {
  const { t } = useTranslation('reverseFit');
  const [primaryStackInput, setPrimaryStackInput] = React.useState('');
  const [secondaryStackInput, setSecondaryStackInput] = React.useState('');

  const set = <K extends keyof ReverseFitFieldsPayload>(
    key: K, val: ReverseFitFieldsPayload[K],
  ) => onChange(patch(value, key, val));

  const addStackItem = (
    key: 'primaryStack' | 'secondaryStack',
    raw: string,
    inputSetter: React.Dispatch<React.SetStateAction<string>>,
  ) => {
    const trimmed = raw.trim();
    if (!trimmed) return;
    const current = (value[key] ?? []) as string[];
    if (current.includes(trimmed) || current.length >= 8) {
      inputSetter('');
      return;
    }
    set(key, [...current, trimmed]);
    inputSetter('');
  };

  const removeStackItem = (
    key: 'primaryStack' | 'secondaryStack', item: string,
  ) => {
    const current = (value[key] ?? []) as string[];
    set(key, current.filter((s) => s !== item));
  };

  return (
    <Accordion
      defaultExpanded={defaultExpanded}
      data-testid="reverse-fit-section"
      sx={{ mt: 2 }}
    >
      <AccordionSummary expandIcon={<ExpandMoreIcon />}>
        <Box>
          <Typography variant="h6">{t('section.title')}</Typography>
          <Typography variant="body2" color="text.secondary">
            {t('section.subtitle')}
          </Typography>
        </Box>
      </AccordionSummary>
      <AccordionDetails>
        <Grid container spacing={2}>

          {/* ── Compensation ── */}
          <Grid item xs={12}>
            <Typography variant="subtitle2" color="text.secondary">
              {t('category.compensation')}
            </Typography>
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <TextField
              label={t('fields.equityPctMin.label')}
              helperText={t('fields.equityPctMin.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 0, max: 100, step: 0.01, 'data-testid': 'reverse-fit-equityPctMin' }}
              value={value.equityPctMin ?? ''}
              onChange={(e) => set('equityPctMin', parseNumberOrNull(e.target.value))}
            />
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <TextField
              label={t('fields.equityPctMax.label')}
              helperText={t('fields.equityPctMax.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 0, max: 100, step: 0.01, 'data-testid': 'reverse-fit-equityPctMax' }}
              value={value.equityPctMax ?? ''}
              onChange={(e) => set('equityPctMax', parseNumberOrNull(e.target.value))}
            />
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <FormControlLabel
              control={
                <Switch
                  checked={value.signingBonusDisclosed === true}
                  onChange={(e) => set('signingBonusDisclosed', e.target.checked)}
                  data-testid="reverse-fit-signingBonusDisclosed"
                />
              }
              label={t('fields.signingBonusDisclosed.label')}
            />
            <FormHelperText>{t('fields.signingBonusDisclosed.helper')}</FormHelperText>
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <TextField
              label={t('fields.signingBonusAmount.label')}
              helperText={t('fields.signingBonusAmount.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 0, 'data-testid': 'reverse-fit-signingBonusAmount' }}
              value={value.signingBonusAmount ?? ''}
              onChange={(e) => set('signingBonusAmount', parseNumberOrNull(e.target.value))}
              disabled={value.signingBonusDisclosed !== true}
            />
          </Grid>

          {/* ── Regime ── */}
          <Grid item xs={12}>
            <Typography variant="subtitle2" color="text.secondary" sx={{ mt: 1 }}>
              {t('category.regime')}
            </Typography>
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <FormControl fullWidth>
              <InputLabel id="reverse-fit-workRegime-label">
                {t('fields.workRegime.label')}
              </InputLabel>
              <Select
                labelId="reverse-fit-workRegime-label"
                label={t('fields.workRegime.label')}
                value={value.workRegime ?? ''}
                onChange={(e) => set('workRegime', (e.target.value || null) as WorkRegime | null)}
                inputProps={{ 'data-testid': 'reverse-fit-workRegime' }}
              >
                <MenuItem value="">—</MenuItem>
                {WORK_REGIME_VALUES.map((v) => (
                  <MenuItem key={v} value={v}>{t(`enums.workRegime.${v}`)}</MenuItem>
                ))}
              </Select>
              <FormHelperText>{t('fields.workRegime.helper')}</FormHelperText>
            </FormControl>
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <TextField
              label={t('fields.timezoneOverlapHours.label')}
              helperText={t('fields.timezoneOverlapHours.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 0, max: 8, step: 1, 'data-testid': 'reverse-fit-timezoneOverlapHours' }}
              value={value.timezoneOverlapHours ?? ''}
              onChange={(e) => set('timezoneOverlapHours', parseNumberOrNull(e.target.value))}
            />
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <TextField
              label={t('fields.travelPercent.label')}
              helperText={t('fields.travelPercent.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 0, max: 100, step: 1, 'data-testid': 'reverse-fit-travelPercent' }}
              value={value.travelPercent ?? ''}
              onChange={(e) => set('travelPercent', parseNumberOrNull(e.target.value))}
            />
          </Grid>

          {/* ── Culture ── */}
          <Grid item xs={12}>
            <Typography variant="subtitle2" color="text.secondary" sx={{ mt: 1 }}>
              {t('category.culture')}
            </Typography>
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <TextField
              label={t('fields.teamSize.label')}
              helperText={t('fields.teamSize.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 1, step: 1, 'data-testid': 'reverse-fit-teamSize' }}
              value={value.teamSize ?? ''}
              onChange={(e) => set('teamSize', parseNumberOrNull(e.target.value))}
            />
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <FormControl fullWidth>
              <InputLabel id="reverse-fit-asyncSync-label">
                {t('fields.asyncSync.label')}
              </InputLabel>
              <Select
                labelId="reverse-fit-asyncSync-label"
                label={t('fields.asyncSync.label')}
                value={value.asyncSync ?? ''}
                onChange={(e) => set('asyncSync', (e.target.value || null) as AsyncSync | null)}
                inputProps={{ 'data-testid': 'reverse-fit-asyncSync' }}
              >
                <MenuItem value="">—</MenuItem>
                {ASYNC_SYNC_VALUES.map((v) => (
                  <MenuItem key={v} value={v}>{t(`enums.asyncSync.${v}`)}</MenuItem>
                ))}
              </Select>
              <FormHelperText>{t('fields.asyncSync.helper')}</FormHelperText>
            </FormControl>
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <FormControl fullWidth>
              <InputLabel id="reverse-fit-oncall-label">
                {t('fields.oncallExpectation.label')}
              </InputLabel>
              <Select
                labelId="reverse-fit-oncall-label"
                label={t('fields.oncallExpectation.label')}
                value={value.oncallExpectation ?? ''}
                onChange={(e) => set('oncallExpectation', (e.target.value || null) as OncallExpectation | null)}
                inputProps={{ 'data-testid': 'reverse-fit-oncallExpectation' }}
              >
                <MenuItem value="">—</MenuItem>
                {ONCALL_VALUES.map((v) => (
                  <MenuItem key={v} value={v}>{t(`enums.oncall.${v}`)}</MenuItem>
                ))}
              </Select>
              <FormHelperText>{t('fields.oncallExpectation.helper')}</FormHelperText>
            </FormControl>
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField
              label={t('fields.engPmRatio.label')}
              helperText={t('fields.engPmRatio.helper')}
              fullWidth
              placeholder="5:1"
              inputProps={{ 'data-testid': 'reverse-fit-engPmRatio', maxLength: 10 }}
              value={value.engPmRatio ?? ''}
              onChange={(e) => set('engPmRatio', e.target.value.trim() || null)}
            />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField
              label={t('fields.engProductRatio.label')}
              helperText={t('fields.engProductRatio.helper')}
              fullWidth
              placeholder="8:1"
              inputProps={{ 'data-testid': 'reverse-fit-engProductRatio', maxLength: 10 }}
              value={value.engProductRatio ?? ''}
              onChange={(e) => set('engProductRatio', e.target.value.trim() || null)}
            />
          </Grid>

          {/* ── Stack ── */}
          <Grid item xs={12}>
            <Typography variant="subtitle2" color="text.secondary" sx={{ mt: 1 }}>
              {t('category.stack')}
            </Typography>
          </Grid>
          <Grid item xs={12} md={6}>
            <Typography variant="caption" color="text.secondary">
              {t('fields.primaryStack.label')}
            </Typography>
            <Box sx={{ display: 'flex', gap: 1, mt: 0.5 }}>
              <TextField
                size="small"
                fullWidth
                placeholder={t('stack.addPlaceholder') as string}
                value={primaryStackInput}
                onChange={(e) => setPrimaryStackInput(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    e.preventDefault();
                    addStackItem('primaryStack', primaryStackInput, setPrimaryStackInput);
                  }
                }}
                inputProps={{ 'data-testid': 'reverse-fit-primaryStack-input', maxLength: 40 }}
              />
            </Box>
            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.5, mt: 1 }}>
              {(value.primaryStack ?? []).map((s) => (
                <Chip
                  key={s}
                  label={s}
                  size="small"
                  color="primary"
                  onDelete={() => removeStackItem('primaryStack', s)}
                />
              ))}
            </Box>
            <FormHelperText>{t('fields.primaryStack.helper')}</FormHelperText>
          </Grid>
          <Grid item xs={12} md={6}>
            <Typography variant="caption" color="text.secondary">
              {t('fields.secondaryStack.label')}
            </Typography>
            <Box sx={{ display: 'flex', gap: 1, mt: 0.5 }}>
              <TextField
                size="small"
                fullWidth
                placeholder={t('stack.addPlaceholder') as string}
                value={secondaryStackInput}
                onChange={(e) => setSecondaryStackInput(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    e.preventDefault();
                    addStackItem('secondaryStack', secondaryStackInput, setSecondaryStackInput);
                  }
                }}
                inputProps={{ 'data-testid': 'reverse-fit-secondaryStack-input', maxLength: 40 }}
              />
            </Box>
            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.5, mt: 1 }}>
              {(value.secondaryStack ?? []).map((s) => (
                <Chip
                  key={s}
                  label={s}
                  size="small"
                  variant="outlined"
                  onDelete={() => removeStackItem('secondaryStack', s)}
                />
              ))}
            </Box>
            <FormHelperText>{t('fields.secondaryStack.helper')}</FormHelperText>
          </Grid>

          {/* ── Process ── */}
          <Grid item xs={12}>
            <Typography variant="subtitle2" color="text.secondary" sx={{ mt: 1 }}>
              {t('category.process')}
            </Typography>
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <TextField
              label={t('fields.interviewStagesCount.label')}
              helperText={t('fields.interviewStagesCount.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 1, max: 10, step: 1, 'data-testid': 'reverse-fit-interviewStagesCount' }}
              value={value.interviewStagesCount ?? ''}
              onChange={(e) => set('interviewStagesCount', parseNumberOrNull(e.target.value))}
            />
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <TextField
              label={t('fields.interviewTotalHoursEstimate.label')}
              helperText={t('fields.interviewTotalHoursEstimate.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 0, step: 0.5, 'data-testid': 'reverse-fit-interviewTotalHoursEstimate' }}
              value={value.interviewTotalHoursEstimate ?? ''}
              onChange={(e) => set('interviewTotalHoursEstimate', parseNumberOrNull(e.target.value))}
            />
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <FormControlLabel
              control={
                <Switch
                  checked={value.takehome === true}
                  onChange={(e) => set('takehome', e.target.checked)}
                  data-testid="reverse-fit-takehome"
                />
              }
              label={t('fields.takehome.label')}
            />
            <FormHelperText>{t('fields.takehome.helper')}</FormHelperText>
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <TextField
              label={t('fields.takehomeHours.label')}
              helperText={t('fields.takehomeHours.helper')}
              type="number"
              fullWidth
              inputProps={{ min: 0, step: 1, 'data-testid': 'reverse-fit-takehomeHours' }}
              value={value.takehomeHours ?? ''}
              onChange={(e) => set('takehomeHours', parseNumberOrNull(e.target.value))}
              disabled={value.takehome !== true}
            />
          </Grid>

        </Grid>
      </AccordionDetails>
    </Accordion>
  );
};
