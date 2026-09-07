import { useTranslation } from 'react-i18next';
import {
  Box,
  Container,
  Grid,
  Paper,
  Stack,
  Typography,
  Chip,
  Button,
} from '@mui/material';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import { MCP_TOOLS, type McpTool } from '../../constants/mcp-tools';

const RECIPIENT_EMAIL = 'tech.fernando.gomes@gmail.com';

/**
 * Builds a mailto: bridge URL targeting the maintainer with a pre-filled
 * subject + body referencing the chosen tool. Spec 032 FR-7 + brief.
 */
function buildMailto(t: ReturnType<typeof useTranslation>['t'], tool: McpTool): string {
  const subject = encodeURIComponent(
    t('tools.mailto.subject', { tool: tool.name }),
  );
  // The body template uses literal %0D%0A line breaks (already encoded), so
  // we don't double-encode it — i18n string is mailto-ready as authored.
  const body = t('tools.mailto.body', {
    tool: tool.name,
    description: tool.description,
  });
  return `mailto:${RECIPIENT_EMAIL}?subject=${subject}&body=${body}`;
}

export default function AgentsToolsList() {
  const { t } = useTranslation('agents');

  return (
    <Box
      component="section"
      data-testid="agents-tools-list"
      sx={{ py: { xs: 6, md: 10 }, bgcolor: 'background.default' }}
    >
      <Container maxWidth="lg">
        <Stack spacing={2} sx={{ mb: { xs: 4, md: 6 } }}>
          <Typography
            variant="h4"
            component="h2"
            fontWeight={700}
            data-testid="agents-tools-title"
          >
            {t('tools.title')}
          </Typography>
          <Typography variant="body1" color="text.secondary" sx={{ maxWidth: 760 }}>
            {t('tools.subtitle')}
          </Typography>
        </Stack>

        <Grid container spacing={3}>
          {MCP_TOOLS.map((tool) => (
            <Grid item xs={12} sm={6} md={4} key={tool.name}>
              <Paper
                elevation={1}
                data-testid={`agents-tool-card-${tool.name}`}
                sx={{
                  p: 3,
                  height: '100%',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 2,
                  borderRadius: 2,
                }}
              >
                <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                  {tool.implemented ? (
                    <Chip
                      size="small"
                      color="success"
                      label={t('tools.available')}
                      data-testid={`agents-tool-badge-status-${tool.name}`}
                    />
                  ) : (
                    <Chip
                      size="small"
                      color="warning"
                      variant="outlined"
                      label={t('tools.comingSoon')}
                      data-testid={`agents-tool-badge-coming-soon-${tool.name}`}
                    />
                  )}
                  <Chip
                    size="small"
                    label={t('tools.phaseLabel', { phase: tool.phase })}
                    variant="outlined"
                  />
                  {tool.billingTier === 'free' ? (
                    <Chip
                      size="small"
                      color="primary"
                      variant="outlined"
                      label={t('tools.free')}
                      data-testid={`agents-tool-badge-free-${tool.name}`}
                    />
                  ) : (
                    <Chip
                      size="small"
                      color="secondary"
                      variant="outlined"
                      label={t('tools.coinDebited', { cost: tool.coinCost })}
                      data-testid={`agents-tool-badge-coin-${tool.name}`}
                    />
                  )}
                </Stack>

                <Typography
                  variant="subtitle1"
                  component="h3"
                  fontFamily="monospace"
                  fontWeight={700}
                >
                  {tool.name}
                </Typography>

                <Typography variant="body2" color="text.secondary" sx={{ flexGrow: 1 }}>
                  {tool.description}
                </Typography>

                <Stack spacing={0.5}>
                  <Typography variant="caption" color="text.secondary">
                    <strong>{t('tools.scopeLabel')}:</strong>{' '}
                    <code>{tool.scope}</code>
                  </Typography>
                  <Typography variant="caption" color="text.secondary">
                    <strong>{t('tools.outputLabel')}:</strong>{' '}
                    <code>{tool.outputShape}</code>
                  </Typography>
                </Stack>

                <Button
                  variant="contained"
                  size="small"
                  href={buildMailto(t, tool)}
                  endIcon={<OpenInNewIcon fontSize="small" />}
                  data-testid={`agents-tool-cta-${tool.name}`}
                  sx={{ alignSelf: 'flex-start', mt: 1 }}
                >
                  {t('tools.connectCta')}
                </Button>
              </Paper>
            </Grid>
          ))}
        </Grid>
      </Container>
    </Box>
  );
}
