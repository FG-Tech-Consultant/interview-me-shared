import React from 'react';
import {
  Alert, Box, Button, CircularProgress, FormControl, InputLabel, MenuItem,
  Paper, Select, Step, StepLabel, Stepper, TextField, Typography,
} from '@mui/material';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import type { UiLocale } from '../../constants/locales';
import { useSnackbar } from 'notistack';
import { jobPostingApi } from '../../api/jobPostingApi';
import type { CreateJobPostingRequest, JobPosting } from '../../types/jobPosting';
import { SeedContextInput } from '../../components/wizard/SeedContextInput';
import { SeniorityPicker } from '../../components/wizard/SeniorityPicker';
import { WorkModelPicker } from '../../components/wizard/WorkModelPicker';
import { SalaryRangeInput } from '../../components/wizard/SalaryRangeInput';
import { INITIAL_WIZARD_STATE, type WizardState } from '../../components/wizard/wizardTypes';

const STEP_COUNT = 5;

/**
 * Wave 31 — 5-step skippable job-creation wizard.
 *
 * Steps:
 *  1. Title + free-form seed context (≤2000 chars).
 *  2. Role family + seniority.
 *  3. Location autocomplete + work model + relocation.
 *  4. Salary range (auto-suggested via /suggest-salary).
 *  5. Review + AI-generated description, requirements, benefits.
 *
 * Skip semantics: every step has a Skip link that records null
 * defaults. Step 1 also exposes "Skip All & Generate" which jumps
 * straight to step 5 with title-only context (matches AC-6).
 *
 * Edit flow keeps the legacy single-form layout — wizards are
 * cold-start UX. Feature-flag via VITE_WIZARD_DISABLED for kill-switch.
 */
