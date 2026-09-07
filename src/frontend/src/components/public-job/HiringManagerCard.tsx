// Wave 33 / Spec 030 — Hiring Manager card embedded on PublicJobPage.
//
// Subpath rule: read-more link uses `${import.meta.env.BASE_URL}m/...`.
// Hidden when the input prop is null (graceful degradation when the job
// has no HM linked or the linked HM was soft-deleted).
import React from 'react';
import { Avatar, Box, Button, Paper, Stack, Typography } from '@mui/material';
import { useTranslation } from 'react-i18next';
import ChevronRightIcon from '@mui/icons-material/ChevronRight';
import type { HiringManagerPreview } from '../../types/hiringManager';

interface Props {
  hm: HiringManagerPreview | null | undefined;
  companySlug: string | null | undefined;
}

const HiringManagerCard: React.FC<Props> = ({ hm, companySlug }) => {
  const { t } = useTranslation('hiringManager');
  if (!hm || !companySlug) return null;
  const base = import.meta.env.BASE_URL;
  const href = `${base}m/${encodeURIComponent(companySlug)}/${encodeURIComponent(hm.slug)}`.replace('//', '/');

  return (
    <Paper
      variant="outlined"
      sx={{ p: 2, borderRadius: 2 }}
      data-testid="job-hiring-manager-card"
    >
      <Typography variant="overline" color="text.secondary">
        {t('card.heading')}
      </Typography>
      <Stack direction="row" spacing={2} alignItems="center" sx={{ mt: 1 }}>
        <Avatar src={hm.photoUrl ?? undefined} sx={{ width: 56, height: 56 }}>
          {hm.name?.[0] ?? '?'}
        </Avatar>
        <Box sx={{ flex: 1, minWidth: 0 }}>
          <Typography variant="subtitle1" sx={{ fontWeight: 600 }}>{hm.name}</Typography>
          {hm.role && (
            <Typography variant="body2" color="text.secondary">{hm.role}</Typography>
          )}
        </Box>
      </Stack>
      <Box sx={{ mt: 1.5, textAlign: 'right' }}>
        <Button
          component="a"
          href={href}
          size="small"
          endIcon={<ChevronRightIcon />}
          data-testid="job-hiring-manager-card-cta"
        >
          {t('card.readMore')}
        </Button>
      </Box>
    </Paper>
  );
};

export default HiringManagerCard;
