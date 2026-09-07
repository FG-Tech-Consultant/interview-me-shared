import { Box, Typography, LinearProgress, Chip, Stack } from '@mui/material';
import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import WarningAmberIcon from '@mui/icons-material/WarningAmber';
import { useTranslation } from 'react-i18next';
import type { JobFitScore } from '../../types/publicJob';

interface Props {
  score: JobFitScore;
}

function colorForScore(s: number): 'error' | 'warning' | 'success' {
  if (s >= 75) return 'success';
  if (s >= 50) return 'warning';
  return 'error';
}

export default function JobFitScoreBadge({ score }: Props) {
  const { t } = useTranslation('public-job');
  const color = colorForScore(score.overallScore);

  return (
    <Box
      data-testid="job-fit-score-badge"
      sx={{
        p: 2,
        bgcolor: 'background.paper',
        border: '1px solid',
        borderColor: `${color}.light`,
        borderRadius: 1,
      }}
    >
      <Stack direction="row" alignItems="center" justifyContent="space-between" sx={{ mb: 1 }}>
        <Typography variant="overline" color="text.secondary">
          {t('fitScore.label')}
        </Typography>
        <Typography variant="h6" color={`${color}.main`} fontWeight={700} data-testid="job-fit-score-value">
          {score.overallScore}%
        </Typography>
      </Stack>
      <LinearProgress
        variant="determinate"
        value={score.overallScore}
        color={color}
        sx={{ height: 8, borderRadius: 4, mb: 2 }}
      />

      {score.matchedSkills && score.matchedSkills.length > 0 && (
        <Box sx={{ mb: 1.5 }}>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'flex', alignItems: 'center', mb: 0.5 }}>
            <CheckCircleIcon fontSize="inherit" color="success" sx={{ mr: 0.5 }} />
            {t('fitScore.matched')}
          </Typography>
          <Stack direction="row" flexWrap="wrap" gap={0.5}>
            {score.matchedSkills.map((s) => (
              <Chip key={s} label={s} size="small" color="success" variant="outlined" />
            ))}
          </Stack>
        </Box>
      )}

      {score.gapSkills && score.gapSkills.length > 0 && (
        <Box sx={{ mb: 1.5 }}>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'flex', alignItems: 'center', mb: 0.5 }}>
            <WarningAmberIcon fontSize="inherit" color="warning" sx={{ mr: 0.5 }} />
            {t('fitScore.gaps')}
          </Typography>
          <Stack direction="row" flexWrap="wrap" gap={0.5}>
            {score.gapSkills.map((s) => (
              <Chip key={s} label={s} size="small" color="warning" variant="outlined" />
            ))}
          </Stack>
        </Box>
      )}

      {score.recommendation && (
        <Typography variant="body2" color="text.secondary" sx={{ fontStyle: 'italic' }}>
          {score.recommendation}
        </Typography>
      )}
    </Box>
  );
}
