import { useEffect, useState } from 'react';
import axios from 'axios';
import { attachUiLocale } from '../../api/uiLocale';
import { useTranslation } from 'react-i18next';
import { Paper, Stack, Button, Typography, Box } from '@mui/material';
import VideoCallIcon from '@mui/icons-material/VideoCall';
import MessageIcon from '@mui/icons-material/Message';
import BusinessIcon from '@mui/icons-material/Business';
import RecruiterContactDialog from './RecruiterContactDialog';
import type { RecruiterContactType } from '../../types/recruiterContact';

interface Props {
  candidateSlug: string;
  candidateName: string;
}

// Soft auth probe: a separate axios instance without the global 401-redirect
// interceptor, so an expired token on a public profile page does NOT bounce
// the visitor to /login. Anonymous and expired-token viewers see the page
// unchanged; only authenticated COMPANY_ADMINs get the contact card.
const softAuthClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(softAuthClient);

export default function RecruiterContactCard({ candidateSlug, candidateName }: Props) {
  const { t } = useTranslation('recruiter-contact');
  const [isCompanyAdmin, setIsCompanyAdmin] = useState(false);
  const [dialogOpen, setDialogOpen] = useState(false);
  const [initialType, setInitialType] = useState<RecruiterContactType>('MESSAGE');

  useEffect(() => {
    const token = localStorage.getItem('token');
    if (!token) return;
    let cancelled = false;
    softAuthClient
      .get<{ role: string }>('/auth/me', { headers: { Authorization: `Bearer ${token}` } })
      .then((res) => {
        if (!cancelled) setIsCompanyAdmin(res.data.role === 'COMPANY_ADMIN');
      })
      .catch(() => {
        // expired/invalid token or not authed — stay anonymous, no redirect
      });
    return () => {
      cancelled = true;
    };
  }, []);

  if (!isCompanyAdmin) return null;

  return (
    <>
      <Paper
        elevation={2}
        sx={{
          p: 3,
          mb: 3,
          borderLeft: '4px solid',
          borderLeftColor: 'secondary.main',
        }}
        data-testid="recruiter-contact-card"
      >
        <Box sx={{ display: 'flex', alignItems: 'center', mb: 1.5 }}>
          <BusinessIcon color="secondary" sx={{ mr: 1 }} />
          <Typography variant="h6" fontWeight={600}>{t('card.title')}</Typography>
        </Box>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          {t('card.subtitle', { name: candidateName })}
        </Typography>

        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
          <Button
            variant="contained"
            color="secondary"
            startIcon={<MessageIcon />}
            onClick={() => { setInitialType('MESSAGE'); setDialogOpen(true); }}
            data-testid="recruiter-contact-cta-message"
            fullWidth
          >
            {t('card.messageCta')}
          </Button>
          <Button
            variant="outlined"
            color="secondary"
            startIcon={<VideoCallIcon />}
            onClick={() => { setInitialType('CALL_INVITE'); setDialogOpen(true); }}
            data-testid="recruiter-contact-cta-call"
            fullWidth
          >
            {t('card.callCta')}
          </Button>
        </Stack>
      </Paper>

      <RecruiterContactDialog
        open={dialogOpen}
        candidateSlug={candidateSlug}
        candidateName={candidateName}
        initialType={initialType}
        onClose={() => setDialogOpen(false)}
      />
    </>
  );
}
