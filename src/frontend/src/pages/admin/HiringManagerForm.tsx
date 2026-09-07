// Wave 33 / Spec 030 — Admin form page for creating/editing hiring managers.
//
// Single component with both modes inferred from the route param:
//   /admin/hiring-managers/new      → create
//   /admin/hiring-managers/:id/edit → edit
//
// Per im-implementer hard rule #4 (trim before submit + map fieldErrors):
//   - All text fields .trim() before POST/PUT
//   - 400 fieldErrors / business-error responses surface as TextField
//     error+helperText where applicable.
//
// Privacy default (spec): acceptsDirectMessages defaults to FALSE on
// create. The toggle is the only way to opt in.
import React from 'react';
import {
  Alert, Avatar, Box, Button, Chip, CircularProgress, Divider,
  FormControlLabel, Grid, IconButton, Paper, Stack, Switch, TextField,
  Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate, useParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import SaveIcon from '@mui/icons-material/Save';
import CloseIcon from '@mui/icons-material/Close';
import { useSnackbar } from 'notistack';
import { hiringManagerApi } from '../../api/hiringManagerApi';
import type {
  HiringManagerCreateRequest, HiringManagerLinks, HiringManagerUpdateRequest,
} from '../../types/hiringManager';

type LinkKey = keyof HiringManagerLinks;
const LINK_KEYS: LinkKey[] = ['linkedin', 'github', 'twitter', 'mastodon', 'website'];

function slugify(name: string): string {
  return name
    .toLowerCase()
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/[^a-z0-9\s-]/g, '')
    .replace(/\s+/g, '-')
    .replace(/-+/g, '-')
    .replace(/^-|-$/g, '')
    .slice(0, 80);
}

