import React, { useState, useEffect, useRef } from 'react';
import {
  Box, Button, TextField, Typography, Grid, Paper,
  MenuItem, Select, FormControl, InputLabel, Alert, CircularProgress,
  Autocomplete, Chip, FormControlLabel, Checkbox,
} from '@mui/material';
import WarningAmberIcon from '@mui/icons-material/WarningAmber';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import PaletteIcon from '@mui/icons-material/Palette';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { companyApi } from '../api/companyApi';
import type { CompanyUpdateRequest } from '../types/company';
import { meetsAAAgainstWhite, ratioAgainstWhite, isValidHex } from '../utils/wcagContrast';
import { checkProfanity } from '../utils/profanityChecker';
import { LocationAutocompleteInput } from '../components/location/LocationAutocompleteInput';
import { useToast } from '../hooks/useToast';
import CustomizeBrandingDialog from '../components/company/CustomizeBrandingDialog';
import type { BrandingSnapshot } from '../components/company/preview/BrandingMocks';

const BRANDING_PREVIEW_STORAGE_KEY = 'branding-preview-state';
const BRANDING_PREVIEW_CHANNEL = 'interview-me-branding-preview';

const COMPANY_SIZES = [
  { value: 'STARTUP', label: 'Startup (1-50)' },
  { value: 'SMB', label: 'SMB (51-500)' },
  { value: 'ENTERPRISE', label: 'Enterprise (500+)' },
  { value: '1001-5000', label: 'Large (1001-5000)' },
  { value: '5000+', label: 'Mega (5000+)' },
];

const COMMON_COUNTRIES = [
  'Argentina', 'Australia', 'Austria', 'Belgium', 'Brazil', 'Bulgaria',
  'Canada', 'Chile', 'China', 'Colombia', 'Czech Republic', 'Denmark',
  'Estonia', 'Finland', 'France', 'Germany', 'Greece', 'Hungary', 'India',
  'Indonesia', 'Ireland', 'Israel', 'Italy', 'Japan', 'Mexico', 'Netherlands',
  'New Zealand', 'Norway', 'Peru', 'Poland', 'Portugal', 'Romania', 'Singapore',
  'South Africa', 'South Korea', 'Spain', 'Sweden', 'Switzerland', 'Turkey',
  'UAE', 'Ukraine', 'United Kingdom', 'USA', 'Uzbekistan', 'Vietnam',
];

type FormState = {
  name: string;
  cnpj: string;
  website: string;
  sector: string;
  size: string;
  description: string;
  logoUrl: string;
  country: string;
  city: string;
  countries: string[];
  brandColor: string;
  heroImageUrl: string;
  tagline: string;
  agentName: string;
};

