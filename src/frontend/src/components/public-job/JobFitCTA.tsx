import { useTranslation } from 'react-i18next';
import { Box, Button, Typography, Stack } from '@mui/material';
import { useTheme, alpha } from '@mui/material/styles';
import ChatIcon from '@mui/icons-material/Chat';

interface Props {
  jobTitle: string;
  onChatOpen: () => void;
}

/**
 * Wave 30.4 — gradient + hover shadow now derive from theme.palette.primary
 * (set by BrandedThemeProvider on PublicJobPage). Falls back to MUI default
 * blue when no brand color is set.
 */
export default function JobFitCTA({ jobTitle, onChatOpen }: Props) {
  const { t } = useTranslation('public-job');
  const theme = useTheme();
  const primary = theme.palette.primary.main;
  const primaryDark = theme.palette.primary.dark;

  return (
    <Box
      sx={{
        mb: 3,
        p: { xs: 2.5, md: 3 },
        borderRadius: 3,
        background: `linear-gradient(135deg, ${primary} 0%, ${primaryDark} 50%, ${primaryDark} 100%)`,
        color: theme.palette.primary.contrastText,
        cursor: 'pointer',
        transition: 'transform 0.2s, box-shadow 0.2s',
        position: 'relative',
        zIndex: 1,
        overflow: 'hidden',
        '&:hover': {
          transform: 'translateY(-2px)',
          boxShadow: `0 8px 24px ${alpha(primary, 0.4)}`,
        },
      }}
      onClick={onChatOpen}
      data-testid="job-fit-cta-card"
    >
      <Stack
        direction={{ xs: 'column', sm: 'row' }}
        alignItems="center"
        justifyContent="space-between"
        spacing={2}
      >
        <Stack direction="row" alignItems="center" spacing={2}>
          <ChatIcon sx={{ fontSize: { xs: 36, md: 44 } }} />
          <Box>
            <Typography
              variant="h6"
              fontWeight="bold"
              sx={{ fontSize: { xs: '1rem', md: '1.25rem' } }}
            >
              {t('cta.title', { jobTitle })}
            </Typography>
            <Typography
              variant="body2"
              sx={{ opacity: 0.9, fontSize: { xs: '0.8rem', md: '0.875rem' } }}
            >
              {t('cta.subtitle')}
            </Typography>
          </Box>
        </Stack>
        <Button
          variant="contained"
          size="large"
          startIcon={<ChatIcon />}
          onClick={(e) => { e.stopPropagation(); onChatOpen(); }}
          sx={{
            bgcolor: 'background.paper',
            color: 'primary.dark',
            fontWeight: 'bold',
            px: 3,
            py: 1.2,
            borderRadius: 2,
            textTransform: 'none',
            fontSize: '0.95rem',
            whiteSpace: 'nowrap',
            '&:hover': { bgcolor: 'rgba(255,255,255,0.9)' },
          }}
          data-testid="job-fit-cta-button"
        >
          {t('cta.button')}
        </Button>
      </Stack>
    </Box>
  );
}
