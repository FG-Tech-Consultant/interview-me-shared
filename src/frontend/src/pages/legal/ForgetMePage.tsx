import { useMemo, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { normalizeLocale } from '../../constants/locales';
import { Link } from 'react-router-dom';
import {
  Alert,
  Box,
  Button,
  Container,
  Dialog,
  DialogActions,
  DialogContent,
  DialogContentText,
  DialogTitle,
  List,
  ListItem,
  ListItemIcon,
  ListItemText,
  Paper,
  TextField,
  Typography,
} from '@mui/material';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DeleteForeverIcon from '@mui/icons-material/DeleteForever';
import FavoriteBorderIcon from '@mui/icons-material/FavoriteBorder';
import RemoveCircleOutlineIcon from '@mui/icons-material/RemoveCircleOutline';
import ShieldOutlinedIcon from '@mui/icons-material/ShieldOutlined';
import LanguageSelector from '../../components/layout/LanguageSelector';
import ThemeToggle from '../../theme/ThemeToggle';
import {
  clearLocalTrackingTokens,
  collectLocalTrackingTokens,
  forgetMeAnon,
  forgetMeAuthed,
  getLegalMeta,
  type ForgetMeResponse,
} from '../../api/legalApi';
import { getCurrentUser } from '../../api/auth';

/**
 * Spec 039 — /legal/forget-me (public). Right-to-deletion self-service:
 * anonymous visitors delete by the tokens their browser holds; logged-in
 * users additionally delete by their verified account e-mail (typed again
 * as a confirmation).
 */
export default function ForgetMePage() {
  const { t, i18n } = useTranslation('legal');
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [confirmEmail, setConfirmEmail] = useState('');
  const [emailError, setEmailError] = useState(false);
  // Spec 039 follow-up — optional, volunteered exit feedback
  const [contactEmail, setContactEmail] = useState('');
  const [reason, setReason] = useState('');
  const [result, setResult] = useState<ForgetMeResponse | null>(null);

  const isLoggedIn = Boolean(localStorage.getItem('token'));
  const tokens = useMemo(() => collectLocalTrackingTokens(), []);

  const { data: meta } = useQuery({ queryKey: ['legal-meta'], queryFn: getLegalMeta, staleTime: Infinity });
  const { data: currentUser } = useQuery({
    queryKey: ['forget-me-current-user'],
    queryFn: getCurrentUser,
    enabled: isLoggedIn,
    retry: false,
  });

  const mutation = useMutation({
    mutationFn: async () => {
      const feedback = { contactEmail: contactEmail.trim(), reason: reason.trim() };
      if (isLoggedIn && currentUser?.email) {
        return forgetMeAuthed(tokens, confirmEmail.trim(), normalizeLocale(i18n.language), feedback);
      }
      return forgetMeAnon(tokens, normalizeLocale(i18n.language), feedback);
    },
    onSuccess: (response) => {
      setResult(response);
      clearLocalTrackingTokens();
    },
  });

  const handleConfirmClick = () => {
    if (isLoggedIn && currentUser?.email) {
      if (confirmEmail.trim().toLowerCase() !== currentUser.email.toLowerCase()) {
        setEmailError(true);
        return;
      }
    }
    setEmailError(false);
    setConfirmOpen(true);
  };

  const executeDeletion = () => {
    setConfirmOpen(false);
    mutation.mutate();
  };

  const deletedItems = t('forgetMe.deletedItems', { returnObjects: true }) as string[];
  const keptItems = t('forgetMe.keptItems', { returnObjects: true }) as string[];
  const hasAnyTokens = tokens.sessionTokens.length + tokens.visitorTokens.length > 0;
  const canDelete = hasAnyTokens || (isLoggedIn && Boolean(currentUser?.email));

  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default', py: 4 }} data-testid="legal-forget-me-page">
      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>

      <Container maxWidth="md">
        <Link to="/legal/privacy" style={{ textDecoration: 'none', display: 'inline-flex', alignItems: 'center', marginBottom: 16 }}>
          <ArrowBackIcon fontSize="small" color="primary" />
          <Typography variant="body2" color="primary" sx={{ ml: 0.5 }}>{t('common.linkPrivacy')}</Typography>
        </Link>

        <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.5, mb: 2 }}>
          <DeleteForeverIcon color="error" fontSize="large" />
          <Typography variant="h3" component="h1" fontWeight={700} color="primary.main">
            {t('forgetMe.title')}
          </Typography>
        </Box>

        <Paper elevation={0} sx={{ p: { xs: 2.5, md: 4 }, border: '1px solid', borderColor: 'divider' }}>
          <Typography variant="body1" color="text.secondary" sx={{ mb: 3 }}>
            {t('forgetMe.intro')}
          </Typography>

          <Typography variant="h6" fontWeight={600}>{t('forgetMe.whatWillBeDeleted')}</Typography>
          <List dense>
            {deletedItems.map((item) => (
              <ListItem key={item} disableGutters>
                <ListItemIcon sx={{ minWidth: 34 }}><RemoveCircleOutlineIcon color="error" fontSize="small" /></ListItemIcon>
                <ListItemText primary={item} primaryTypographyProps={{ variant: 'body2', color: 'text.secondary' }} />
              </ListItem>
            ))}
          </List>

          <Typography variant="h6" fontWeight={600} sx={{ mt: 2 }}>{t('forgetMe.whatIsKept')}</Typography>
          <List dense>
            {keptItems.map((item) => (
              <ListItem key={item} disableGutters>
                <ListItemIcon sx={{ minWidth: 34 }}><ShieldOutlinedIcon color="disabled" fontSize="small" /></ListItemIcon>
                <ListItemText primary={item} primaryTypographyProps={{ variant: 'body2', color: 'text.secondary' }} />
              </ListItem>
            ))}
          </List>

          {result ? (
            <Alert severity="success" sx={{ mt: 3 }} data-testid="forget-me-result">
              <Typography variant="subtitle2">{t('forgetMe.resultTitle')}</Typography>
              <Typography variant="body2">
                {result.nothingToDelete
                  ? t('forgetMe.resultNothing', {
                      forEmail: isLoggedIn ? t('forgetMe.resultForEmail') : '',
                    })
                  : t('forgetMe.resultSummary', {
                      chatSessions: result.deletedChatSessions,
                      chatMessages: result.deletedChatMessages,
                      leads: result.deletedLeads,
                      visitors: result.deletedVisitors,
                      visits: result.deletedVisits,
                      consents: result.anonymizedConsents,
                    })}
              </Typography>
            </Alert>
          ) : (
            <>
              <Box sx={{ mt: 3, p: 2, bgcolor: 'action.hover', borderRadius: 1 }}>
                {isLoggedIn && currentUser?.email ? (
                  <>
                    <Typography variant="subtitle1" fontWeight={600}>{t('forgetMe.loggedSection.title')}</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
                      {t('forgetMe.loggedSection.description', { email: currentUser.email })}
                    </Typography>
                    <TextField
                      fullWidth
                      size="small"
                      label={t('forgetMe.loggedSection.confirmEmailLabel')}
                      value={confirmEmail}
                      onChange={(e) => { setConfirmEmail(e.target.value); setEmailError(false); }}
                      error={emailError}
                      helperText={emailError ? t('forgetMe.loggedSection.confirmEmailMismatch') : undefined}
                      inputProps={{ 'data-testid': 'forget-me-confirm-email' }}
                    />
                  </>
                ) : (
                  <>
                    <Typography variant="subtitle1" fontWeight={600}>{t('forgetMe.anonSection.title')}</Typography>
                    <Typography variant="body2" color="text.secondary">
                      {hasAnyTokens
                        ? t('forgetMe.anonSection.description', {
                            count: tokens.sessionTokens.length + tokens.visitorTokens.length,
                          })
                        : t('forgetMe.anonSection.noSessions')}
                    </Typography>
                  </>
                )}
              </Box>

              {/* Win-back: deleting tracking data ≠ leaving; make staying easy. */}
              <Box
                sx={{ mt: 2, p: 2, borderRadius: 1, bgcolor: 'rgba(25, 118, 210, 0.04)',
                  border: '1px solid', borderColor: 'primary.light' }}
                data-testid="forget-me-retention"
              >
                <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 0.5 }}>
                  <FavoriteBorderIcon color="primary" fontSize="small" />
                  <Typography variant="subtitle1" fontWeight={600}>{t('forgetMe.retention.title')}</Typography>
                </Box>
                <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                  {t('forgetMe.retention.body')}
                </Typography>
                <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
                  {t('forgetMe.retention.body2')}
                </Typography>
                <Button
                  variant="outlined"
                  size="small"
                  component={Link}
                  to={isLoggedIn ? '/dashboard' : '/'}
                  data-testid="forget-me-stay-cta"
                >
                  {t('forgetMe.retention.cta')}
                </Button>
              </Box>

              {/* Optional exit feedback — volunteered, goes into the deletion audit record */}
              <Box sx={{ mt: 2, display: 'flex', flexDirection: 'column', gap: 2 }}>
                <TextField
                  fullWidth
                  size="small"
                  type="email"
                  label={t('forgetMe.feedback.contactEmailLabel')}
                  helperText={t('forgetMe.feedback.contactEmailHelper')}
                  value={contactEmail}
                  onChange={(e) => setContactEmail(e.target.value)}
                  inputProps={{ 'data-testid': 'forget-me-contact-email', maxLength: 300 }}
                />
                <TextField
                  fullWidth
                  size="small"
                  multiline
                  minRows={2}
                  label={t('forgetMe.feedback.reasonLabel')}
                  helperText={t('forgetMe.feedback.reasonHelper')}
                  value={reason}
                  onChange={(e) => setReason(e.target.value)}
                  inputProps={{ 'data-testid': 'forget-me-reason', maxLength: 1000 }}
                />
              </Box>

              {mutation.isError && (
                <Alert severity="error" sx={{ mt: 2 }}>{t('forgetMe.error')}</Alert>
              )}

              <Button
                variant="contained"
                color="error"
                startIcon={<DeleteForeverIcon />}
                sx={{ mt: 3 }}
                disabled={!canDelete || mutation.isPending}
                onClick={handleConfirmClick}
                data-testid="forget-me-submit"
              >
                {mutation.isPending ? t('forgetMe.working') : t('forgetMe.confirmButton')}
              </Button>
            </>
          )}

          {meta && (
            <Typography variant="body2" color="text.secondary" sx={{ mt: 3 }}>
              {t('forgetMe.contactFallback', { email: meta.contactEmail })}
            </Typography>
          )}
        </Paper>
      </Container>

      <Dialog open={confirmOpen} onClose={() => setConfirmOpen(false)}>
        <DialogTitle>{t('forgetMe.confirmDialogTitle')}</DialogTitle>
        <DialogContent>
          <DialogContentText>{t('forgetMe.confirmDialogBody')}</DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmOpen(false)}>{t('forgetMe.confirmDialogCancel')}</Button>
          <Button color="error" variant="contained" onClick={executeDeletion} data-testid="forget-me-confirm">
            {t('forgetMe.confirmDialogConfirm')}
          </Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}