export const CompanyProfilePage: React.FC = () => {
  const { t } = useTranslation('company');
  const { t: tCommon } = useTranslation('common');
  const queryClient = useQueryClient();
  const toast = useToast();
  const [agentNameWarning, setAgentNameWarning] = useState<string | null>(null);
  const [taglineWarning, setTaglineWarning] = useState<string | null>(null);
  const [backendError, setBackendError] = useState<string | null>(null);
  // Wave 30.4 — Customize Branding dialog (full-screen form + 3 preview tabs)
  const [customizeOpen, setCustomizeOpen] = useState(false);
  // Issue D (2026-05-06) — explicit low-contrast override checkbox state
  // for the inline brand-color section. Reset whenever brandColor changes.
  const [acknowledgeLowContrast, setAcknowledgeLowContrast] = useState(false);

  const { data: profile, isLoading, error } = useQuery({
    queryKey: ['company-profile'],
    queryFn: companyApi.getProfile,
  });

  const [formData, setFormData] = useState<FormState>({
    name: '', cnpj: '', website: '', sector: '', size: '',
    description: '', logoUrl: '', country: '', city: '', countries: [],
    brandColor: '', heroImageUrl: '', tagline: '', agentName: '',
  });

  useEffect(() => {
    if (profile) {
      setFormData({
        name: profile.name,
        cnpj: profile.cnpj || '',
        website: profile.website || '',
        sector: profile.sector || '',
        size: profile.size || '',
        description: profile.description || '',
        logoUrl: profile.logoUrl || '',
        country: profile.country || '',
        city: profile.city || '',
        countries: profile.countries || [],
        brandColor: profile.brandColor || '',
        heroImageUrl: profile.heroImageUrl || '',
        tagline: profile.tagline || '',
        agentName: profile.agentName || '',
      });
    }
  }, [profile]);

  const mutation = useMutation({
    mutationFn: (data: CompanyUpdateRequest) => companyApi.updateProfile(data),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['company-profile'] });
      queryClient.invalidateQueries({ queryKey: ['company-dashboard'] });
      setBackendError(null);
      // Wave 30.1 — toast on save (Wave 33 toast migration showcase).
      toast.success(tCommon('saved', { defaultValue: 'Saved successfully' }));
    },
    onError: (err: { response?: { data?: { code?: string; message?: string } } }) => {
      const data = err?.response?.data;
      // WCAG / profanity errors stay inline (field-level) — not toasts.
      if (data?.code === 'PROFANITY_DETECTED') {
        setBackendError(t('errors.profanity', { defaultValue: 'Your input contains words flagged as offensive. Please choose another.' }));
      } else if (data?.code === 'INSUFFICIENT_CONTRAST') {
        setBackendError(t('errors.wcagContrast', { defaultValue: 'Brand color contrast is too low. Pick a darker color.' }));
      } else {
        const msg = data?.message || tCommon('savingFailed', { defaultValue: 'Could not save changes' });
        toast.error(msg);
      }
    },
  });

  const handleChange = (field: keyof FormState) => (
    e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement> | { target: { value: string } }
  ) => {
    setFormData(prev => ({ ...prev, [field]: e.target.value }));
    // Issue D — any brandColor edit invalidates the prior override
    // acknowledgement so the user has to re-confirm.
    if (field === 'brandColor') {
      setAcknowledgeLowContrast(false);
    }
  };

  // Wave 30.2 — broadcast every form edit to the standalone preview tab.
  const broadcastChannelRef = useRef<BroadcastChannel | null>(null);
  useEffect(() => {
    try {
      broadcastChannelRef.current = new BroadcastChannel(BRANDING_PREVIEW_CHANNEL);
    } catch {
      broadcastChannelRef.current = null;
    }
    return () => {
      try {
        broadcastChannelRef.current?.close();
      } catch {
        // ignore
      }
      broadcastChannelRef.current = null;
    };
  }, []);

  useEffect(() => {
    const snapshot = {
      name: formData.name,
      slug: 'preview',
      brandColor: formData.brandColor,
      tagline: formData.tagline,
      agentName: formData.agentName,
      logoUrl: formData.logoUrl,
      heroImageUrl: formData.heroImageUrl,
      description: formData.description,
    };
    try {
      sessionStorage.setItem(BRANDING_PREVIEW_STORAGE_KEY, JSON.stringify(snapshot));
    } catch {
      // sessionStorage unavailable — preview just won't seed.
    }
    try {
      broadcastChannelRef.current?.postMessage(snapshot);
    } catch {
      // ignore
    }
  }, [
    formData.name,
    formData.brandColor,
    formData.tagline,
    formData.agentName,
    formData.logoUrl,
    formData.heroImageUrl,
    formData.description,
  ]);

  const openBrandingPreview = () => {
    const snapshot = {
      name: formData.name,
      slug: 'preview',
      brandColor: formData.brandColor,
      tagline: formData.tagline,
      agentName: formData.agentName,
      logoUrl: formData.logoUrl,
      heroImageUrl: formData.heroImageUrl,
      description: formData.description,
    };
    try {
      sessionStorage.setItem(BRANDING_PREVIEW_STORAGE_KEY, JSON.stringify(snapshot));
    } catch {
      // ignore
    }
    const url = `${import.meta.env.BASE_URL}company/branding/preview`;
    window.open(url, 'branding-preview', 'width=1024,height=900');
  };

  const onAgentNameBlur = async () => {
    if (!formData.agentName.trim()) {
      setAgentNameWarning(null);
      return;
    }
    const r = await checkProfanity(formData.agentName);
    setAgentNameWarning(r.clean ? null : t('errors.profanity', { defaultValue: 'Contains content not allowed' }));
  };

  const onTaglineBlur = async () => {
    if (!formData.tagline.trim()) {
      setTaglineWarning(null);
      return;
    }
    const r = await checkProfanity(formData.tagline);
    setTaglineWarning(r.clean ? null : t('errors.profanity', { defaultValue: 'Contains content not allowed' }));
  };

  const brandColorHexValid = !formData.brandColor || isValidHex(formData.brandColor);
  const brandColorMeetsAA = !formData.brandColor || (isValidHex(formData.brandColor) && meetsAAAgainstWhite(formData.brandColor));
  const brandColorRatio = formData.brandColor && isValidHex(formData.brandColor) ? ratioAgainstWhite(formData.brandColor) : 0;
  // Issue D — Save is allowed when hex shape is valid AND (AA passes OR
  // user explicitly acknowledged the low-contrast risk).
  const canSaveBrandColor = brandColorHexValid && (brandColorMeetsAA || acknowledgeLowContrast);
  // Show the override checkbox only when the live value is a valid hex but
  // fails AA — there's no point showing it on empty / invalid hex shapes.
  const showOverrideCheckbox = Boolean(formData.brandColor) && brandColorHexValid && !brandColorMeetsAA;
  // Persistent badge — shown when the saved (server-side) brandColor is
  // below WCAG AA. Independent of the live form state so the warning
  // sticks across reloads.
  const savedColorBelowAA = Boolean(profile?.brandColor)
    && isValidHex(profile?.brandColor || '')
    && !meetsAAAgainstWhite(profile?.brandColor || '');

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setBackendError(null);
    mutation.mutate({
      name: formData.name,
      cnpj: formData.cnpj || undefined,
      website: formData.website || undefined,
      sector: formData.sector || undefined,
      size: formData.size || undefined,
      description: formData.description || undefined,
      logoUrl: formData.logoUrl || undefined,
      country: formData.country || undefined,
      city: formData.city || undefined,
      countries: formData.countries.length > 0 ? formData.countries : undefined,
      brandColor: formData.brandColor || null,
      heroImageUrl: formData.heroImageUrl || null,
      tagline: formData.tagline || null,
      agentName: formData.agentName || null,
      // Issue D — only forward the override flag when (a) the user actually
      // checked it AND (b) the current live color is below AA. Avoids
      // sending an irrelevant flag for AA-passing colors.
      acknowledgeLowContrast: acknowledgeLowContrast && !brandColorMeetsAA ? true : undefined,
    });
  };

  if (isLoading) {
    return <Box sx={{ display: 'flex', justifyContent: 'center', mt: 8 }}><CircularProgress /></Box>;
  }

  if (error) {
    return <Alert severity="error">Failed to load company profile</Alert>;
  }

  return (
    <Box>
      <Typography variant="h4" gutterBottom>Company Profile</Typography>

      {backendError && <Alert severity="error" sx={{ mb: 2 }} data-testid="company-profile-backend-error">{backendError}</Alert>}

      <Paper sx={{ p: 3 }}>
        <form onSubmit={handleSubmit}>
          <Grid container spacing={2}>
            <Grid item xs={12}>
              <TextField
                fullWidth required label="Company Name"
                value={formData.name}
                onChange={handleChange('name')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label="CNPJ"
                value={formData.cnpj}
                onChange={handleChange('cnpj')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label="Website"
                value={formData.website}
                onChange={handleChange('website')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label="Sector"
                value={formData.sector}
                onChange={handleChange('sector')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <FormControl fullWidth>
                <InputLabel>Company Size</InputLabel>
                <Select
                  value={formData.size}
                  label="Company Size"
                  onChange={(e) => setFormData(prev => ({ ...prev, size: e.target.value }))}
                >
                  <MenuItem value="">None</MenuItem>
                  {COMPANY_SIZES.map(s => (
                    <MenuItem key={s.value} value={s.value}>{s.label}</MenuItem>
                  ))}
                </Select>
              </FormControl>
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label="Headquarters Country"
                helperText="The single country where your HQ is. Use the multi-select below to add other offices."
                value={formData.country}
                onChange={handleChange('country')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <LocationAutocompleteInput
                value={formData.city ? { displayName: formData.city } : null}
                onChange={(loc) => setFormData(prev => ({ ...prev, city: loc?.displayName ?? '' }))}
                type="city"
                label="Headquarters City"
                testId="company-city-autocomplete"
              />
            </Grid>
            <Grid item xs={12}>
              <Autocomplete
                multiple
                freeSolo
                options={COMMON_COUNTRIES}
                value={formData.countries}
                onChange={(_, newValue) => {
                  setFormData(prev => ({ ...prev, countries: newValue.map(String) }));
                }}
                renderTags={(value, getTagProps) =>
                  value.map((option, index) => (
                    <Chip
                      label={option}
                      size="small"
                      color={option === formData.country ? 'secondary' : 'default'}
                      {...getTagProps({ index })}
                      key={option}
                    />
                  ))
                }
                renderInput={(params) => (
                  <TextField
                    {...params}
                    label="Countries of presence"
                    placeholder="Type a country and press Enter"
                    helperText="All countries where the company has offices or active operations. The HQ country is highlighted."
                  />
                )}
                data-testid="company-countries-autocomplete"
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth label="Logo URL"
                placeholder="https://yourcompany.com/logo.png"
                helperText="A public PNG / SVG URL. Tip: https://logo.clearbit.com/{your-domain.com} works for most companies."
                value={formData.logoUrl}
                onChange={handleChange('logoUrl')}
              />
              {formData.logoUrl && (
                <Box sx={{ mt: 1, display: 'flex', alignItems: 'center', gap: 1 }}>
                  <Typography variant="caption" color="text.secondary">Preview:</Typography>
                  <Box
                    component="img"
                    src={formData.logoUrl}
                    alt="logo preview"
                    sx={{ height: 32, width: 'auto', maxWidth: 120, objectFit: 'contain', border: '1px solid', borderColor: 'divider', borderRadius: 0.5 }}
                    onError={(e) => { (e.target as HTMLImageElement).style.display = 'none'; }}
                  />
                </Box>
              )}
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth label="Description" multiline rows={4}
                value={formData.description}
                onChange={handleChange('description')}
              />
            </Grid>

            {/* Wave 30.1 — Custom Branding section header. Wave 30.2 — preview moved to a separate tab. */}
            <Grid item xs={12}>
              <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 2, mt: 2, mb: 1, flexWrap: 'wrap' }}>
                <Box>
                  <Typography variant="h6">
                    {t('branding.title', { defaultValue: 'Custom Branding' })}
                  </Typography>
                  <Typography variant="body2" color="text.secondary">
                    {t('branding.subtitle', { defaultValue: 'Customize how your company appears on public pages.' })}
                  </Typography>
                </Box>
                <Box sx={{ display: 'flex', gap: 1, flexWrap: 'wrap' }}>
                  <Button
                    type="button"
                    variant="contained"
                    color="primary"
                    startIcon={<PaletteIcon />}
                    onClick={() => setCustomizeOpen(true)}
                    data-testid="branding-customize-open-button"
                  >
                    {t('branding.customize.openButton', { defaultValue: 'Customize Branding' })}
                  </Button>
                  <Button
                    type="button"
                    variant="outlined"
                    startIcon={<OpenInNewIcon />}
                    onClick={openBrandingPreview}
                    data-testid="branding-preview-open-button"
                  >
                    {t('branding.preview.openButton', { defaultValue: 'Open preview in a new tab' })}
                  </Button>
                </Box>
              </Box>
            </Grid>

            <Grid item xs={12}>
              <Box sx={{ display: 'flex', alignItems: 'flex-start', gap: 2 }}>
                <Box>
                  <input
                    type="color"
                    value={isValidHex(formData.brandColor) ? formData.brandColor : '#1976d2'}
                    onChange={(e) => setFormData(prev => ({ ...prev, brandColor: e.target.value.toUpperCase() }))}
                    style={{ width: 56, height: 56, border: 'none', cursor: 'pointer' }}
                    data-testid="company-brand-color-input"
                    aria-label="Brand color picker"
                  />
                </Box>
                <Box sx={{ flex: 1 }}>
                  <TextField
                    fullWidth
                    label={t('branding.brandColor.label', { defaultValue: 'Brand Color' })}
                    value={formData.brandColor}
                    placeholder="#1976D2"
                    onChange={handleChange('brandColor')}
                    error={
                      Boolean(formData.brandColor) &&
                      (!brandColorHexValid || (!brandColorMeetsAA && !acknowledgeLowContrast))
                    }
                    helperText={
                      !formData.brandColor
                        ? t('branding.brandColor.helper', { defaultValue: 'Hex color used as accent on your public pages.' })
                        : !brandColorHexValid
                          ? t('branding.brandColor.helper', { defaultValue: 'Hex color used as accent on your public pages.' })
                          : !brandColorMeetsAA
                            ? t('branding.brandColor.contrastFail', {
                                defaultValue: `Contrast too low (${brandColorRatio.toFixed(2)}:1). Pick a darker shade — chat headers use white text.`,
                                ratio: brandColorRatio.toFixed(2),
                              })
                            : `Contrast OK (${brandColorRatio.toFixed(2)}:1)`
                    }
                    data-testid="company-brand-color-hex"
                  />
                  {showOverrideCheckbox && (
                    <Box sx={{ mt: 1 }}>
                      <FormControlLabel
                        control={
                          <Checkbox
                            checked={acknowledgeLowContrast}
                            onChange={(e) => setAcknowledgeLowContrast(e.target.checked)}
                            data-testid="company-brand-color-override-checkbox"
                          />
                        }
                        label={
                          <Box>
                            <Typography variant="body2">
                              {t('branding.brandColor.overrideCheckbox', {
                                defaultValue: 'I understand the contrast risk and want to save anyway',
                              })}
                            </Typography>
                            <Typography variant="caption" color="text.secondary">
                              {t('branding.brandColor.overrideHelper', {
                                defaultValue: 'Saving will bypass WCAG AA. Text on chat headers and chips may be hard to read.',
                              })}
                            </Typography>
                          </Box>
                        }
                      />
                    </Box>
                  )}
                  {savedColorBelowAA && (
                    <Box
                      sx={{
                        mt: 1,
                        display: 'inline-flex',
                        alignItems: 'center',
                        gap: 0.5,
                        bgcolor: 'warning.light',
                        color: 'warning.contrastText',
                        px: 1,
                        py: 0.25,
                        borderRadius: 1,
                        fontSize: '0.75rem',
                      }}
                      data-testid="company-brand-color-low-contrast-badge"
                    >
                      <WarningAmberIcon fontSize="inherit" />
                      <span>
                        {t('branding.brandColor.lowContrastBadge', {
                          defaultValue: 'Brand color is below WCAG AA contrast',
                        })}
                      </span>
                    </Box>
                  )}
                </Box>
              </Box>
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                label={t('branding.tagline.label', { defaultValue: 'Tagline' })}
                placeholder="Software engineering, delivered."
                value={formData.tagline}
                onChange={handleChange('tagline')}
                onBlur={onTaglineBlur}
                inputProps={{ maxLength: 80 }}
                helperText={
                  taglineWarning
                    || `${formData.tagline.length}/80 — ${t('branding.tagline.helper', { defaultValue: 'A 1-line positioning statement under your name.' })}`
                }
                error={Boolean(taglineWarning)}
                data-testid="company-tagline-input"
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                label={t('branding.heroImage.label', { defaultValue: 'Hero Banner URL' })}
                placeholder="https://cdn.yourcompany.com/banner.jpg"
                value={formData.heroImageUrl}
                onChange={handleChange('heroImageUrl')}
                helperText={t('branding.heroImage.helper', { defaultValue: 'JPG, PNG, or WebP, ~1200x300, public HTTPS URL.' })}
                data-testid="company-hero-image-input"
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                label={t('branding.agentName.label', { defaultValue: 'AI Agent Name' })}
                placeholder="Sigma Concierge"
                value={formData.agentName}
                onChange={handleChange('agentName')}
                onBlur={onAgentNameBlur}
                inputProps={{ maxLength: 30 }}
                helperText={
                  agentNameWarning
                    || t('branding.agentName.helper', { defaultValue: 'What candidates see when chatting with your AI on /companies/:slug and /jobs/:slug.' })
                }
                error={Boolean(agentNameWarning)}
                data-testid="company-agent-name-input"
              />
            </Grid>
          </Grid>

          <Button
            type="submit" variant="contained" size="large"
            sx={{ mt: 3 }}
            disabled={mutation.isPending || !canSaveBrandColor}
            data-testid="company-profile-save-button"
          >
            {mutation.isPending ? <CircularProgress size={24} /> : 'Save Changes'}
          </Button>
        </form>
      </Paper>

      {/* Wave 30.4 — Customize Branding dialog (form + 3 preview tabs) */}
      <CustomizeBrandingDialog
        open={customizeOpen}
        onClose={() => setCustomizeOpen(false)}
        initial={{
          name: formData.name,
          slug: 'preview',
          brandColor: formData.brandColor,
          tagline: formData.tagline,
          agentName: formData.agentName,
          logoUrl: formData.logoUrl,
          heroImageUrl: formData.heroImageUrl,
          description: formData.description,
        }}
        standalonePreviewUrl={`${import.meta.env.BASE_URL}company/branding/preview`}
        onSave={async (next: BrandingSnapshot, ackLowContrast: boolean) => {
          // Issue D — only forward the override when the dialog says it's
          // meaningful (low-contrast color + checkbox ticked).
          const dialogColorBelowAA =
            Boolean(next.brandColor) &&
            isValidHex(next.brandColor) &&
            !meetsAAAgainstWhite(next.brandColor);
          // Backend mapper has PATCH semantics on the four "branding" fields
          // (brandColor / heroImageUrl / tagline / agentName): null = "no
          // change", "" = clear. Reset-to-default depends on this — DO NOT
          // coerce '' to null on those four, otherwise the reset never
          // persists. Other fields (description, logoUrl) keep the legacy
          // `|| undefined` behaviour so empty inputs don't accidentally
          // overwrite valid stored values.
          await mutation.mutateAsync({
            name: next.name,
            cnpj: formData.cnpj || undefined,
            website: formData.website || undefined,
            sector: formData.sector || undefined,
            size: formData.size || undefined,
            description: next.description || undefined,
            logoUrl: next.logoUrl || undefined,
            country: formData.country || undefined,
            city: formData.city || undefined,
            countries: formData.countries.length > 0 ? formData.countries : undefined,
            brandColor: next.brandColor,
            heroImageUrl: next.heroImageUrl,
            tagline: next.tagline,
            agentName: next.agentName,
            acknowledgeLowContrast: ackLowContrast && dialogColorBelowAA ? true : undefined,
          });
          // Mirror dialog edits back into the page form state so users see them
          // reflected when they continue editing on the page.
          setFormData((prev) => ({
            ...prev,
            name: next.name,
            brandColor: next.brandColor,
            tagline: next.tagline,
            agentName: next.agentName,
            heroImageUrl: next.heroImageUrl,
            logoUrl: next.logoUrl,
            description: next.description,
          }));
        }}
      />
    </Box>
  );
};
