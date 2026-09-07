import React, { useMemo, useState } from 'react';
import {
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
  IconButton,
  Box,
  Button,
  Stack,
  Tabs,
  Tab,
  TextField,
  Typography,
  Alert,
  Divider,
  Tooltip,
  Link,
  FormControlLabel,
  Checkbox,
} from '@mui/material';
import CloseIcon from '@mui/icons-material/Close';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import RestartAltIcon from '@mui/icons-material/RestartAlt';
import { useTranslation } from 'react-i18next';
import {
  isValidHex,
  ratioAgainstWhite,
  WCAG_AA_MIN_RATIO,
  meetsAAAgainstWhite,
} from '../../utils/wcagContrast';
import {
  BrandingSnapshot,
  CompanyMock,
  JobMock,
  ChatMock,
} from './preview/BrandingMocks';
import BrandedThemeProvider from '../../theme/BrandedThemeProvider';

interface Props {
  open: boolean;
  onClose: () => void;
  /**
   * Snapshot of the branding fields as they currently are on the parent page.
   * The dialog edits a local copy and only commits on Save.
   */
  initial: BrandingSnapshot;
  /**
   * Optional standalone preview URL (W30.2 page) — rendered as a "Open in new tab"
   * link inside the dialog so power users can still pop the preview into its own
   * window.
   */
  standalonePreviewUrl?: string;
  /**
   * Persists the dialog's local form state. Should call the existing
   * PUT /api/v1/company/profile and resolve to the updated snapshot on success.
   * The dialog awaits, then closes.
   *
   * Issue D (2026-05-06) — when the user explicitly acknowledges the low
   * contrast risk, the dialog passes {@code acknowledgeLowContrast=true} so
   * the parent forwards it on the PUT payload and the backend skips the
   * WCAG AA gate (still enforces the 1.5:1 hard floor).
   */
  onSave: (next: BrandingSnapshot, acknowledgeLowContrast: boolean) => Promise<void>;
}

/**
 * Wave 30.4 — full-screen-ish (~90vw × 90vh) Customize Branding dialog.
 * Left: branding form fields. Right: 3 tabs (company / job / chat) showing
 * the live preview that updates as the user types. Replaces the standalone
 * "Open preview in new tab" UX from Wave 30.2 (kept as a secondary link).
 */