export const JobCreateWizard: React.FC = () => {
  const { t } = useTranslation('jobWizard');
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  // 2026-05-09 P2 UX — success snackbar with "View job" action that opens
  // the published page in a new tab.
  const { enqueueSnackbar, closeSnackbar } = useSnackbar();
  const [step, setStep] = React.useState(0);
  const [state, setState] = React.useState<WizardState>(INITIAL_WIZARD_STATE);
  const [error, setError] = React.useState('');

  const update = (patch: Partial<WizardState>) =>
    setState((prev) => ({ ...prev, ...patch }));

  const aiMutation = useMutation({
    mutationFn: () => jobPostingApi.generateDescription({
      title: state.title,
      experienceLevel: state.seniority || undefined,
      workModel: state.workModel || undefined,
      requiredSkills: state.requiredSkills.length ? state.requiredSkills : undefined,
      seedContext: state.seedContext || undefined,
      roleFamily: state.roleFamily || undefined,
      seniority: state.seniority || undefined,
      countryIso2: state.countryIso2 || undefined,
      admin1Code: state.admin1Code || undefined,
      salaryCurrency: state.salaryCurrency || undefined,
      salaryMin: state.salaryMin ?? undefined,
      salaryMax: state.salaryMax ?? undefined,
      outputLocale: state.outputLocale,
    }),
    onSuccess: (data) => {
      update({
        description: data.description,
        requirements: data.requirements,
        benefits: data.benefits,
        requiredSkills: Array.from(new Set([...state.requiredSkills, ...(data.suggestedSkills ?? [])])),
        niceToHaveSkills: Array.from(new Set([...state.niceToHaveSkills, ...(data.suggestedNiceToHave ?? [])])),
      });
    },
    onError: (e: any) => {
      const code = e?.response?.data?.code;
      if (code === 'context_too_long') {
        setError(t('errors.contextTooLong') as string);
      } else {
        setError(t('errors.aiFailed') as string);
      }
    },
  });

  const createMutation = useMutation({
    mutationFn: (data: CreateJobPostingRequest) => jobPostingApi.create(data),
    onSuccess: (created: JobPosting) => {
      queryClient.invalidateQueries({ queryKey: ['job-postings'] });
      // 2026-05-09 P2 UX — confirm publication with a snackbar that
      // exposes a "View job" CTA opening the public page in a new tab,
      // so the recruiter doesn't have to hunt for it in the list.
      const companySlug = (created as any)?.companySlug;
      const publicUrl = companySlug && created?.slug
        ? `${import.meta.env.BASE_URL}jobs/${companySlug}/${created.slug}`
        : null;
      enqueueSnackbar(t('success.created') as string, {
        variant: 'success',
        autoHideDuration: 6000,
        action: (key) => (
          <Box sx={{ display: 'flex', gap: 1 }}>
            {publicUrl && (
              <Button
                size="small"
                color="inherit"
                onClick={() => {
                  window.open(publicUrl, '_blank', 'noopener,noreferrer');
                  closeSnackbar(key);
                }}
                data-testid="snackbar-view-job"
              >
                {t('success.viewJob')}
              </Button>
            )}
          </Box>
        ),
      });
      navigate('/company/jobs');
    },
    onError: () => setError(t('errors.publishFailed') as string),
  });

  // Trigger AI on step 5 entry if description is empty.
  React.useEffect(() => {
    if (step === 4 && !state.description && state.title && !aiMutation.isPending) {
      aiMutation.mutate();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [step]);

  const goNext = () => setStep((s) => Math.min(s + 1, STEP_COUNT - 1));
  const goBack = () => setStep((s) => Math.max(s - 1, 0));
  const skipAll = () => setStep(STEP_COUNT - 1);

  const handlePublish = (status: 'ACTIVE' | 'DRAFT') => {
    setError('');
    if (!state.title || !state.description) {
      setError(t('errors.titleDescriptionRequired') as string);
      return;
    }
    const payload: CreateJobPostingRequest = {
      title: state.title,
      description: state.description,
      requirements: state.requirements || undefined,
      benefits: state.benefits || undefined,
      location: state.locationDisplay || undefined,
      workModel: state.workModel || undefined,
      experienceLevel: state.seniority || undefined,
      requiredSkills: state.requiredSkills,
      niceToHaveSkills: state.niceToHaveSkills,
      roleFamily: state.roleFamily || undefined,
      seniority: state.seniority || undefined,
      salaryCurrency: state.salaryCurrency || undefined,
      salaryMin: state.salaryMin ?? undefined,
      salaryMax: state.salaryMax ?? undefined,
      salaryPublish: state.salaryPublish,
    };
    createMutation.mutate(payload);
    // Status is enforced server-side as ACTIVE on create; DRAFT support
    // would need backend wiring (out of scope for Wave 31 v1).
    void status;
  };

  return (
    <Box>
      <Typography variant="h4" gutterBottom>{t('header')}</Typography>
      <Stepper activeStep={step} sx={{ mb: 4 }}>
        {[0, 1, 2, 3, 4].map((i) => (
          <Step key={i} data-testid={`wizard-step-${i + 1}`}>
            <StepLabel>{t(`stepper.${i}`)}</StepLabel>
          </Step>
        ))}
      </Stepper>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}

      <Paper sx={{ p: 3 }}>
        {step === 0 && (
          <Box>
            <SeedContextInput
              title={state.title}
              onTitleChange={(v) => update({ title: v })}
              seed={state.seedContext}
              onSeedChange={(v) => update({ seedContext: v })}
            />
            <FormControl fullWidth sx={{ mt: 3 }} data-testid="wizard-output-locale">
              <InputLabel id="output-locale-label">{t('step1.outputLocaleLabel')}</InputLabel>
              <Select
                labelId="output-locale-label"
                label={t('step1.outputLocaleLabel') as string}
                value={state.outputLocale}
                onChange={(e) => update({ outputLocale: e.target.value as UiLocale })}
              >
                <MenuItem value="pt-BR">{t('step1.outputLocale.ptBR')}</MenuItem>
                <MenuItem value="en">{t('step1.outputLocale.en')}</MenuItem>
                <MenuItem value="es">{t('step1.outputLocale.es')}</MenuItem>
              </Select>
              <Typography variant="caption" color="text.secondary" sx={{ mt: 0.5, ml: 1 }}>
                {t('step1.outputLocaleHelp')}
              </Typography>
            </FormControl>
          </Box>
        )}
        {step === 1 && (
          <SeniorityPicker
            roleFamily={state.roleFamily}
            onRoleFamilyChange={(v) => update({ roleFamily: v })}
            seniority={state.seniority}
            onSeniorityChange={(v) => update({ seniority: v })}
          />
        )}
        {step === 2 && (
          <WorkModelPicker
            locationDisplay={state.locationDisplay}
            countryIso2={state.countryIso2}
            admin1Code={state.admin1Code}
            onLocationChange={(d, c, a) => update({ locationDisplay: d, countryIso2: c, admin1Code: a })}
            workModel={state.workModel}
            onWorkModelChange={(v) => update({ workModel: v })}
            openToRelocation={state.openToRelocation}
            onOpenToRelocationChange={(v) => update({ openToRelocation: v })}
          />
        )}
        {step === 3 && (
          <SalaryRangeInput
            roleFamily={state.roleFamily}
            seniority={state.seniority}
            countryIso2={state.countryIso2}
            admin1Code={state.admin1Code}
            workModel={state.workModel}
            currency={state.salaryCurrency}
            onCurrencyChange={(v) => update({ salaryCurrency: v })}
            min={state.salaryMin}
            onMinChange={(v) => update({ salaryMin: v })}
            max={state.salaryMax}
            onMaxChange={(v) => update({ salaryMax: v })}
            publish={state.salaryPublish}
            onPublishChange={(v) => update({ salaryPublish: v })}
            reasoning={state.salaryReasoning}
            onReasoningChange={(v) => update({ salaryReasoning: v })}
          />
        )}
        {step === 4 && (
          <Box sx={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
            <Typography variant="h6">{t('step5.title')}</Typography>
            {aiMutation.isPending && (
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
                <CircularProgress size={18} />
                <Typography variant="body2">{t('step5.generating')}</Typography>
              </Box>
            )}
            <TextField
              label={t('step5.descriptionLabel')}
              value={state.description}
              onChange={(e) => update({ description: e.target.value })}
              fullWidth
              multiline
              minRows={4}
              required
              inputProps={{ 'data-testid': 'wizard-review-description' }}
            />
            <TextField
              label={t('step5.requirementsLabel')}
              value={state.requirements}
              onChange={(e) => update({ requirements: e.target.value })}
              fullWidth
              multiline
              minRows={3}
              inputProps={{ 'data-testid': 'wizard-review-requirements' }}
            />
            <TextField
              label={t('step5.benefitsLabel')}
              value={state.benefits}
              onChange={(e) => update({ benefits: e.target.value })}
              fullWidth
              multiline
              minRows={3}
              inputProps={{ 'data-testid': 'wizard-review-benefits' }}
            />
          </Box>
        )}
      </Paper>

      <Box sx={{ display: 'flex', justifyContent: 'space-between', mt: 3, gap: 1, flexWrap: 'wrap' }}>
        <Box sx={{ display: 'flex', gap: 1 }}>
          <Button onClick={() => navigate('/company/jobs')} data-testid="wizard-cancel">
            {t('actions.cancel')}
          </Button>
          {step > 0 && (
            <Button onClick={goBack} data-testid="wizard-back">{t('actions.back')}</Button>
          )}
        </Box>
        <Box sx={{ display: 'flex', gap: 1 }}>
          {step === 0 && (
            <Button onClick={skipAll} data-testid="wizard-skip-all">
              {t('actions.skipAll')}
            </Button>
          )}
          {step < STEP_COUNT - 1 && (
            <>
              <Button onClick={goNext} data-testid="wizard-skip">{t('actions.skip')}</Button>
              <Button
                variant="contained"
                onClick={goNext}
                disabled={step === 0 && !state.title}
                data-testid="wizard-next"
              >
                {t('actions.next')}
              </Button>
            </>
          )}
          {step === STEP_COUNT - 1 && (
            <Button
              variant="contained"
              onClick={() => handlePublish('ACTIVE')}
              disabled={createMutation.isPending || !state.title || !state.description}
              data-testid="wizard-publish"
            >
              {createMutation.isPending ? t('actions.publishing') : t('actions.publish')}
            </Button>
          )}
        </Box>
      </Box>
    </Box>
  );
};
