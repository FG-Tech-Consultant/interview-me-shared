import { useTranslation } from 'react-i18next';
import { Helmet } from 'react-helmet-async';
import {
  Box,
  Container,
  Typography,
  Button,
  Stack,
  Grid,
  Paper,
  Divider,
  Link as MuiLink,
} from '@mui/material';
import { Link as RouterLink } from 'react-router-dom';
import HubIcon from '@mui/icons-material/Hub';
import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import SwapHorizIcon from '@mui/icons-material/SwapHoriz';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import AppVersion from '../components/common/AppVersion';
import AgentsToolsList from '../components/agents/AgentsToolsList';

/**
 * /agents — public devrel landing page (spec 032).
 *
 * Partial slice (overnight A2): hero + why-us + tools-list + footer.
 * Quickstart, use-cases, full Smithery badge come in a follow-up patch.
 *
 * Subpath: rendered at `${BASE_URL}agents`. All internal links use
 * `import.meta.env.BASE_URL` per CLAUDE.md frontend rule (Hard rule #7).
 */
export default function AgentsPage() {
  const { t } = useTranslation('agents');
  const baseUrl = import.meta.env.BASE_URL;

  const whyUsCards = [
    {
      key: 'card1',
      icon: <HubIcon sx={{ fontSize: 40 }} color="primary" />,
      title: t('whyUs.card1.title'),
      body: t('whyUs.card1.body'),
    },
    {
      key: 'card2',
      icon: <AutoAwesomeIcon sx={{ fontSize: 40 }} color="primary" />,
      title: t('whyUs.card2.title'),
      body: t('whyUs.card2.body'),
    },
    {
      key: 'card3',
      icon: <SwapHorizIcon sx={{ fontSize: 40 }} color="primary" />,
      title: t('whyUs.card3.title'),
      body: t('whyUs.card3.body'),
    },
  ];

  return (
    <Box
      data-testid="agents-page"
      sx={{ minHeight: '100vh', bgcolor: 'background.default' }}
    >
      <Helmet>
        <title>{t('seo.title')}</title>
        <meta name="description" content={t('seo.description')} />
        <meta property="og:title" content={t('seo.title')} />
        <meta property="og:description" content={t('seo.description')} />
        <meta property="og:type" content="website" />
        <meta name="twitter:card" content="summary_large_image" />
        <meta name="twitter:title" content={t('seo.title')} />
        <meta name="twitter:description" content={t('seo.description')} />
      </Helmet>

      {/* Top bar — back link + language switch */}
      <Container maxWidth="lg" sx={{ pt: 3, pb: 1 }}>
        <Stack
          direction="row"
          justifyContent="space-between"
          alignItems="center"
          sx={{ mb: 1 }}
        >
          <MuiLink
            component={RouterLink}
            to="/"
            underline="none"
            sx={{
              display: 'inline-flex',
              alignItems: 'center',
              color: 'primary.main',
            }}
            data-testid="agents-back-link"
          >
            <ArrowBackIcon fontSize="small" />
            <Typography variant="body2" sx={{ ml: 0.5 }}>
              {t('footer.back')}
            </Typography>
          </MuiLink>
          <ThemeToggle />
          <LanguageSelector />
        </Stack>
      </Container>

      {/* Hero */}
      <Box
        component="section"
        data-testid="agents-hero"
        sx={{ py: { xs: 6, md: 10 } }}
      >
        <Container maxWidth="md">
          <Stack spacing={3}>
            <Typography
              variant="overline"
              color="primary.main"
              fontWeight={700}
              data-testid="agents-hero-eyebrow"
            >
              {t('hero.eyebrow')}
            </Typography>
            <Typography
              variant="h2"
              component="h1"
              fontWeight={800}
              sx={{
                fontSize: { xs: '2.25rem', md: '3.5rem' },
                lineHeight: 1.15,
              }}
              data-testid="agents-hero-title"
            >
              {t('hero.title')}
            </Typography>
            <Typography
              variant="h6"
              component="p"
              color="text.secondary"
              sx={{ maxWidth: 720 }}
              data-testid="agents-hero-subtitle"
            >
              {t('hero.subtitle')}
            </Typography>
            <Stack
              direction={{ xs: 'column', sm: 'row' }}
              spacing={2}
              sx={{ pt: 1 }}
            >
              <Button
                variant="contained"
                size="large"
                href="#agents-tools-list"
                data-testid="agents-hero-cta-primary"
              >
                {t('hero.ctaPrimary')}
              </Button>
              <Button
                variant="outlined"
                size="large"
                href={
                  'mailto:tech.fernando.gomes@gmail.com' +
                  '?subject=' +
                  encodeURIComponent('[Interview Me MCP] Design Partner Program')
                }
                data-testid="agents-hero-cta-secondary"
              >
                {t('hero.ctaSecondary')}
              </Button>
            </Stack>
          </Stack>
        </Container>
      </Box>

      <Divider />

      {/* Why Us */}
      <Box
        component="section"
        data-testid="agents-why-us"
        sx={{ py: { xs: 6, md: 10 } }}
      >
        <Container maxWidth="lg">
          <Typography
            variant="h4"
            component="h2"
            fontWeight={700}
            sx={{ mb: { xs: 4, md: 6 } }}
            data-testid="agents-why-us-title"
          >
            {t('whyUs.title')}
          </Typography>
          <Grid container spacing={3}>
            {whyUsCards.map((card, idx) => (
              <Grid item xs={12} md={4} key={card.key}>
                <Paper
                  elevation={0}
                  variant="outlined"
                  data-testid={`agents-why-card-${idx + 1}`}
                  sx={{
                    p: 3,
                    height: '100%',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: 2,
                    borderRadius: 2,
                  }}
                >
                  {card.icon}
                  <Typography variant="h6" component="h3" fontWeight={700}>
                    {card.title}
                  </Typography>
                  <Typography variant="body2" color="text.secondary">
                    {card.body}
                  </Typography>
                </Paper>
              </Grid>
            ))}
          </Grid>
        </Container>
      </Box>

      <Divider />

      {/* Tools list */}
      <AgentsToolsList />

      <Divider />

      {/* Footer */}
      <Box
        component="footer"
        data-testid="agents-footer"
        sx={{ py: 4, bgcolor: 'background.paper' }}
      >
        <Container maxWidth="lg">
          <Stack
            direction={{ xs: 'column', sm: 'row' }}
            spacing={2}
            justifyContent="space-between"
            alignItems={{ xs: 'flex-start', sm: 'center' }}
          >
            <Stack direction="row" spacing={2} flexWrap="wrap" useFlexGap>
              <MuiLink
                component={RouterLink}
                to="/"
                underline="hover"
                color="text.secondary"
                variant="body2"
                data-testid="agents-footer-home"
              >
                {t('footer.back')}
              </MuiLink>
              <MuiLink
                href="https://github.com/fhgomes"
                target="_blank"
                rel="noopener noreferrer"
                underline="hover"
                color="text.secondary"
                variant="body2"
                data-testid="agents-footer-github"
              >
                {t('footer.github')}
              </MuiLink>
              <MuiLink
                href={`${baseUrl}swagger-ui/index.html`}
                target="_blank"
                rel="noopener noreferrer"
                underline="hover"
                color="text.secondary"
                variant="body2"
                data-testid="agents-footer-docs"
              >
                {t('footer.docs')}
              </MuiLink>
              <Typography
                variant="body2"
                color="text.secondary"
                data-testid="agents-footer-smithery"
              >
                {t('footer.smitheryComingSoon')}
              </Typography>
            </Stack>
            <AppVersion />
          </Stack>
        </Container>
      </Box>
    </Box>
  );
}
