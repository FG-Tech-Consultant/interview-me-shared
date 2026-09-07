import React from 'react';
import {
  Box, Typography, TextField, Button, Paper, Grid, MenuItem,
  CircularProgress, Alert, Chip, Divider, Autocomplete, Avatar,
  createFilterOptions,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate, useParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useSnackbar } from 'notistack';
import AutoFixHighIcon from '@mui/icons-material/AutoFixHigh';
import SaveIcon from '@mui/icons-material/Save';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import AddIcon from '@mui/icons-material/Add';
import { jobPostingApi } from '../api/jobPostingApi';
import { hiringManagerApi } from '../api/hiringManagerApi';
import type {
  CreateJobPostingRequest, JobPosting, ReverseFitFieldsPayload, UpdateJobPostingRequest,
} from '../types/jobPosting';
import type { HiringManager } from '../types/hiringManager';
import { LocationAutocompleteInput, type LocationValue } from '../components/location/LocationAutocompleteInput';
import { JobCreateWizard } from './admin/JobCreateWizard';
import { ReverseFitFormSection } from '../components/job-form/ReverseFitFormSection';
import { TransparencyMeter } from '../components/job-form/TransparencyMeter';
import { QuickHiringManagerDialog } from '../components/job-form/QuickHiringManagerDialog';
import { useTransparencyScore } from '../hooks/useTransparencyScore';
import { JobMetricsChips } from '../components/job-posting/JobMetricsChips';

// 2026-05-06 PM feedback Issue B — inline-create sentinel option for the
// hiring-manager picker. Uses a negative id so it can never collide with a
// real HM record. The `inlineLabel` carries the optional typed-text the
// user entered before opening the dialog (prefills the dialog name).
type InlineAddOption = { id: -1; __inlineAdd: true; inlineLabel: string };
type HmOption = HiringManager | InlineAddOption;
const isInlineAdd = (o: HmOption | null): o is InlineAddOption =>
  !!o && (o as InlineAddOption).__inlineAdd === true;
const hmFilter = createFilterOptions<HmOption>({
  stringify: (o) => (isInlineAdd(o) ? '' : o.name),
});

const EXPERIENCE_LEVELS = ['Junior', 'Mid-Level', 'Senior', 'Lead', 'Principal', 'Staff'];
const WORK_MODELS = ['Remote', 'Hybrid', 'On-site'];

export const JobPostingFormPage: React.FC = () => {
  // Wave 31 — for the CREATE flow render the 5-step wizard; the edit flow (and
  // the VITE_WIZARD_DISABLED kill switch) fall through to the legacy single-form
  // layout. This branch lives in a thin wrapper so JobPostingEditForm's hooks are
  // never called conditionally (react-hooks/rules-of-hooks) — the early return
  // used to sit above the useState calls, which is a hooks-order violation.
  const { id } = useParams<{ id: string }>();
  const isEdit = Boolean(id);
  const wizardDisabled = (import.meta as any).env?.VITE_WIZARD_DISABLED === 'true';
  if (!isEdit && !wizardDisabled) {
    return <JobCreateWizard />;
  }
  return <JobPostingEditForm />;
};

