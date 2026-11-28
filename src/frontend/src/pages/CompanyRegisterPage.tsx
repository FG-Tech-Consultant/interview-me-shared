import React, { useState } from 'react';
import {
  Box, Button, Container, TextField, Typography, Paper, Grid,
  MenuItem, Select, FormControl, InputLabel, Alert, CircularProgress,
  Link as MuiLink,
  Checkbox,
  FormControlLabel,
} from '@mui/material';
import { useNavigate, Link } from 'react-router-dom';
import { Trans, useTranslation } from 'react-i18next';
import { normalizeLocale } from '../constants/locales';
import { companyApi } from '../api/companyApi';
import type { CompanyRegistrationRequest } from '../types/company';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import AppVersion from '../components/common/AppVersion';

const COMPANY_SIZE_VALUES = ['STARTUP', 'SMB', 'ENTERPRISE'] as const;

export const CompanyRegisterPage: React.FC = () => {
  const navigate = useNavigate();
  const { t, i18n } = useTranslation('company');
  const { t: tLegal } = useTranslation('legal');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [formData, setFormData] = useState<CompanyRegistrationRequest>({
    companyName: '',
    sector: '',
    size: '',
    website: '',
    country: '',
    city: '',
    description: '',
    adminName: '',
    email: '',
    password: '',
    termsAccepted: false,
  });

  const handleChange = (field: keyof CompanyRegistrationRequest) => (
    e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement> | { target: { value: string } }
  ) => {
    setFormData(prev => ({ ...prev, [field]: e.target.value }));
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setLoading(true);
    setError(null);

    try {
      const trimmed: CompanyRegistrationRequest = {
        ...formData,
        companyName: formData.companyName.trim(),
        adminName: formData.adminName.trim(),
        email: formData.email.trim(),
        password: formData.password.trim(),
        sector: formData.sector?.trim(),
        website: formData.website?.trim(),
        country: formData.country?.trim(),
        city: formData.city?.trim(),
        description: formData.description?.trim(),
        locale: normalizeLocale(i18n.language),
      };
      const response = await companyApi.register(trimmed);
      localStorage.setItem('token', response.token);
      navigate('/company/dashboard');
    } catch (err: unknown) {
      const errorMsg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message
        || t('register.errorDefault');
      setError(errorMsg);
    } finally {
      setLoading(false);
    }
  };

  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default', py: 4, position: 'relative' }}>
      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>
      <Container maxWidth="md">
      <Paper sx={{ p: 4 }} elevation={3}>
        <Typography variant="h4" gutterBottom align="center">
          {t('register.title')}
        </Typography>
        <Typography variant="body1" color="text.secondary" align="center" sx={{ mb: 3 }}>
          {t('register.subtitle')}
        </Typography>

        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}

        <form onSubmit={handleSubmit}>
          <Typography variant="h6" sx={{ mt: 2, mb: 1 }}>{t('register.sectionCompany')}</Typography>
          <Grid container spacing={2}>
            <Grid item xs={12}>
              <TextField
                fullWidth required label={t('register.companyName')}
                value={formData.companyName}
                onChange={handleChange('companyName')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label={t('register.sector')}
                placeholder={t('register.sectorPlaceholder')}
                value={formData.sector}
                onChange={handleChange('sector')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <FormControl fullWidth>
                <InputLabel>{t('register.size')}</InputLabel>
                <Select
                  value={formData.size}
                  label={t('register.size')}
                  onChange={(e) => setFormData(prev => ({ ...prev, size: e.target.value }))}
                >
                  {COMPANY_SIZE_VALUES.map(value => (
                    <MenuItem key={value} value={value}>{t(`register.sizes.${value}`)}</MenuItem>
                  ))}
                </Select>
              </FormControl>
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label={t('register.website')}
                placeholder={t('register.websitePlaceholder')}
                value={formData.website}
                onChange={handleChange('website')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label={t('register.country')}
                value={formData.country}
                onChange={handleChange('country')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth label={t('register.city')}
                value={formData.city}
                onChange={handleChange('city')}
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth label={t('register.description')} multiline rows={3}
                placeholder={t('register.descriptionPlaceholder')}
                value={formData.description}
                onChange={handleChange('description')}
              />
            </Grid>
          </Grid>

          <Typography variant="h6" sx={{ mt: 3, mb: 1 }}>{t('register.sectionAdmin')}</Typography>
          <Grid container spacing={2}>
            <Grid item xs={12}>
              <TextField
                fullWidth required label={t('register.adminName')}
                value={formData.adminName}
                onChange={handleChange('adminName')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth required label={t('register.email')} type="email"
                value={formData.email}
                onChange={handleChange('email')}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth required label={t('register.password')} type="password"
                inputProps={{ minLength: 6 }}
                value={formData.password}
                onChange={handleChange('password')}
              />
            </Grid>
          </Grid>

          {/* Spec 039 — mandatory Terms/Privacy acceptance (REQ-002). */}
          <FormControlLabel
            sx={{ mt: 2, alignItems: 'flex-start' }}
            control={
              <Checkbox
                checked={formData.termsAccepted}
                onChange={(e) => setFormData(prev => ({ ...prev, termsAccepted: e.target.checked }))}
                inputProps={{ 'data-testid': 'company-register-terms-checkbox' } as any}
                sx={{ pt: 0 }}
              />
            }
            label={
              <Typography variant="body2" color="text.secondary">
                <Trans t={tLegal} i18nKey="consent.registrationLabel" components={{
                  terms: <Link to="/legal/terms" target="_blank" />,
                  privacy: <Link to="/legal/privacy" target="_blank" />,
                }} />
              </Typography>
            }
          />
          <Button
            type="submit" variant="contained" size="large" fullWidth
            sx={{ mt: 3 }}
            disabled={loading || !formData.termsAccepted}
          >
            {loading ? <CircularProgress size={24} /> : t('register.submit')}
          </Button>
        </form>

        <Box sx={{ mt: 2, textAlign: 'center' }}>
          <Typography variant="body2">
            {t('register.hasAccount')}{' '}
            <MuiLink component={Link} to="/login?audience=company">{t('register.signIn')}</MuiLink>
          </Typography>
        </Box>
      </Paper>
      {/* Spec 039 — legal footer links (REQ-006). */}
      <Box sx={{ mt: 2, display: 'flex', justifyContent: 'center', gap: 2 }} data-testid="company-register-legal-links">
        <Link to="/legal/terms" style={{ textDecoration: 'none' }}>
          <Typography variant="body2" color="secondary">{tLegal('common.linkTerms')}</Typography>
        </Link>
        <Link to="/legal/privacy" style={{ textDecoration: 'none' }}>
          <Typography variant="body2" color="secondary">{tLegal('common.linkPrivacy')}</Typography>
        </Link>
      </Box>
      <Box sx={{ mt: 1, textAlign: 'center', display: 'flex', justifyContent: 'center', alignItems: 'center', gap: 1 }}>
        <Typography variant="body2" color="text.secondary">
          Created and &copy; by{' '}
          <a href="https://github.com/fhgomes" target="_blank" rel="noopener noreferrer" style={{ color: 'inherit' }}>
            fhgomes
          </a>
        </Typography>
        <AppVersion sx={{}} />
      </Box>
      </Container>
    </Box>
  );
};