const HiringManagerForm: React.FC = () => {
  const { t } = useTranslation('hiringManager');
  const { id } = useParams<{ id: string }>();
  const isEdit = Boolean(id);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const base = import.meta.env.BASE_URL;
  const listPath = `${base}admin/hiring-managers`.replace('//', '/');

  const [name, setName] = React.useState('');
  const [slug, setSlug] = React.useState('');
  const [slugTouched, setSlugTouched] = React.useState(false);
  const [photoUrl, setPhotoUrl] = React.useState('');
  const [bioMd, setBioMd] = React.useState('');
  const [role, setRole] = React.useState('');
  const [yearsInCompany, setYearsInCompany] = React.useState<string>('');
  const [techInput, setTechInput] = React.useState('');
  const [techStack, setTechStack] = React.useState<string[]>([]);
  const [links, setLinks] = React.useState<HiringManagerLinks>({});
  const [acceptsDM, setAcceptsDM] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = React.useState<Record<string, string>>({});

  const { isLoading: loadingExisting } = useQuery({
    queryKey: ['hiring-manager', id],
    queryFn: () => hiringManagerApi.get(Number(id)),
    enabled: isEdit,
    select: (hm) => {
      setName(hm.name);
      setSlug(hm.slug);
      setSlugTouched(true);
      setPhotoUrl(hm.photoUrl ?? '');
      setBioMd(hm.bioMd ?? '');
      setRole(hm.role ?? '');
      setYearsInCompany(hm.yearsInCompany == null ? '' : String(hm.yearsInCompany));
      setTechStack(hm.techStack ?? []);
      setLinks(hm.links ?? {});
      setAcceptsDM(Boolean(hm.acceptsDirectMessages));
      return hm;
    },
  });

  // Auto-generate slug from name in create mode (until user edits slug).
  React.useEffect(() => {
    if (!isEdit && !slugTouched) {
      setSlug(slugify(name));
    }
  }, [name, slugTouched, isEdit]);

  const createMutation = useMutation({
    mutationFn: (payload: HiringManagerCreateRequest) => hiringManagerApi.create(payload),
    onSuccess: () => {
      enqueueSnackbar(t('form.saved'), { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['hiring-managers', 'list'] });
      navigate(listPath);
    },
    onError: (err: any) => mapError(err),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: HiringManagerUpdateRequest) => hiringManagerApi.update(Number(id), payload),
    onSuccess: () => {
      enqueueSnackbar(t('form.saved'), { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['hiring-managers', 'list'] });
      queryClient.invalidateQueries({ queryKey: ['hiring-manager', id] });
      navigate(listPath);
    },
    onError: (err: any) => mapError(err),
  });

  function mapError(err: any) {
    const data = err?.response?.data;
    if (data?.error === 'slug_already_in_use') {
      setFieldErrors({ slug: t('form.validation.slugUnique') });
      setError(t('form.validation.slugUnique'));
      return;
    }
    if (data?.error === 'bio_html_not_allowed') {
      setFieldErrors({ bioMd: t('form.validation.bioHtml') });
      setError(t('form.validation.bioHtml'));
      return;
    }
    if (data?.error === 'invalid_url') {
      setError(data.message ?? t('form.validation.urlHttps'));
      return;
    }
    setError((data?.message as string) ?? (err?.message as string) ?? 'Save failed');
  }

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setFieldErrors({});
    const trimmedName = name.trim();
    const trimmedSlug = slug.trim();
    const trimmedPhoto = photoUrl.trim();
    const trimmedRole = role.trim();
    const trimmedBio = bioMd.trim();

    const cleanedLinks: HiringManagerLinks = {};
    for (const k of LINK_KEYS) {
      const v = (links[k] ?? '').trim();
      if (v) cleanedLinks[k] = v;
    }

    const payload: HiringManagerCreateRequest & HiringManagerUpdateRequest = {
      name: trimmedName,
      slug: trimmedSlug || undefined,
      photoUrl: trimmedPhoto || undefined,
      bioMd: trimmedBio || undefined,
      role: trimmedRole || undefined,
      yearsInCompany: yearsInCompany.trim() === ''
        ? undefined
        : Number.parseInt(yearsInCompany.trim(), 10),
      techStack: techStack.length ? techStack : undefined,
      links: Object.keys(cleanedLinks).length ? cleanedLinks : undefined,
      acceptsDirectMessages: acceptsDM,
    };

    if (isEdit) {
      updateMutation.mutate(payload as HiringManagerUpdateRequest);
    } else {
      createMutation.mutate(payload as HiringManagerCreateRequest);
    }
  };

  const addTech = () => {
    const v = techInput.trim();
    if (!v) return;
    if (!techStack.includes(v)) setTechStack((p) => [...p, v]);
    setTechInput('');
  };

  if (isEdit && loadingExisting) {
    return <Box sx={{ display: 'flex', justifyContent: 'center', mt: 8 }}><CircularProgress /></Box>;
  }

  const isSaving = createMutation.isPending || updateMutation.isPending;

  return (
    <Box>
      <Button startIcon={<ArrowBackIcon />} onClick={() => navigate(listPath)} sx={{ mb: 2 }}>
        {t('form.cancel')}
      </Button>
      <Typography variant="h4" gutterBottom>
        {isEdit ? t('form.title.edit') : t('form.title.create')}
      </Typography>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}

      <Paper sx={{ p: 3 }}>
        <form onSubmit={handleSubmit}>
          <Grid container spacing={3}>
            <Grid item xs={12} sm={8}>
              <TextField
                label={t('form.fields.name')}
                placeholder={t('form.fields.namePlaceholder')}
                value={name}
                onChange={(e) => setName(e.target.value)}
                required
                fullWidth
                inputProps={{ 'data-testid': 'hm-form-name' }}
                error={Boolean(fieldErrors.name)}
                helperText={fieldErrors.name}
              />
            </Grid>
            <Grid item xs={12} sm={4}>
              <TextField
                label={t('form.fields.slug')}
                value={slug}
                onChange={(e) => { setSlug(e.target.value); setSlugTouched(true); }}
                fullWidth
                helperText={fieldErrors.slug ?? t('form.fields.slugHelper')}
                error={Boolean(fieldErrors.slug)}
                inputProps={{ 'data-testid': 'hm-form-slug' }}
              />
            </Grid>

            <Grid item xs={12}>
              <Stack direction="row" spacing={2} alignItems="center">
                <Avatar src={photoUrl || undefined} sx={{ width: 56, height: 56 }}>
                  {name[0] ?? '?'}
                </Avatar>
                <TextField
                  label={t('form.fields.photoUrl')}
                  value={photoUrl}
                  onChange={(e) => setPhotoUrl(e.target.value)}
                  fullWidth
                  helperText={t('form.fields.photoUrlHelper')}
                  inputProps={{ 'data-testid': 'hm-form-photo-url' }}
                />
              </Stack>
            </Grid>

            <Grid item xs={12} sm={6}>
              <TextField
                label={t('form.fields.role')}
                placeholder={t('form.fields.rolePlaceholder')}
                value={role}
                onChange={(e) => setRole(e.target.value)}
                fullWidth
                inputProps={{ 'data-testid': 'hm-form-role' }}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                label={t('form.fields.yearsInCompany')}
                type="number"
                inputProps={{ min: 0, max: 60, 'data-testid': 'hm-form-years' }}
                value={yearsInCompany}
                onChange={(e) => setYearsInCompany(e.target.value)}
                fullWidth
              />
            </Grid>

            <Grid item xs={12}>
              <TextField
                label={t('form.fields.bioMd')}
                value={bioMd}
                onChange={(e) => setBioMd(e.target.value)}
                fullWidth
                multiline
                minRows={5}
                helperText={fieldErrors.bioMd ?? t('form.fields.bioMdHelper')}
                error={Boolean(fieldErrors.bioMd)}
                inputProps={{ 'data-testid': 'hm-form-bio' }}
              />
            </Grid>

            <Grid item xs={12}>
              <Divider sx={{ my: 1 }}>{t('form.fields.techStack')}</Divider>
              <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
                <TextField
                  size="small"
                  value={techInput}
                  onChange={(e) => setTechInput(e.target.value)}
                  onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); addTech(); } }}
                  fullWidth
                  inputProps={{ 'data-testid': 'hm-form-tech-input' }}
                />
                <Button onClick={addTech} variant="outlined" size="small">+</Button>
              </Stack>
              <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.5 }}>
                {techStack.map((tag) => (
                  <Chip
                    key={tag}
                    label={tag}
                    onDelete={() => setTechStack((p) => p.filter((x) => x !== tag))}
                    size="small"
                  />
                ))}
              </Box>
              <Typography variant="caption" color="text.secondary">{t('form.fields.techStackHelper')}</Typography>
            </Grid>

            <Grid item xs={12}>
              <Divider sx={{ my: 1 }}>{t('form.fields.links.section')}</Divider>
              <Grid container spacing={2}>
                {LINK_KEYS.map((key) => (
                  <Grid item xs={12} sm={6} key={key}>
                    <TextField
                      label={t(`form.fields.links.${key}`)}
                      value={links[key] ?? ''}
                      onChange={(e) => setLinks((prev) => ({ ...prev, [key]: e.target.value }))}
                      fullWidth
                      InputProps={{
                        endAdornment: links[key] ? (
                          <IconButton
                            size="small"
                            onClick={() => setLinks((prev) => {
                              const copy = { ...prev };
                              delete copy[key];
                              return copy;
                            })}
                          >
                            <CloseIcon fontSize="small" />
                          </IconButton>
                        ) : null,
                      }}
                      inputProps={{ 'data-testid': `hm-form-link-${key}` }}
                    />
                  </Grid>
                ))}
              </Grid>
            </Grid>

            <Grid item xs={12}>
              <FormControlLabel
                control={
                  <Switch
                    checked={acceptsDM}
                    onChange={(e) => setAcceptsDM(e.target.checked)}
                    inputProps={{ 'aria-label': t('form.fields.acceptsDirectMessages'), 'data-testid': 'hm-form-accepts-dm' } as any}
                  />
                }
                label={t('form.fields.acceptsDirectMessages')}
              />
              <Typography variant="caption" color="text.secondary" sx={{ display: 'block', ml: 4 }}>
                {t('form.fields.acceptsDirectMessagesHelper')}
              </Typography>
            </Grid>

            <Grid item xs={12}>
              <Stack direction="row" spacing={2} justifyContent="flex-end">
                <Button variant="outlined" onClick={() => navigate(listPath)}>{t('form.cancel')}</Button>
                <Button
                  type="submit"
                  variant="contained"
                  startIcon={isSaving ? <CircularProgress size={16} /> : <SaveIcon />}
                  disabled={isSaving || !name.trim()}
                  data-testid="hm-form-save"
                >
                  {t('form.save')}
                </Button>
              </Stack>
            </Grid>
          </Grid>
        </form>
      </Paper>
    </Box>
  );
};

export default HiringManagerForm;
