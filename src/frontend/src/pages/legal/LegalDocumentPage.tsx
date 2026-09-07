import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Box, Container, Divider, Paper, Typography } from '@mui/material';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import GavelIcon from '@mui/icons-material/Gavel';
import LanguageSelector from '../../components/layout/LanguageSelector';
import ThemeToggle from '../../theme/ThemeToggle';
import { getLegalMeta } from '../../api/legalApi';

interface LegalSection {
  title: string;
  body: string[];
}

/**
 * Renders bare domain references in the legal text (e.g. "openai.com/policies")
 * as external links, so provider policy pointers are clickable without
 * embedding markup in the i18n bundle.
 */
const URL_PATTERN = /((?:[a-z0-9-]+\.)+[a-z]{2,}(?:\/[a-zA-Z0-9\-._~/]+)?)/g;

function linkify(text: string): (string | JSX.Element)[] {
  return text.split(URL_PATTERN).map((part, i) => {
    if (i % 2 === 1) {
      return (
        <a key={i} href={`https://${part}`} target="_blank" rel="noopener noreferrer">
          {part}
        </a>
      );
    }
    return part;
  });
}

interface LegalDocumentPageProps {
  /** i18n key root inside the `legal` namespace: 'terms' | 'privacy'. */
  documentKey: 'terms' | 'privacy';
}

/**
 * Spec 039 — shared renderer for the versioned legal documents. Content lives
 * entirely in the `legal` i18n namespace (en + pt-BR); version/effective date
 * come from the backend so the page always shows the version being stamped
 * on consent records.
 */
export default function LegalDocumentPage({ documentKey }: LegalDocumentPageProps) {
  const { t } = useTranslation('legal');
  const { data: meta } = useQuery({ queryKey: ['legal-meta'], queryFn: getLegalMeta, staleTime: Infinity });

  const sections = t(`${documentKey}.sections`, { returnObjects: true }) as LegalSection[];
  const otherKey = documentKey === 'terms' ? 'privacy' : 'terms';

  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default', py: 4 }} data-testid={`legal-${documentKey}-page`}>
      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>

      <Container maxWidth="md">
        <Link to="/" style={{ textDecoration: 'none', display: 'inline-flex', alignItems: 'center', marginBottom: 16 }}>
          <ArrowBackIcon fontSize="small" color="primary" />
          <Typography variant="body2" color="primary" sx={{ ml: 0.5 }}>Interview Me</Typography>
        </Link>

        <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.5, mb: 1 }}>
          <GavelIcon color="primary" fontSize="large" />
          <Typography variant="h3" component="h1" fontWeight={700} color="primary.main">
            {t(`${documentKey}.title`)}
          </Typography>
        </Box>

        {meta && (
          <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
            {t('common.documentVersion', { version: meta.termsVersion, date: meta.effectiveDate })}
          </Typography>
        )}

        <Paper elevation={0} sx={{ p: { xs: 2.5, md: 4 }, border: '1px solid', borderColor: 'divider' }}>
          {Array.isArray(sections) &&
            sections.map((section) => (
              <Box key={section.title} sx={{ mb: 3 }}>
                <Typography variant="h6" component="h2" fontWeight={600} gutterBottom>
                  {section.title}
                </Typography>
                {section.body.map((paragraph, idx) => (
                  <Typography key={idx} variant="body1" color="text.secondary" sx={{ mb: 1.25 }}>
                    {linkify(paragraph)}
                  </Typography>
                ))}
              </Box>
            ))}

          <Divider sx={{ my: 3 }} />

          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
            {t('common.lastNote')}
          </Typography>
          {meta && (
            <>
              {/* LGPD art. 41 — controller identification (config-driven, same source as consent stamps). */}
              <Typography variant="body2" color="text.secondary" data-testid="legal-controller-line">
                {t('common.controllerLine', { name: meta.controllerName, cnpj: meta.controllerCnpj, location: meta.controllerLocation })}
              </Typography>
              <Typography variant="body2" color="text.secondary">
                {t('common.dpoLine', { email: meta.contactEmail })}
              </Typography>
              <Typography variant="body2" color="text.secondary">
                {t('common.contactLine', { email: meta.contactEmail })}
              </Typography>
            </>
          )}

          <Box sx={{ mt: 3 }}>
            <Typography variant="subtitle2" gutterBottom>
              {t('common.relatedDocuments')}
            </Typography>
            <Box sx={{ display: 'flex', flexDirection: 'column', gap: 0.5 }}>
              <Link to={`/legal/${otherKey}`}>
                <Typography variant="body2" color="primary">
                  {t(`common.link${otherKey === 'terms' ? 'Terms' : 'Privacy'}`)}
                </Typography>
              </Link>
              <Link to="/legal/forget-me" data-testid="legal-forget-me-link">
                <Typography variant="body2" color="primary">
                  {t('common.linkForgetMe')}
                </Typography>
              </Link>
            </Box>
          </Box>
        </Paper>
      </Container>
    </Box>
  );
}
