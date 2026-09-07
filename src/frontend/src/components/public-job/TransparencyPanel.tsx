import React from 'react';
import {
  Accordion, AccordionDetails, AccordionSummary,
  Box, Chip, LinearProgress, Paper, Stack, Tooltip, Typography,
} from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import VerifiedIcon from '@mui/icons-material/Verified';
import { useTranslation } from 'react-i18next';
import type { JobTransparencyBadge, PublicJobPosting } from '../../types/publicJob';

/**
 * Spec 029 / Wave 32 — public-facing Reverse Fit Score panel.
 *
 * <p>Renders ONLY when the badge has at least 6 disclosed fields
 * (configurable via the {@code disclosedFieldCount} threshold). Below
 * that, legacy / under-filled jobs hide the panel entirely so the
 * "0% Transparent" message doesn't broadcast for jobs that simply
 * pre-date the feature.
 *
 * <p>Color tiers: green ≥80 (Transparent), amber 50–79, gray <50.
 *
 * <p>Subpath-aware by construction — no internal links rendered.
 *
 * <p>Component file ≤300 LOC budget per Principle 10.
 */
export interface TransparencyPanelProps {
  badge: JobTransparencyBadge | null | undefined;
  job: PublicJobPosting;
}

const PANEL_MIN_DISCLOSED_FIELDS = 6;

function colorForScore(score: number): 'success' | 'warning' | 'inherit' {
  if (score >= 80) return 'success';
  if (score >= 50) return 'warning';
  return 'inherit';
}

function notDisclosedLabel(t: (k: string) => string): string {
  return t('panel.notDisclosed');
}

function hiddenLabel(t: (k: string) => string): string {
  return t('panel.hiddenByEmployer');
}

interface FieldRowProps {
  label: string;
  value: string | number | null | undefined;
  hidden?: boolean;
  formatted?: (v: string | number) => string;
}

const FieldRow: React.FC<FieldRowProps> = ({ label, value, hidden, formatted }) => {
  const { t } = useTranslation('reverseFit');
  let display: React.ReactNode;
  let italic = false;
  if (hidden) {
    display = hiddenLabel(t);
    italic = true;
  } else if (value === null || value === undefined || value === '') {
    display = notDisclosedLabel(t);
    italic = true;
  } else {
    display = formatted ? formatted(value) : String(value);
  }
  return (
    <Stack direction="row" justifyContent="space-between" sx={{ py: 0.5 }}>
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography
        variant="body2"
        sx={{
          fontStyle: italic ? 'italic' : 'normal',
          color: italic ? 'text.disabled' : 'text.primary',
          textAlign: 'right',
        }}
      >
        {display}
      </Typography>
    </Stack>
  );
};