const CustomizeBrandingDialog: React.FC<Props> = ({
  open,
  onClose,
  initial,
  standalonePreviewUrl,
  onSave,
}) => {
  const { t } = useTranslation('company');
  const [snapshot, setSnapshot] = useState<BrandingSnapshot>(initial);
  const [tab, setTab] = useState(0);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Issue D — explicit low-contrast override checkbox. Resets every reopen.
  const [acknowledgeLowContrast, setAcknowledgeLowContrast] = useState(false);
  // Fernando 2026-05-07 — "Reset to default" confirmation dialog state.
  const [resetConfirmOpen, setResetConfirmOpen] = useState(false);

  // Re-seed local state every time the dialog opens — so reopens after Cancel
  // do NOT carry stale unsaved edits.
  //
  // `initial` is intentionally omitted from the deps array. CompanyProfilePage
  // constructs `initial={{ name, brandColor, ... }}` as a NEW object literal on
  // every render. Any parent re-render while the dialog is open (e.g. a React
  // Query refetch landing after Reset-to-default) would otherwise re-fire this
  // effect mid-edit and wipe the user's customizations — we hit exactly that
  // bug after Reset → re-customize → Save: the customizations vanished and the
  // save persisted the cleared values. Only re-seed on open transitions.
  React.useEffect(() => {
    if (open) {
      setSnapshot(initial);
      setTab(0);
      setError(null);
      setAcknowledgeLowContrast(false);
      setResetConfirmOpen(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const setField = <K extends keyof BrandingSnapshot>(key: K, value: BrandingSnapshot[K]) => {
    setSnapshot((prev) => ({ ...prev, [key]: value }));
    // If the user changes the brand color, auto-uncheck the override —
    // they need to re-acknowledge for the new color.
    if (key === 'brandColor') {
      setAcknowledgeLowContrast(false);
    }
  };

  const brandColorHexValid = useMemo(() => {
    if (!snapshot.brandColor) return true; // empty is OK
    return isValidHex(snapshot.brandColor);
  }, [snapshot.brandColor]);

  const brandColorMeetsAA = useMemo(() => {
    if (!snapshot.brandColor) return true;
    if (!isValidHex(snapshot.brandColor)) return false;
    return meetsAAAgainstWhite(snapshot.brandColor);
  }, [snapshot.brandColor]);

  const brandColorRatio = useMemo(() => {
    if (!isValidHex(snapshot.brandColor)) return 0;
    return ratioAgainstWhite(snapshot.brandColor);
  }, [snapshot.brandColor]);

  // Save is allowed when: hex shape is valid, AND either AA passes, OR the
  // user explicitly acknowledged the low-contrast risk.
  const canSave =
    brandColorHexValid && (brandColorMeetsAA || acknowledgeLowContrast);

  const showOverrideCheckbox =
    Boolean(snapshot.brandColor) && brandColorHexValid && !brandColorMeetsAA;

  const handleSave = async () => {
    setSaving(true);
    setError(null);
    try {
      await onSave(snapshot, acknowledgeLowContrast);
      onClose();
    } catch (e: unknown) {
      const message =
        e instanceof Error
          ? e.message
          : t('branding.dialog.saveError', { defaultValue: 'Failed to save branding.' });
      setError(message);
    } finally {
      setSaving(false);
    }
  };

  // Fernando 2026-05-07 — Reset to default. Clears all branding fields back
  // to the platform default (empty) and persists immediately. Keeps `name`
  // intact (the company name is identity, not branding).
  const handleResetConfirm = async () => {
    setResetConfirmOpen(false);
    const cleared: BrandingSnapshot = {
      ...snapshot,
      brandColor: '',
      tagline: '',
      agentName: '',
      logoUrl: '',
      heroImageUrl: '',
      description: '',
    };
    setSnapshot(cleared);
    setAcknowledgeLowContrast(false);
    setSaving(true);
    setError(null);
    try {
      // Empty brandColor → AA gate is satisfied trivially. acknowledgeLowContrast=false.
      await onSave(cleared, false);
      onClose();
    } catch (e: unknown) {
      const message =
        e instanceof Error
          ? e.message
          : t('branding.dialog.saveError', { defaultValue: 'Failed to save branding.' });
      setError(message);
    } finally {
      setSaving(false);
    }
  };

  return (
    <Dialog
      open={open}
      onClose={onClose}
      maxWidth={false}
      PaperProps={{
        sx: {
          width: { xs: '100vw', md: '90vw' },
          height: { xs: '100vh', md: '90vh' },
          maxWidth: 1400,
        },
      }}
      data-testid="customize-branding-dialog"
    >
      <DialogTitle sx={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
        <Box>
          <Typography variant="h6" component="div">
            {t('branding.dialog.title', { defaultValue: 'Customize Branding' })}
          </Typography>
          <Typography variant="caption" color="text.secondary">
            {t('branding.dialog.subtitle', {
              defaultValue: 'Edit on the left — preview updates live on the right.',
            })}
          </Typography>
        </Box>
        <IconButton onClick={onClose} size="small" aria-label="Close">
          <CloseIcon />
        </IconButton>
      </DialogTitle>

      <DialogContent dividers sx={{ p: 0, display: 'flex', overflow: 'hidden' }}>
        {/* LEFT — form */}
        <Box
          sx={{
            width: { xs: '100%', md: '40%' },
            minWidth: { md: 360 },
            p: 3,
            overflow: 'auto',
            borderRight: { md: '1px solid' },
            borderColor: { md: 'divider' },
          }}
          data-testid="customize-branding-form"
        >
          {error && (
            <Alert severity="error" sx={{ mb: 2 }} data-testid="customize-branding-error">
              {error}
            </Alert>
          )}

          <Stack spacing={2}>
            <TextField
              fullWidth
              label={t('name.label', { defaultValue: 'Company Name' })}
              value={snapshot.name}
              onChange={(e) => setField('name', e.target.value)}
              data-testid="dialog-company-name"
            />

            <Box sx={{ display: 'flex', alignItems: 'flex-start', gap: 2 }}>
              <input
                type="color"
                value={isValidHex(snapshot.brandColor) ? snapshot.brandColor : '#1976d2'}
                onChange={(e) => setField('brandColor', e.target.value.toUpperCase())}
                style={{ width: 56, height: 56, border: 'none', cursor: 'pointer' }}
                aria-label="Brand color picker"
                data-testid="dialog-brand-color-input"
              />
              <TextField
                fullWidth
                label={t('branding.brandColor.label', { defaultValue: 'Brand Color' })}
                value={snapshot.brandColor}
                placeholder="#1976D2"
                onChange={(e) => setField('brandColor', e.target.value)}
                error={
                  Boolean(snapshot.brandColor) &&
                  (!brandColorHexValid ||
                    (!brandColorMeetsAA && !acknowledgeLowContrast))
                }
                helperText={
                  !snapshot.brandColor
                    ? t('branding.brandColor.helper', {
                        defaultValue: 'Hex color used as accent on your public pages.',
                      })
                    : !brandColorHexValid
                    ? t('branding.brandColor.helper', {
                        defaultValue: 'Hex color used as accent on your public pages.',
                      })
                    : !brandColorMeetsAA
                    ? t('branding.brandColor.contrastFail', {
                        defaultValue: `Contrast too low (${brandColorRatio.toFixed(
                          2,
                        )}:1). Pick a darker shade — chat headers use white text.`,
                        ratio: brandColorRatio.toFixed(2),
                      })
                    : `${t('branding.brandColor.contrastOk', {
                        defaultValue: 'Contrast OK',
                      })} (${brandColorRatio.toFixed(2)}:1, ≥${WCAG_AA_MIN_RATIO})`
                }
                data-testid="dialog-brand-color-hex"
              />
            </Box>

            {showOverrideCheckbox && (
              <Box sx={{ pl: 9 /* align under hex field */ }}>
                <FormControlLabel
                  control={
                    <Checkbox
                      checked={acknowledgeLowContrast}
                      onChange={(e) => setAcknowledgeLowContrast(e.target.checked)}
                      data-testid="dialog-brand-color-override-checkbox"
                    />
                  }
                  label={
                    <Box>
                      <Typography variant="body2">
                        {t('branding.brandColor.overrideCheckbox', {
                          defaultValue:
                            'I understand the contrast risk and want to save anyway',
                        })}
                      </Typography>
                      <Typography variant="caption" color="text.secondary">
                        {t('branding.brandColor.overrideHelper', {
                          defaultValue:
                            'Saving will bypass WCAG AA. Text on chat headers and chips may be hard to read.',
                        })}
                      </Typography>
                    </Box>
                  }
                />
              </Box>
            )}

            <TextField
              fullWidth
              label={t('branding.tagline.label', { defaultValue: 'Tagline' })}
              placeholder="Software engineering, delivered."
              value={snapshot.tagline}
              onChange={(e) => setField('tagline', e.target.value)}
              inputProps={{ maxLength: 80 }}
              helperText={`${snapshot.tagline.length}/80 — ${t('branding.tagline.helper', {
                defaultValue: 'A 1-line positioning statement under your name.',
              })}`}
              data-testid="dialog-tagline"
            />

            <TextField
              fullWidth
              label={t('branding.agentName.label', { defaultValue: 'Agent Name' })}
              placeholder="Sigma Concierge"
              value={snapshot.agentName}
              onChange={(e) => setField('agentName', e.target.value)}
              inputProps={{ maxLength: 30 }}
              helperText={t('branding.agentName.helper', {
                defaultValue: 'Name of your AI chat agent (letters, spaces, apostrophes, hyphens).',
              })}
              data-testid="dialog-agent-name"
            />

            <TextField
              fullWidth
              label={t('logo.label', { defaultValue: 'Logo URL' })}
              placeholder="https://…/logo.png"
              value={snapshot.logoUrl}
              onChange={(e) => setField('logoUrl', e.target.value)}
              data-testid="dialog-logo-url"
            />

            <TextField
              fullWidth
              label={t('branding.heroImage.label', { defaultValue: 'Hero Banner URL' })}
              placeholder="https://…/hero.jpg"
              value={snapshot.heroImageUrl}
              onChange={(e) => setField('heroImageUrl', e.target.value)}
              data-testid="dialog-hero-image-url"
            />

            <TextField
              fullWidth
              multiline
              rows={3}
              label={t('description.label', { defaultValue: 'Description' })}
              value={snapshot.description}
              onChange={(e) => setField('description', e.target.value)}
              data-testid="dialog-description"
            />

            {standalonePreviewUrl && (
              <>
                <Divider />
                <Tooltip
                  title={t('branding.dialog.standaloneHelp', {
                    defaultValue: 'Open the preview in its own tab — useful for projecting on a second screen.',
                  })}
                >
                  <Link
                    href={standalonePreviewUrl}
                    target="_blank"
                    rel="noopener"
                    underline="hover"
                    sx={{ display: 'inline-flex', alignItems: 'center', gap: 0.5 }}
                    data-testid="dialog-standalone-preview-link"
                  >
                    <OpenInNewIcon fontSize="small" />
                    {t('branding.dialog.standaloneLink', {
                      defaultValue: 'Open preview in a separate tab',
                    })}
                  </Link>
                </Tooltip>
              </>
            )}
          </Stack>
        </Box>

        {/* RIGHT — preview tabs */}
        <Box
          sx={{
            flex: 1,
            display: { xs: 'none', md: 'flex' },
            flexDirection: 'column',
            bgcolor: '#fafafa',
            overflow: 'hidden',
          }}
          data-testid="customize-branding-preview-pane"
        >
          <Tabs
            value={tab}
            onChange={(_, v) => setTab(v)}
            sx={{ borderBottom: 1, borderColor: 'divider', bgcolor: 'background.paper' }}
            data-testid="customize-branding-tabs"
          >
            <Tab
              label={t('branding.dialog.tabCompany', { defaultValue: 'Company' })}
              data-testid="dialog-tab-company"
            />
            <Tab
              label={t('branding.dialog.tabJob', { defaultValue: 'Job' })}
              data-testid="dialog-tab-job"
            />
            <Tab
              label={t('branding.dialog.tabChat', { defaultValue: 'Chat' })}
              data-testid="dialog-tab-chat"
            />
          </Tabs>
          <Box sx={{ flex: 1, overflow: 'auto', p: 3 }}>
            <BrandedThemeProvider brandColor={snapshot.brandColor}>
              {tab === 0 && <CompanyMock snapshot={snapshot} />}
              {tab === 1 && <JobMock snapshot={snapshot} />}
              {tab === 2 && <ChatMock snapshot={snapshot} />}
            </BrandedThemeProvider>
          </Box>
        </Box>
      </DialogContent>

      <DialogActions sx={{ px: 3, py: 1.5 }}>
        <Button onClick={onClose} disabled={saving} data-testid="dialog-cancel">
          {t('branding.dialog.cancel', { defaultValue: 'Cancel' })}
        </Button>
        <Button
          onClick={() => setResetConfirmOpen(true)}
          disabled={saving}
          color="warning"
          startIcon={<RestartAltIcon />}
          data-testid="dialog-reset-default"
        >
          {t('branding.dialog.reset', { defaultValue: 'Reset to default' })}
        </Button>
        <Button
          variant="contained"
          color="primary"
          onClick={handleSave}
          disabled={saving || !canSave}
          data-testid="dialog-save"
        >
          {saving
            ? t('branding.dialog.saving', { defaultValue: 'Saving…' })
            : t('branding.dialog.save', { defaultValue: 'Save Branding' })}
        </Button>
      </DialogActions>

      {/* Reset-to-default confirmation dialog */}
      <Dialog
        open={resetConfirmOpen}
        onClose={() => setResetConfirmOpen(false)}
        data-testid="dialog-reset-confirm-dialog"
      >
        <DialogTitle>
          {t('branding.dialog.resetConfirmTitle', {
            defaultValue: 'Reset branding to default?',
          })}
        </DialogTitle>
        <DialogContent>
          <Typography variant="body2">
            {t('branding.dialog.resetConfirmBody', {
              defaultValue:
                'Are you sure? This will clear your brand color, tagline, logo, hero image, and agent name. Public pages will go back to the default theme.',
            })}
          </Typography>
        </DialogContent>
        <DialogActions>
          <Button
            onClick={() => setResetConfirmOpen(false)}
            disabled={saving}
            data-testid="dialog-reset-cancel"
          >
            {t('branding.dialog.resetCancel', { defaultValue: 'Cancel' })}
          </Button>
          <Button
            onClick={handleResetConfirm}
            color="warning"
            variant="contained"
            disabled={saving}
            data-testid="dialog-reset-confirm"
          >
            {t('branding.dialog.resetConfirm', { defaultValue: 'Yes, reset' })}
          </Button>
        </DialogActions>
      </Dialog>
    </Dialog>
  );
};

export default CustomizeBrandingDialog;