const JobPostingEditForm: React.FC = () => {
  const { id } = useParams<{ id: string }>();
  const isEdit = Boolean(id);
  const wizardDisabled = (import.meta as any).env?.VITE_WIZARD_DISABLED === 'true';
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  // 2026-05-09 P2 UX — success snackbar with "View job" CTA after create.
  const { enqueueSnackbar, closeSnackbar } = useSnackbar();
  const { t: tWizard } = useTranslation('jobWizard');

  const [title, setTitle] = React.useState('');
  const [description, setDescription] = React.useState('');
  const [requirements, setRequirements] = React.useState('');
  const [benefits, setBenefits] = React.useState('');
  const [location, setLocation] = React.useState('');
  const [locationValue, setLocationValue] = React.useState<LocationValue | null>(null);
  const [slugInput, setSlugInput] = React.useState('');
  const [slugCheck, setSlugCheck] = React.useState<{ available: boolean; suggested: string | null } | null>(null);
  const [slugSaveMessage, setSlugSaveMessage] = React.useState('');
  const { t } = useTranslation('jobs');
  const [workModel, setWorkModel] = React.useState('');
  const [salaryRange, setSalaryRange] = React.useState('');
  const [experienceLevel, setExperienceLevel] = React.useState('');
  const [skillInput, setSkillInput] = React.useState('');
  const [requiredSkills, setRequiredSkills] = React.useState<string[]>([]);
  const [niceSkillInput, setNiceSkillInput] = React.useState('');
  const [niceToHaveSkills, setNiceToHaveSkills] = React.useState<string[]>([]);
  // Spec 029 / Wave 32 — Reverse Fit Score transparency fields. All
  // optional; legacy jobs hydrate every field as null. The field-set
  // round-trips through PUT /api/v1/jobs/{id} via the existing
  // jobPostingApi.update call.
  const [reverseFit, setReverseFit] = React.useState<ReverseFitFieldsPayload>({});
  // Spec 030 — HiringManager linkage. null = no HM linked.
  const [selectedHm, setSelectedHm] = React.useState<HiringManager | null>(null);
  const { t: tHm } = useTranslation('hiringManager');
  const [error, setError] = React.useState('');
  // 2026-05-06 PM feedback Issue B — inline-create dialog state.
  const [hmDialogOpen, setHmDialogOpen] = React.useState(false);
  const [hmDialogPrefill, setHmDialogPrefill] = React.useState('');
  const [hmInputValue, setHmInputValue] = React.useState('');

  // Spec 030 — list of HMs in current tenant for the picker.
  const { data: hms = [] } = useQuery({
    queryKey: ['hiring-managers', 'list'],
    queryFn: hiringManagerApi.list,
  });

  const { isLoading: loadingJob } = useQuery({
    queryKey: ['job-posting', id],
    queryFn: () => jobPostingApi.getById(Number(id)),
    enabled: isEdit,
    gcTime: 0,
    meta: {
      onSuccess: undefined,
    },
  });

  // Load existing job data for editing
  const { data: existingJob } = useQuery({
    queryKey: ['job-posting', id],
    queryFn: () => jobPostingApi.getById(Number(id)),
    enabled: isEdit,
  });

  // Spec 029 / Wave 32 — live Reverse Fit Score badge. Backend authoritative,
  // debounced 300ms. Pulls Wave 31 salary fields from the loaded job so the
  // meter accounts for the salary triple weight.
  const liveTransparencyBadge = useTransparencyScore({
    ...reverseFit,
    salaryMin: existingJob?.salaryMin ?? null,
    salaryMax: existingJob?.salaryMax ?? null,
    salaryCurrency: existingJob?.salaryCurrency ?? null,
    salaryPublish: existingJob?.salaryPublish ?? null,
  });

  React.useEffect(() => {
    if (existingJob) {
      setTitle(existingJob.title);
      setDescription(existingJob.description);
      setRequirements(existingJob.requirements || '');
      setBenefits(existingJob.benefits || '');
      setLocation(existingJob.location || '');
      setLocationValue(existingJob.location ? {
        displayName: existingJob.location,
        geonamesId: existingJob.cityGeonamesId,
        countryIso2: existingJob.countryIso2,
        admin1Code: existingJob.admin1Code,
        latitude: existingJob.latitude,
        longitude: existingJob.longitude,
      } : null);
      setWorkModel(existingJob.workModel || '');
      setSalaryRange(existingJob.salaryRange || '');
      setExperienceLevel(existingJob.experienceLevel || '');
      setRequiredSkills(existingJob.requiredSkills || []);
      setNiceToHaveSkills(existingJob.niceToHaveSkills || []);
      setSlugInput(existingJob.slug);
      // Spec 029 — hydrate the reverse-fit accordion from the existing job.
      // Spec 030 — hydrate HM picker from existing job's preview.
      if ((existingJob as any).hiringManager) {
        const preview = (existingJob as any).hiringManager;
        // Find the full HM record from the list (preview lacks bio etc.)
        const fullHm = hms.find((h: HiringManager) => h.id === preview.id);
        if (fullHm) {
          setSelectedHm(fullHm);
        } else {
          // Fallback: synthesize a minimal record so the Autocomplete
          // shows the linked HM even before the list query resolves.
          setSelectedHm({
            id: preview.id,
            name: preview.name,
            slug: preview.slug,
            photoUrl: preview.photoUrl,
            role: preview.role,
            bioMd: null,
            yearsInCompany: null,
            techStack: null,
            links: null,
            acceptsDirectMessages: false,
            companyId: 0,
            createdAt: '',
            updatedAt: '',
          });
        }
      } else {
        setSelectedHm(null);
      }
      setReverseFit({
        equityPctMin: existingJob.equityPctMin ?? null,
        equityPctMax: existingJob.equityPctMax ?? null,
        signingBonusDisclosed: existingJob.signingBonusDisclosed ?? null,
        signingBonusAmount: existingJob.signingBonusAmount ?? null,
        workRegime: existingJob.workRegime ?? null,
        timezoneOverlapHours: existingJob.timezoneOverlapHours ?? null,
        travelPercent: existingJob.travelPercent ?? null,
        teamSize: existingJob.teamSize ?? null,
        asyncSync: existingJob.asyncSync ?? null,
        oncallExpectation: existingJob.oncallExpectation ?? null,
        engPmRatio: existingJob.engPmRatio ?? null,
        engProductRatio: existingJob.engProductRatio ?? null,
        primaryStack: existingJob.primaryStack ?? null,
        secondaryStack: existingJob.secondaryStack ?? null,
        interviewStagesCount: existingJob.interviewStagesCount ?? null,
        interviewTotalHoursEstimate: existingJob.interviewTotalHoursEstimate ?? null,
        takehome: existingJob.takehome ?? null,
        takehomeHours: existingJob.takehomeHours ?? null,
      });
    }
    // hms is read only to enrich the initial hydrate; re-running when the HM
    // list resolves would clobber in-progress user edits. Intentionally omitted.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [existingJob]);

  // Wave 30 — debounced slug availability check (300ms).
  React.useEffect(() => {
    if (!isEdit || !slugInput || slugInput === existingJob?.slug) {
      setSlugCheck(null);
      return;
    }
    const handle = setTimeout(async () => {
      try {
        const result = await jobPostingApi.checkSlug(slugInput, Number(id));
        setSlugCheck(result);
      } catch {
        setSlugCheck(null);
      }
    }, 300);
    return () => clearTimeout(handle);
  }, [slugInput, isEdit, id, existingJob?.slug]);

  const renameSlugMutation = useMutation({
    mutationFn: () => jobPostingApi.renameSlug(Number(id), slugInput),
    onSuccess: () => {
      setSlugSaveMessage(t('slug.saveSuccess'));
      queryClient.invalidateQueries({ queryKey: ['job-posting', id] });
    },
    onError: () => setError('Failed to rename slug'),
  });

  const canonicalUrlPreview = React.useMemo(() => {
    const base = (import.meta.env.BASE_URL || '/').replace(/\/$/, '');
    const companySlug = (existingJob as any)?.companySlug ?? 'your-company';
    return `${base}/jobs/${companySlug}/${slugInput || 'job-slug'}`;
  }, [slugInput, existingJob]);

  const createMutation = useMutation({
    mutationFn: (data: CreateJobPostingRequest) => jobPostingApi.create(data),
    onSuccess: (created: JobPosting) => {
      queryClient.invalidateQueries({ queryKey: ['job-postings'] });
      // 2026-05-09 P2 UX — confirm publication with a snackbar that
      // exposes a "View job" CTA opening the public page in a new tab.
      const companySlug = (created as any)?.companySlug;
      const publicUrl = companySlug && created?.slug
        ? `${import.meta.env.BASE_URL}jobs/${companySlug}/${created.slug}`
        : null;
      enqueueSnackbar(tWizard('success.created') as string, {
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
                {tWizard('success.viewJob')}
              </Button>
            )}
          </Box>
        ),
      });
      navigate('/company/jobs');
    },
    onError: () => setError('Failed to create job posting'),
  });

  const updateMutation = useMutation({
    mutationFn: (data: UpdateJobPostingRequest) => jobPostingApi.update(Number(id), data),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['job-postings'] });
      navigate('/company/jobs');
    },
    onError: () => setError('Failed to update job posting'),
  });

  const aiMutation = useMutation({
    mutationFn: () =>
      jobPostingApi.generateDescription({
        title,
        experienceLevel: experienceLevel || undefined,
        workModel: workModel || undefined,
        requiredSkills: requiredSkills.length ? requiredSkills : undefined,
      }),
    onSuccess: (data) => {
      setDescription(data.description);
      setRequirements(data.requirements);
      setBenefits(data.benefits);
      if (data.suggestedSkills?.length) {
        setRequiredSkills((prev) => [...new Set([...prev, ...data.suggestedSkills])]);
      }
      if (data.suggestedNiceToHave?.length) {
        setNiceToHaveSkills((prev) => [...new Set([...prev, ...data.suggestedNiceToHave])]);
      }
    },
    onError: () => setError('AI generation failed. Please fill in the fields manually.'),
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setError('');

    const data: any = {
      title: title.trim(),
      description: description.trim(),
      requirements: requirements.trim() || undefined,
      benefits: benefits.trim() || undefined,
      location: location || undefined,
      workModel: workModel || undefined,
      salaryRange: salaryRange.trim() || undefined,
      experienceLevel: experienceLevel || undefined,
      requiredSkills,
      niceToHaveSkills,
    };
    // Wave 30 — pass structured fields when an autocomplete suggestion is selected.
    if (locationValue?.geonamesId != null) {
      data.countryIso2 = locationValue.countryIso2 ?? undefined;
      data.admin1Code = locationValue.admin1Code ?? undefined;
      data.cityGeonamesId = locationValue.geonamesId ?? undefined;
      data.latitude = locationValue.latitude ?? undefined;
      data.longitude = locationValue.longitude ?? undefined;
    }
    // Spec 029 — merge reverse-fit transparency fields. Empty/null entries
    // are forwarded as null so the backend update path treats "user cleared
    // this field" as "no change" (the service uses null-means-no-change).
    Object.assign(data, reverseFit);

    // Spec 030 — HM linkage. On update, the sentinel 0 = explicit unlink,
    // a positive number = link to that HM. On create, only positive ids
    // are honored; null/undefined = no HM linked.
    if (isEdit) {
      data.hiringManagerId = selectedHm ? selectedHm.id : 0;
    } else if (selectedHm) {
      data.hiringManagerId = selectedHm.id;
    }

    if (isEdit) {
      updateMutation.mutate(data);
    } else {
      createMutation.mutate(data as CreateJobPostingRequest);
    }
  };

  const addSkill = (value: string, setter: React.Dispatch<React.SetStateAction<string[]>>, inputSetter: React.Dispatch<React.SetStateAction<string>>) => {
    const trimmed = value.trim();
    if (trimmed) {
      setter((prev) => prev.includes(trimmed) ? prev : [...prev, trimmed]);
      inputSetter('');
    }
  };

  const isSaving = createMutation.isPending || updateMutation.isPending;

  if (isEdit && loadingJob) {
    return <Box sx={{ display: 'flex', justifyContent: 'center', mt: 8 }}><CircularProgress /></Box>;
  }

  return (
    <Box>
      <Button startIcon={<ArrowBackIcon />} onClick={() => navigate('/company/jobs')} sx={{ mb: 2 }}>
        Back to Jobs
      </Button>

      <Typography variant="h4" gutterBottom>
        {isEdit ? 'Edit Job Posting' : 'Create Job Posting'}
      </Typography>

      {/* Wave 36 — engagement metrics card. Shown only on the edit flow
          (a brand new draft has no traffic yet). */}
      {isEdit && id && (
        <Paper variant="outlined" sx={{ p: 2, mb: 2 }} data-testid="job-edit-metrics-card">
          <Typography variant="overline" color="text.secondary" sx={{ display: 'block', mb: 1 }}>
            {t('metrics.cardTitle')}
          </Typography>
          <JobMetricsChips jobId={Number(id)} variant="card" />
        </Paper>
      )}

      {/* Wave 31 — show "Use Wizard" CTA for the create flow when the wizard
          kill-switch is on (VITE_WIZARD_DISABLED=true). Edit flow stays on
          this single-form layout permanently. */}
      {!isEdit && wizardDisabled && (
        <Alert
          severity="info"
          sx={{ mb: 2 }}
          action={
            <Button
              size="small"
              onClick={() => navigate(`${import.meta.env.BASE_URL}admin/jobs/wizard`)}
              data-testid="job-form-use-wizard-cta"
            >
              Use Wizard
            </Button>
          }
        >
          Try the new 5-step AI-assisted wizard for faster job creation.
        </Alert>
      )}

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}

      <Paper sx={{ p: 3 }}>
        <form onSubmit={handleSubmit}>
          <Grid container spacing={3}>
            <Grid item xs={12}>
              <Box sx={{ display: 'flex', gap: 2, alignItems: 'flex-start' }}>
                <TextField
                  label="Job Title"
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                  required
                  fullWidth
                  placeholder="e.g. Senior Backend Engineer"
                />
                <Button
                  variant="outlined"
                  startIcon={aiMutation.isPending ? <CircularProgress size={18} /> : <AutoFixHighIcon />}
                  onClick={() => aiMutation.mutate()}
                  disabled={!title || aiMutation.isPending}
                  sx={{ whiteSpace: 'nowrap', minWidth: 180, mt: 0.5 }}
                >
                  {aiMutation.isPending ? 'Generating...' : 'AI Generate'}
                </Button>
              </Box>
            </Grid>

            <Grid item xs={12} sm={4}>
              <TextField
                select
                label="Experience Level"
                value={experienceLevel}
                onChange={(e) => setExperienceLevel(e.target.value)}
                fullWidth
              >
                <MenuItem value="">—</MenuItem>
                {EXPERIENCE_LEVELS.map((l) => <MenuItem key={l} value={l}>{l}</MenuItem>)}
              </TextField>
            </Grid>

            <Grid item xs={12} sm={4}>
              <TextField
                select
                label="Work Model"
                value={workModel}
                onChange={(e) => setWorkModel(e.target.value)}
                fullWidth
              >
                <MenuItem value="">—</MenuItem>
                {WORK_MODELS.map((m) => <MenuItem key={m} value={m}>{m}</MenuItem>)}
              </TextField>
            </Grid>

            <Grid item xs={12} sm={4}>
              <TextField
                label="Salary Range"
                value={salaryRange}
                onChange={(e) => setSalaryRange(e.target.value)}
                fullWidth
                placeholder="e.g. $120k - $160k"
              />
            </Grid>

            <Grid item xs={12}>
              <LocationAutocompleteInput
                value={locationValue}
                onChange={(v) => {
                  setLocationValue(v);
                  setLocation(v?.displayName ?? '');
                }}
                type="city"
                label="Location"
                testId="job-location-autocomplete"
              />
            </Grid>

            {isEdit && (
              <Grid item xs={12}>
                <Divider sx={{ my: 1 }}>{t('slug.label')}</Divider>
                <TextField
                  label={t('slug.label')}
                  value={slugInput}
                  onChange={(e) => setSlugInput(e.target.value.toLowerCase())}
                  fullWidth
                  helperText={t('slug.helper')}
                  inputProps={{ 'data-testid': 'job-slug-input' }}
                />
                <Typography variant="caption" color="text.secondary" data-testid="job-slug-preview" sx={{ display: 'block', mt: 1 }}>
                  {t('slug.preview')}: {canonicalUrlPreview}
                </Typography>
                {slugCheck && (
                  <Typography
                    variant="caption"
                    color={slugCheck.available ? 'success.main' : 'error.main'}
                    data-testid="job-slug-suggestion"
                    sx={{ display: 'block', mt: 0.5 }}
                  >
                    {slugCheck.available
                      ? `✓ ${t('slug.available')}`
                      : `⚠ ${t('slug.taken')}${slugCheck.suggested ? ` — ${t('slug.suggested', { suggested: slugCheck.suggested })}` : ''}`}
                  </Typography>
                )}
                {slugSaveMessage && (
                  <Alert severity="success" sx={{ mt: 1 }}>{slugSaveMessage}</Alert>
                )}
                <Button
                  variant="outlined"
                  size="small"
                  sx={{ mt: 1 }}
                  disabled={
                    !isEdit ||
                    renameSlugMutation.isPending ||
                    !slugInput ||
                    slugInput === existingJob?.slug ||
                    (slugCheck != null && !slugCheck.available)
                  }
                  onClick={() => renameSlugMutation.mutate()}
                  data-testid="job-slug-save"
                >
                  {t('slug.saveTitle')}
                </Button>
              </Grid>
            )}

            <Grid item xs={12}>
              <Divider sx={{ my: 1 }}>{tHm('jobForm.fieldLabel')}</Divider>
              <Autocomplete<HmOption, false, false, false>
                value={selectedHm}
                options={hms as HmOption[]}
                inputValue={hmInputValue}
                onInputChange={(_e, v) => setHmInputValue(v)}
                getOptionLabel={(o) => (isInlineAdd(o) ? '' : o?.name ?? '')}
                isOptionEqualToValue={(a, b) => a.id === b.id}
                filterOptions={(options, state) => {
                  const filtered = hmFilter(options, state);
                  const trimmed = state.inputValue.trim();
                  // If the user typed text that doesn't match any option,
                  // surface "+ Add: \"<typed>\"" as the inline-create CTA.
                  // Otherwise always append a generic "+ Add hiring manager"
                  // option as the last item.
                  const exactMatch = options.some(
                    (o) => !isInlineAdd(o) && o.name.toLowerCase() === trimmed.toLowerCase(),
                  );
                  filtered.push({
                    id: -1,
                    __inlineAdd: true,
                    inlineLabel: trimmed && !exactMatch ? trimmed : '',
                  });
                  return filtered;
                }}
                onChange={(_e, v) => {
                  if (isInlineAdd(v)) {
                    setHmDialogPrefill(v.inlineLabel ?? hmInputValue.trim());
                    setHmDialogOpen(true);
                    // Don't change selection — dialog success will set it.
                    return;
                  }
                  setSelectedHm(v);
                }}
                noOptionsText={
                  // Empty-state copy with inline-add CTA. MUI calls
                  // filterOptions even when options is empty, so this only
                  // shows if the consumer has zero HMs AND the typed text
                  // doesn't match anything (in practice: always when
                  // hms.length === 0 and the user hasn't typed).
                  <Box
                    component="span"
                    data-testid="job-hm-empty-hint"
                    sx={{ display: 'inline-flex', gap: 1, alignItems: 'center' }}
                  >
                    <span>{tHm('jobForm.emptyHint')}</span>
                    <Button
                      size="small"
                      variant="text"
                      startIcon={<AddIcon fontSize="small" />}
                      onClick={() => {
                        setHmDialogPrefill(hmInputValue.trim());
                        setHmDialogOpen(true);
                      }}
                      data-testid="job-hm-empty-add"
                    >
                      {tHm('jobForm.emptyAddNow')}
                    </Button>
                  </Box>
                }
                renderOption={(props, option) => {
                  if (isInlineAdd(option)) {
                    return (
                      <Box
                        component="li"
                        {...props}
                        key="__inline-add"
                        data-testid="job-hm-inline-add"
                        sx={{
                          display: 'flex',
                          gap: 1,
                          alignItems: 'center',
                          color: 'primary.main',
                          fontWeight: 500,
                          borderTop: (theme) => `1px solid ${theme.palette.divider}`,
                        }}
                      >
                        <AddIcon fontSize="small" />
                        <Typography variant="body2" sx={{ color: 'primary.main' }}>
                          {option.inlineLabel
                            ? tHm('jobForm.addTyped', { name: option.inlineLabel })
                            : tHm('jobForm.addNew')}
                        </Typography>
                      </Box>
                    );
                  }
                  return (
                    <Box component="li" {...props} sx={{ display: 'flex', gap: 1, alignItems: 'center' }}>
                      <Avatar src={option.photoUrl ?? undefined} sx={{ width: 28, height: 28 }}>
                        {option.name?.[0] ?? '?'}
                      </Avatar>
                      <Box>
                        <Typography variant="body2">{option.name}</Typography>
                        {option.role && (
                          <Typography variant="caption" color="text.secondary">{option.role}</Typography>
                        )}
                      </Box>
                    </Box>
                  );
                }}
                renderInput={(params) => (
                  <TextField
                    {...params}
                    label={tHm('jobForm.fieldLabel')}
                    helperText={tHm('jobForm.fieldHelper')}
                    inputProps={{ ...params.inputProps, 'data-testid': 'job-hm-picker' }}
                  />
                )}
                fullWidth
              />
              <QuickHiringManagerDialog
                open={hmDialogOpen}
                initialName={hmDialogPrefill}
                onClose={() => setHmDialogOpen(false)}
                onCreated={(hm) => {
                  // Auto-select the new HM and refetch the list so the
                  // dropdown shows the new option on next open.
                  setSelectedHm(hm);
                  setHmInputValue(hm.name);
                  queryClient.invalidateQueries({ queryKey: ['hiring-managers', 'list'] });
                }}
              />
            </Grid>

            <Grid item xs={12}>
              <Divider sx={{ my: 1 }}>Required Skills</Divider>
              <Box sx={{ display: 'flex', gap: 1, mb: 1 }}>
                <TextField
                  size="small"
                  value={skillInput}
                  onChange={(e) => setSkillInput(e.target.value)}
                  placeholder="Add skill and press Enter"
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      addSkill(skillInput, setRequiredSkills, setSkillInput);
                    }
                  }}
                  fullWidth
                />
                <Button
                  variant="outlined"
                  size="small"
                  onClick={() => addSkill(skillInput, setRequiredSkills, setSkillInput)}
                >
                  Add
                </Button>
              </Box>
              <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.5 }}>
                {requiredSkills.map((s) => (
                  <Chip
                    key={s}
                    label={s}
                    onDelete={() => setRequiredSkills((prev) => prev.filter((x) => x !== s))}
                    color="primary"
                    size="small"
                  />
                ))}
              </Box>
            </Grid>

            <Grid item xs={12}>
              <Divider sx={{ my: 1 }}>Nice-to-Have Skills</Divider>
              <Box sx={{ display: 'flex', gap: 1, mb: 1 }}>
                <TextField
                  size="small"
                  value={niceSkillInput}
                  onChange={(e) => setNiceSkillInput(e.target.value)}
                  placeholder="Add skill and press Enter"
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      addSkill(niceSkillInput, setNiceToHaveSkills, setNiceSkillInput);
                    }
                  }}
                  fullWidth
                />
                <Button
                  variant="outlined"
                  size="small"
                  onClick={() => addSkill(niceSkillInput, setNiceToHaveSkills, setNiceSkillInput)}
                >
                  Add
                </Button>
              </Box>
              <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.5 }}>
                {niceToHaveSkills.map((s) => (
                  <Chip
                    key={s}
                    label={s}
                    onDelete={() => setNiceToHaveSkills((prev) => prev.filter((x) => x !== s))}
                    variant="outlined"
                    size="small"
                  />
                ))}
              </Box>
            </Grid>

            <Grid item xs={12}>
              <TextField
                label="Description"
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                required
                fullWidth
                multiline
                minRows={4}
              />
            </Grid>

            <Grid item xs={12}>
              <TextField
                label="Requirements"
                value={requirements}
                onChange={(e) => setRequirements(e.target.value)}
                fullWidth
                multiline
                minRows={3}
              />
            </Grid>

            <Grid item xs={12}>
              <TextField
                label="Benefits"
                value={benefits}
                onChange={(e) => setBenefits(e.target.value)}
                fullWidth
                multiline
                minRows={3}
              />
            </Grid>

            <Grid item xs={12}>
              {/* Spec 029 / Wave 32 — live transparency meter. Calls
                  /api/v1/jobs/preview-transparency on every form change
                  (debounced) so the recruiter sees the score climb as
                  fields are filled. Backend is authoritative. */}
              <TransparencyMeter badge={liveTransparencyBadge} />
              <ReverseFitFormSection
                value={reverseFit}
                onChange={setReverseFit}
                defaultExpanded={false}
              />
            </Grid>

            <Grid item xs={12}>
              <Box sx={{ display: 'flex', gap: 2, justifyContent: 'flex-end' }}>
                <Button variant="outlined" onClick={() => navigate('/company/jobs')}>
                  Cancel
                </Button>
                <Button
                  type="submit"
                  variant="contained"
                  startIcon={isSaving ? <CircularProgress size={18} /> : <SaveIcon />}
                  disabled={isSaving || !title || !description}
                >
                  {isSaving ? 'Saving...' : isEdit ? 'Update Job' : 'Create Job'}
                </Button>
              </Box>
            </Grid>
          </Grid>
        </form>
      </Paper>
    </Box>
  );
};
