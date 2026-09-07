// 2026-05-06 PM feedback Issue B — minimal inline-create dialog for the
// JobPostingFormPage hiring-manager picker.
//
// Captures only `name` (required), `role` (optional), `email` (optional —
// kept on the FE for now; the backend HiringManagerCreateRequest doesn't
// include it yet, so we drop it from the payload). Photo / bio / slug /
// acceptsDirectMessages / userId default server-side. Power users keep the
// full /admin/hiring-managers/new page for those.
//
// Per im-implementer rule #4 — trim text fields before submit and surface
// `response.data.fieldErrors` as TextField error+helperText.
import React from 'react';
import {
  Alert, Button, CircularProgress, Dialog, DialogActions, DialogContent,
  DialogTitle, Stack, TextField,
} from '@mui/material';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { hiringManagerApi } from '../../api/hiringManagerApi';
import type { HiringManager } from '../../types/hiringManager';

interface QuickHiringManagerDialogProps {
  open: boolean;
  initialName?: string;
  onClose: () => void;
  onCreated: (hm: HiringManager) => void;
}

interface FieldErrors {
  name?: string;
  role?: string;
  email?: string;
}

export const QuickHiringManagerDialog: React.FC<QuickHiringManagerDialogProps> = ({
  open, initialName, onClose, onCreated,
}) => {
  const { t } = useTranslation('hiringManager');
  const [name, setName] = React.useState(initialName ?? '');
  const [role, setRole] = React.useState('');
  const [email, setEmail] = React.useState('');
  const [fieldErrors, setFieldErrors] = React.useState<FieldErrors>({});
  const [generalError, setGeneralError] = React.useState('');

  // Reset state every time the dialog opens (and prefill name from the
  // typed text in the picker, if any).
  React.useEffect(() => {
    if (open) {
      setName(initialName ?? '');
      setRole('');
      setEmail('');
      setFieldErrors({});
      setGeneralError('');
    }
  }, [open, initialName]);

  const createMutation = useMutation({
    mutationFn: hiringManagerApi.create,
    onSuccess: (hm) => {
      onCreated(hm);
      onClose();
    },
    onError: (err: any) => {
      const data = err?.response?.data;
      if (data?.fieldErrors && typeof data.fieldErrors === 'object') {
        setFieldErrors(data.fieldErrors);
      }
      const message = data?.message || data?.error || t('quickAdd.errorGeneric');
      setGeneralError(typeof message === 'string' ? message : t('quickAdd.errorGeneric'));
    },
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setFieldErrors({});
    setGeneralError('');

    const trimmedName = name.trim();
    const trimmedRole = role.trim();

    if (!trimmedName) {
      setFieldErrors({ name: t('quickAdd.validation.nameRequired') });
      return;
    }

    // Note: the existing HiringManagerCreateRequest backend DTO does not
    // include `email` yet. We collect it on the FE for forward-compat with
    // a future contact field; for now it's dropped from the payload (and
    // we don't surface a TextField error from the server for it).
    createMutation.mutate({
      name: trimmedName,
      role: trimmedRole || undefined,
    });
  };

  const isPending = createMutation.isPending;

  return (
    <Dialog
      open={open}
      onClose={isPending ? undefined : onClose}
      fullWidth
      maxWidth="sm"
      data-testid="quick-hm-dialog"
    >
      <form onSubmit={handleSubmit}>
        <DialogTitle>{t('quickAdd.dialogTitle')}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            {generalError && (
              <Alert severity="error" data-testid="quick-hm-error">{generalError}</Alert>
            )}
            <TextField
              label={t('quickAdd.fieldName')}
              value={name}
              onChange={(e) => setName(e.target.value)}
              required
              fullWidth
              autoFocus
              error={Boolean(fieldErrors.name)}
              helperText={fieldErrors.name ?? t('quickAdd.fieldNameHelper')}
              inputProps={{ 'data-testid': 'quick-hm-name' }}
            />
            <TextField
              label={t('quickAdd.fieldRole')}
              value={role}
              onChange={(e) => setRole(e.target.value)}
              fullWidth
              placeholder={t('quickAdd.fieldRolePlaceholder')}
              error={Boolean(fieldErrors.role)}
              helperText={fieldErrors.role ?? t('quickAdd.fieldRoleHelper')}
              inputProps={{ 'data-testid': 'quick-hm-role' }}
            />
            <TextField
              label={t('quickAdd.fieldEmail')}
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              type="email"
              fullWidth
              error={Boolean(fieldErrors.email)}
              helperText={fieldErrors.email ?? t('quickAdd.fieldEmailHelper')}
              inputProps={{ 'data-testid': 'quick-hm-email' }}
            />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button
            onClick={onClose}
            disabled={isPending}
            data-testid="quick-hm-cancel"
          >
            {t('quickAdd.cancel')}
          </Button>
          <Button
            type="submit"
            variant="contained"
            disabled={isPending || !name.trim()}
            startIcon={isPending ? <CircularProgress size={16} /> : null}
            data-testid="quick-hm-save"
          >
            {isPending ? t('quickAdd.saving') : t('quickAdd.save')}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  );
};

export default QuickHiringManagerDialog;
