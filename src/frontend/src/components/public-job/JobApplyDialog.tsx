import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Dialog, DialogTitle, DialogContent, DialogActions, Button, Stack, Typography, Box, Divider } from '@mui/material';
import LoginIcon from '@mui/icons-material/Login';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import { Link } from 'react-router-dom';
import LeaveContactDialog from './LeaveContactDialog';
import LoggedInApplyOption from './LoggedInApplyOption';

interface Props {
  open: boolean;
  jobSlug: string;
  jobTitle: string;
  onClose: () => void;
}

export default function JobApplyDialog({ open, jobSlug, jobTitle, onClose }: Props) {
  const { t } = useTranslation('public-job');
  const applyParam = `?applyTo=${encodeURIComponent(jobSlug)}`;
  const [anonymousOpen, setAnonymousOpen] = useState(false);

  function openAnonymous() {
    setAnonymousOpen(true);
  }

  function closeAnonymous() {
    setAnonymousOpen(false);
    onClose();
  }

  return (
    <>
      <Dialog open={open} onClose={onClose} maxWidth="sm" fullWidth data-testid="job-apply-dialog">
        <DialogTitle>{t('apply.dialogTitle', { jobTitle })}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
            {t('apply.dialogSubtitle')}
          </Typography>

          <Stack spacing={2}>
            {/*
              Logged-in candidate fast path. LoggedInApplyOption renders
              null for anonymous visitors and COMPANY_ADMIN — those see
              the register/login/anonymous CTAs below as before.
            */}
            <LoggedInApplyOption jobSlug={jobSlug} onApplied={() => onClose()} />

            <Box data-testid="job-apply-anon-options">
              <Divider sx={{ mb: 2 }}>
                <Typography variant="caption" color="text.secondary">
                  {t('apply.orDivider')}
                </Typography>
              </Divider>

              <Stack spacing={2}>
                <Box>
                  <Link to={`/register${applyParam}`} style={{ textDecoration: 'none' }}>
                    <Button
                      variant="contained"
                      color="primary"
                      size="large"
                      fullWidth
                      startIcon={<HowToRegIcon />}
                      data-testid="job-apply-register"
                    >
                      {t('apply.registerCta')}
                    </Button>
                  </Link>
                  <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5, ml: 1 }}>
                    {t('apply.registerHelp')}
                  </Typography>
                </Box>

                <Box>
                  <Link to={`/login${applyParam}`} style={{ textDecoration: 'none' }}>
                    <Button
                      variant="outlined"
                      color="primary"
                      size="large"
                      fullWidth
                      startIcon={<LoginIcon />}
                      data-testid="job-apply-login"
                    >
                      {t('apply.loginCta')}
                    </Button>
                  </Link>
                  <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5, ml: 1 }}>
                    {t('apply.loginHelp')}
                  </Typography>
                </Box>

                <Box>
                  <Button
                    variant="text"
                    color="primary"
                    size="large"
                    fullWidth
                    startIcon={<PersonOutlineIcon />}
                    onClick={openAnonymous}
                    data-testid="job-apply-anonymous"
                  >
                    {t('apply.anonymousCta')}
                  </Button>
                  <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5, ml: 1 }}>
                    {t('apply.anonymousHelp')}
                  </Typography>
                </Box>
              </Stack>
            </Box>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>{t('apply.cancel')}</Button>
        </DialogActions>
      </Dialog>

      <LeaveContactDialog
        open={anonymousOpen}
        jobSlug={jobSlug}
        jobTitle={jobTitle}
        chatSessionToken={null}
        latestScore={null}
        onClose={closeAnonymous}
      />
    </>
  );
}
