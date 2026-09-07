import React, { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import {
  Box,
  Grid,
  TextField,
  Button,
  Alert,
  InputAdornment,
  Tooltip,
  Link as MuiLink,
} from '@mui/material';
import CheckCircleOutlineIcon from '@mui/icons-material/CheckCircleOutline';
import HighlightOffIcon from '@mui/icons-material/HighlightOff';
import WarningAmberIcon from '@mui/icons-material/WarningAmber';
import { useUpdateProfile, useCreateProfile } from '../../hooks/useProfile';
import type { Profile, CreateProfileRequest } from '../../types/profile';
import { LocationAutocompleteInput } from '../location/LocationAutocompleteInput';
import { isValidCpf } from '../../utils/cpfValidator';
import { getCurrentUser } from '../../api/auth';

interface ProfileFormProps {
  profile?: Profile;
}

type CpfStatus = 'valid' | 'invalid' | 'missing';

/**
 * 2026-05-06 PM feedback (Profile Info CPF) — derive a tri-state status
 * from the formatted CPF string. CPF is read-only on this surface: it
 * is set once at signup or via the /account/complete-profile flow
 * (Gap A), and the backend silently ignores any cpf field on PUT.
 *
 * <p>2026-05-07 bug fix — the CPF source is /auth/me (User row),
 * NOT /api/profiles/me (Profile row). A user can complete the CPF
 * gate before creating a Profile (Google signup → CPF gate → editor
 * before profile creation), in which case ProfileResponse is never
 * delivered (404). The User row is the authoritative source.
 */
function deriveCpfStatus(cpf: string | null | undefined): CpfStatus {
  if (cpf == null || cpf.trim() === '') return 'missing';
  return isValidCpf(cpf) ? 'valid' : 'invalid';
}

export const ProfileForm: React.FC<ProfileFormProps> = ({ profile }) => {
  const [formData, setFormData] = useState({
    fullName: profile?.fullName || '',
    headline: profile?.headline || '',
    summary: profile?.summary || '',
    location: profile?.location || '',
    beyondWork: profile?.beyondWork || '',
  });
  const { t } = useTranslation('profile');

  const updateMutation = useUpdateProfile();
  const createMutation = useCreateProfile();

  // 2026-05-07 bug fix — read CPF from /auth/me (User row), not from
  // ProfileResponse. The User row is the source of truth and is always
  // present even when the user hasn't created a Profile yet (Google
  // signup → CPF gate → editor open before first profile creation).
  // Mirrors the cache key + staleTime used by RequireCpf so they share
  // the cache and only one request is in flight per render.
  const { data: currentUser } = useQuery({
    queryKey: ['auth', 'me'],
    queryFn: getCurrentUser,
    staleTime: 60_000,
    retry: 1,
  });

  const handleChange = (
    e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>
  ) => {
    const { name, value } = e.target;
    setFormData((prev) => ({
      ...prev,
      [name]: value,
    }));
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();

    if (profile) {
      // CPF is intentionally NOT included in the payload — server-side
      // immutability guard. Even if it were, the backend's
      // UpdateProfileRequest record has no cpf component and Jackson
      // drops unknown fields silently.
      updateMutation.mutate({
        profileId: profile.id,
        data: {
          fullName: formData.fullName.trim(),
          headline: formData.headline.trim() || undefined,
          summary: formData.summary.trim() || undefined,
          location: formData.location.trim() || undefined,
          beyondWork: formData.beyondWork.trim() || undefined,
          version: profile.version,
        },
      });
    } else {
      const createData: CreateProfileRequest = {
        fullName: formData.fullName.trim(),
        headline: formData.headline.trim() || undefined,
        summary: formData.summary.trim() || undefined,
        location: formData.location.trim() || undefined,
        beyondWork: formData.beyondWork.trim() || undefined,
      };
      createMutation.mutate(createData);
    }
  };

  const isLoading = updateMutation.isPending || createMutation.isPending;
  const error = updateMutation.error || createMutation.error;
  const isSuccess = updateMutation.isSuccess || createMutation.isSuccess;

  // Prefer the User-row CPF (/auth/me) — it is the source of truth.
  // Fall back to ProfileResponse.cpf for backwards compatibility (the
  // BE still emits it, owner-only). Both should agree; if they ever
  // diverge, /auth/me wins because it does not depend on the Profile
  // existing.
  const cpfFromUser = currentUser?.cpf ?? null;
  const cpfFromProfile = profile?.cpf ?? null;
  const cpfValue = cpfFromUser ?? cpfFromProfile ?? '';
  const cpfStatus = deriveCpfStatus(cpfValue);
  const completeProfileHref = `${import.meta.env.BASE_URL}account/complete-profile`;

  let cpfAdornment: React.ReactNode = null;
  let cpfHelperText: string | undefined;
  let cpfHelperColor: 'success' | 'error' | 'warning' | undefined;

  if (cpfStatus === 'valid') {
    cpfAdornment = (
      <Tooltip title={t('form.cpfValid')}>
        <CheckCircleOutlineIcon
          color="success"
          fontSize="small"
          data-testid="profile-cpf-status-valid"
        />
      </Tooltip>
    );
    cpfHelperText = t('form.cpfValid');
    cpfHelperColor = 'success';
  } else if (cpfStatus === 'invalid') {
    cpfAdornment = (
      <Tooltip title={t('form.cpfInvalid')}>
        <HighlightOffIcon
          color="error"
          fontSize="small"
          data-testid="profile-cpf-status-invalid"
        />
      </Tooltip>
    );
    cpfHelperText = t('form.cpfInvalid');
    cpfHelperColor = 'error';
  } else {
    cpfAdornment = (
      <Tooltip title={t('form.cpfMissing')}>
        <WarningAmberIcon
          color="warning"
          fontSize="small"
          data-testid="profile-cpf-status-missing"
        />
      </Tooltip>
    );
  }

  return (
    <Box component="form" onSubmit={handleSubmit} sx={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
      <Grid container spacing={3}>
        <Grid item xs={12} md={6}>
          <TextField
            fullWidth
            id="fullName"
            name="fullName"
            label={t('form.fullName')}
            value={formData.fullName}
            onChange={handleChange}
            required
          />
        </Grid>
        <Grid item xs={12} md={6}>
          <TextField
            fullWidth
            id="cpf"
            name="cpf"
            label={t('form.cpf')}
            value={cpfValue}
            // Read-only at the FE (visibly inert) AND at the BE
            // (UpdateProfileRequest has no cpf field). The Tooltip
            // adornment shows the validation status; helperText
            // surfaces the same copy below the field for screen
            // readers.
            InputProps={{
              readOnly: true,
              endAdornment: <InputAdornment position="end">{cpfAdornment}</InputAdornment>,
            }}
            inputProps={{
              'data-testid': 'profile-cpf-input',
              'aria-readonly': true,
            }}
            disabled={cpfStatus === 'missing'}
            placeholder={cpfStatus === 'missing' ? '—' : undefined}
            helperText={cpfHelperText}
            FormHelperTextProps={cpfHelperColor ? { sx: { color: (theme) => theme.palette[cpfHelperColor!].main } } : undefined}
          />
          {cpfStatus === 'missing' && (
            <Box
              data-testid="profile-cpf-missing-warning"
              sx={{ mt: 0.5, fontSize: 12, color: 'warning.main', display: 'flex', alignItems: 'center', gap: 0.5 }}
            >
              {t('form.cpfMissing')}{' '}
              <MuiLink
                href={completeProfileHref}
                data-testid="profile-cpf-complete-link"
                underline="hover"
              >
                {t('form.cpfMissingLink')}
              </MuiLink>
            </Box>
          )}
        </Grid>
        <Grid item xs={12} md={6}>
          <TextField
            fullWidth
            id="headline"
            name="headline"
            label={t('form.headline')}
            value={formData.headline}
            onChange={handleChange}
          />
        </Grid>
      </Grid>

      <TextField
        fullWidth
        id="summary"
        name="summary"
        label={t('form.summary')}
        value={formData.summary}
        onChange={handleChange}
        multiline
        rows={4}
      />

      {/*
        Spec 051 — "Who are you outside LinkedIn?" (Reid Hoffman).

        Rendered as the QUESTION, not as a field label, because the question is the
        product: a box called "Personal notes" gets another polished paragraph, while
        the question itself invites an actual answer. The helper text states plainly
        that this is never published — without that, people write for an audience and
        we get a second summary.
      */}
      <TextField
        fullWidth
        id="beyondWork"
        name="beyondWork"
        label={t('form.beyondWork')}
        placeholder={t('form.beyondWorkPlaceholder')}
        helperText={t('form.beyondWorkHelper')}
        value={formData.beyondWork}
        onChange={handleChange}
        multiline
        rows={4}
        inputProps={{ maxLength: 2000 }}
        data-testid="profile-beyond-work"
      />

      <LocationAutocompleteInput
        value={formData.location ? { displayName: formData.location } : null}
        onChange={(loc) => setFormData(prev => ({ ...prev, location: loc?.displayName ?? '' }))}
        type="city"
        label={t('form.location')}
        testId="profile-location-autocomplete"
      />

      {isSuccess && (
        <Alert severity="success">{t('form.saveSuccess')}</Alert>
      )}

      {error && (
        <Alert severity="error">
          {error instanceof Error ? error.message : t('form.failedToSave')}
        </Alert>
      )}

      <Box sx={{ display: 'flex', justifyContent: 'flex-end' }}>
        <Button
          type="submit"
          variant="contained"
          disabled={isLoading}
        >
          {isLoading ? t('common:status.saving') : profile ? t('form.updateButton') : t('form.createButton')}
        </Button>
      </Box>
    </Box>
  );
};