export const TransparencyPanel: React.FC<TransparencyPanelProps> = ({ badge, job }) => {
  const { t } = useTranslation('reverseFit');
  if (!badge || badge.disclosedFieldCount < PANEL_MIN_DISCLOSED_FIELDS) {
    return null;
  }

  const compensationHidden = badge.hiddenByEmployerCategories.includes('compensation');
  const stackList = (job.primaryStack ?? []) as string[] | null;

  return (
    <Paper
      elevation={1}
      sx={{ p: 3, mb: 3 }}
      data-testid="transparency-panel"
    >
      <Stack direction="row" alignItems="center" justifyContent="space-between" spacing={2} sx={{ mb: 2 }}>
        <Stack direction="row" alignItems="center" spacing={1}>
          <Typography variant="h6" fontWeight={600}>
            {t('panel.title')}
          </Typography>
          <Tooltip title={t('panel.tooltip')}>
            <Typography
              variant="h6"
              sx={{ fontWeight: 700 }}
              data-testid="transparency-panel-score"
            >
              {badge.score}%
            </Typography>
          </Tooltip>
        </Stack>
        {badge.isTransparent && (
          <Chip
            icon={<VerifiedIcon />}
            label={t('panel.transparentBadge')}
            color="success"
            data-testid="transparency-panel-transparent-chip"
          />
        )}
      </Stack>
      <LinearProgress
        variant="determinate"
        value={badge.score}
        color={colorForScore(badge.score)}
        sx={{ height: 8, borderRadius: 4, mb: 3 }}
      />

      {/* Compensation */}
      <Accordion data-testid="transparency-panel-cat-compensation">
        <AccordionSummary expandIcon={<ExpandMoreIcon />}>
          <Typography variant="subtitle1" fontWeight={500}>
            {t('panel.categories.compensation')} — {badge.categoryBreakdown.compensation}%
          </Typography>
        </AccordionSummary>
        <AccordionDetails>
          <FieldRow
            label={t('fields.salaryRange.label', { defaultValue: 'Salary range' })}
            value={job.salaryRange}
            hidden={compensationHidden}
          />
          <FieldRow
            label={t('fields.equityPctMin.label')}
            value={job.equityPctMin != null && job.equityPctMax != null
              ? `${job.equityPctMin}% – ${job.equityPctMax}%` : null}
          />
          <FieldRow
            label={t('fields.signingBonusDisclosed.label')}
            value={
              job.signingBonusDisclosed === true
                ? (job.signingBonusAmount != null
                    ? `${job.signingBonusAmount}` : t('panel.disclosedNoAmount'))
                : job.signingBonusDisclosed === false
                  ? t('panel.no')
                  : null
            }
          />
        </AccordionDetails>
      </Accordion>

      {/* Regime */}
      <Accordion data-testid="transparency-panel-cat-regime">
        <AccordionSummary expandIcon={<ExpandMoreIcon />}>
          <Typography variant="subtitle1" fontWeight={500}>
            {t('panel.categories.regime')} — {badge.categoryBreakdown.regime}%
          </Typography>
        </AccordionSummary>
        <AccordionDetails>
          <FieldRow
            label={t('fields.workRegime.label')}
            value={job.workRegime ? t(`enums.workRegime.${job.workRegime}`) : null}
          />
          <FieldRow
            label={t('fields.timezoneOverlapHours.label')}
            value={job.timezoneOverlapHours}
          />
          <FieldRow
            label={t('fields.travelPercent.label')}
            value={job.travelPercent != null ? `${job.travelPercent}%` : null}
          />
        </AccordionDetails>
      </Accordion>

      {/* Culture */}
      <Accordion data-testid="transparency-panel-cat-culture">
        <AccordionSummary expandIcon={<ExpandMoreIcon />}>
          <Typography variant="subtitle1" fontWeight={500}>
            {t('panel.categories.culture')} — {badge.categoryBreakdown.culture}%
          </Typography>
        </AccordionSummary>
        <AccordionDetails>
          <FieldRow label={t('fields.teamSize.label')} value={job.teamSize} />
          <FieldRow
            label={t('fields.asyncSync.label')}
            value={job.asyncSync ? t(`enums.asyncSync.${job.asyncSync}`) : null}
          />
          <FieldRow
            label={t('fields.oncallExpectation.label')}
            value={job.oncallExpectation ? t(`enums.oncall.${job.oncallExpectation}`) : null}
          />
          <FieldRow label={t('fields.engPmRatio.label')} value={job.engPmRatio} />
          <FieldRow label={t('fields.engProductRatio.label')} value={job.engProductRatio} />
        </AccordionDetails>
      </Accordion>

      {/* Stack */}
      <Accordion data-testid="transparency-panel-cat-stack">
        <AccordionSummary expandIcon={<ExpandMoreIcon />}>
          <Typography variant="subtitle1" fontWeight={500}>
            {t('panel.categories.stack')} — {badge.categoryBreakdown.stack}%
          </Typography>
        </AccordionSummary>
        <AccordionDetails>
          {stackList && stackList.length > 0 ? (
            <Stack direction="row" flexWrap="wrap" gap={0.5}>
              {stackList.map((s) => (
                <Chip key={s} label={s} size="small" color="primary" />
              ))}
            </Stack>
          ) : (
            <Typography variant="body2" sx={{ fontStyle: 'italic', color: 'text.disabled' }}>
              {notDisclosedLabel(t)}
            </Typography>
          )}
        </AccordionDetails>
      </Accordion>

      {/* Process */}
      <Accordion data-testid="transparency-panel-cat-process">
        <AccordionSummary expandIcon={<ExpandMoreIcon />}>
          <Typography variant="subtitle1" fontWeight={500}>
            {t('panel.categories.process')} — {badge.categoryBreakdown.process}%
          </Typography>
        </AccordionSummary>
        <AccordionDetails>
          <FieldRow label={t('fields.interviewStagesCount.label')} value={job.interviewStagesCount} />
          <FieldRow
            label={t('fields.interviewTotalHoursEstimate.label')}
            value={job.interviewTotalHoursEstimate != null
              ? `${job.interviewTotalHoursEstimate}h` : null}
          />
          <FieldRow
            label={t('fields.takehome.label')}
            value={job.takehome === true ? t('panel.yes')
              : job.takehome === false ? t('panel.no') : null}
          />
          <FieldRow
            label={t('fields.takehomeHours.label')}
            value={job.takehome === true ? job.takehomeHours
              : job.takehome === false ? t('panel.notApplicable') : null}
          />
        </AccordionDetails>
      </Accordion>

      <Box sx={{ mt: 2 }}>
        <Typography variant="caption" color="text.secondary">
          {t('panel.footer')}
        </Typography>
      </Box>
    </Paper>
  );
};

export default TransparencyPanel;
