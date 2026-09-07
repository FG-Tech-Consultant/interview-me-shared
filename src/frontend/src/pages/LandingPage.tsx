import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import {
  Box,
  Container,
  Typography,
  Grid,
  Paper,
  Button,
  Chip,
} from '@mui/material';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import BusinessIcon from '@mui/icons-material/Business';
import CheckCircleOutlineIcon from '@mui/icons-material/CheckCircleOutline';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import AppVersion from '../components/common/AppVersion';

export default function LandingPage() {
  const { t } = useTranslation('landing');
  const { t: tLegal } = useTranslation('legal');

  const professionalBullets = t('professional.bullets', { returnObjects: true }) as string[];
  const companyBullets = t('company.bullets', { returnObjects: true }) as string[];

  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default', py: 4 }}>
      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>

      <Container maxWidth="md">
        <Box sx={{ textAlign: 'center', mb: 5, mt: 2 }}>
          <Typography variant="h2" fontWeight={700} gutterBottom color="primary.main">
            {t('title')}
          </Typography>
          <Typography variant="h5" color="text.primary" sx={{ mb: 1 }}>
            {t('tagline')}
          </Typography>
          <Typography variant="body1" color="text.secondary" sx={{ maxWidth: 640, mx: 'auto' }}>
            {t('subtitle')}
          </Typography>
        </Box>

        <Grid container spacing={4} sx={{ mb: 4 }}>
          <Grid item xs={12} md={6}>
            <Paper
              elevation={2}
              sx={{
                p: 4,
                height: '100%',
                display: 'flex',
                flexDirection: 'column',
                borderTop: '4px solid',
                borderTopColor: 'primary.main',
              }}
              data-testid="landing-card-professional"
            >
              <Box sx={{ display: 'flex', alignItems: 'center', mb: 2 }}>
                <PersonOutlineIcon color="primary" sx={{ fontSize: 32, mr: 1 }} />
                <Chip label={t('professional.label')} color="primary" size="small" />
              </Box>
              <Typography variant="h5" fontWeight={600} sx={{ mb: 2 }}>
                {t('professional.headline')}
              </Typography>
              <Box sx={{ flexGrow: 1, mb: 3 }}>
                {professionalBullets.map((b, i) => (
                  <Box key={i} sx={{ display: 'flex', alignItems: 'flex-start', mb: 1 }}>
                    <CheckCircleOutlineIcon fontSize="small" color="primary" sx={{ mr: 1, mt: 0.3 }} />
                    <Typography variant="body2">{b}</Typography>
                  </Box>
                ))}
              </Box>
              <Link to="/register" style={{ textDecoration: 'none' }}>
                <Button
                  variant="contained"
                  color="primary"
                  size="large"
                  fullWidth
                  data-testid="landing-cta-professional-primary"
                >
                  {t('professional.primaryCta')}
                </Button>
              </Link>
              <Box sx={{ textAlign: 'center', mt: 1 }}>
                <Link to="/login" style={{ textDecoration: 'none' }}>
                  <Typography variant="body2" color="primary" data-testid="landing-cta-professional-login">
                    {t('professional.secondaryCta')}
                  </Typography>
                </Link>
              </Box>
            </Paper>
          </Grid>

          <Grid item xs={12} md={6}>
            <Paper
              elevation={2}
              sx={{
                p: 4,
                height: '100%',
                display: 'flex',
                flexDirection: 'column',
                borderTop: '4px solid',
                borderTopColor: 'secondary.main',
              }}
              data-testid="landing-card-company"
            >
              <Box sx={{ display: 'flex', alignItems: 'center', mb: 2 }}>
                <BusinessIcon color="secondary" sx={{ fontSize: 32, mr: 1 }} />
                <Chip label={t('company.label')} color="secondary" size="small" />
              </Box>
              <Typography variant="h5" fontWeight={600} sx={{ mb: 2 }}>
                {t('company.headline')}
              </Typography>
              <Box sx={{ flexGrow: 1, mb: 3 }}>
                {companyBullets.map((b, i) => (
                  <Box key={i} sx={{ display: 'flex', alignItems: 'flex-start', mb: 1 }}>
                    <CheckCircleOutlineIcon fontSize="small" color="secondary" sx={{ mr: 1, mt: 0.3 }} />
                    <Typography variant="body2">{b}</Typography>
                  </Box>
                ))}
              </Box>
              <Link to="/company/register" style={{ textDecoration: 'none' }}>
                <Button
                  variant="contained"
                  color="secondary"
                  size="large"
                  fullWidth
                  data-testid="landing-cta-company-primary"
                >
                  {t('company.primaryCta')}
                </Button>
              </Link>
              <Box sx={{ textAlign: 'center', mt: 1 }}>
                <Link to="/login?audience=company" style={{ textDecoration: 'none' }}>
                  <Typography variant="body2" color="secondary" data-testid="landing-cta-company-login">
                    {t('company.secondaryCta')}
                  </Typography>
                </Link>
              </Box>
            </Paper>
          </Grid>
        </Grid>

        <Box sx={{ textAlign: 'center', mb: 4 }}>
          <Typography variant="body2" color="text.secondary" component="span">
            {t('footer.learnMore')}{' '}
          </Typography>
          <Link to="/about" style={{ textDecoration: 'none' }}>
            <Typography variant="body2" color="primary" component="span" sx={{ fontWeight: 500 }}>
              {t('footer.aboutLink')}
            </Typography>
          </Link>
        </Box>

        {/* Spec 039 — legal footer links (REQ-006). */}
        <Box sx={{ textAlign: 'center', mb: 2, display: 'flex', justifyContent: 'center', gap: 2 }} data-testid="landing-legal-links">
          <Link to="/legal/terms" style={{ textDecoration: 'none' }}>
            <Typography variant="body2" color="primary" component="span">{tLegal('common.linkTerms')}</Typography>
          </Link>
          <Link to="/legal/privacy" style={{ textDecoration: 'none' }}>
            <Typography variant="body2" color="primary" component="span">{tLegal('common.linkPrivacy')}</Typography>
          </Link>
        </Box>

        <Box sx={{ textAlign: 'center', display: 'flex', justifyContent: 'center', alignItems: 'center', gap: 1 }}>
          <Typography variant="body2" color="text.secondary">
            FHSG Software &amp; Entertainment — CNPJ 24.630.201/0001-30 — by{' '}
            <a href="https://github.com/fhgomes" target="_blank" rel="noopener noreferrer" style={{ color: 'inherit' }}>
              fhgomes
            </a>
          </Typography>
          <AppVersion sx={{}} />
        </Box>
      </Container>
    </Box>
  );
}
