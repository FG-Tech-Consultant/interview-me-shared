import { useSnackbar, OptionsObject } from 'notistack';

/**
 * Wave 30.1 — typed wrapper around notistack's enqueueSnackbar.
 * Wave 33 will migrate all <Alert> banner usage to this hook; this file
 * is the foundation. CompanyProfilePage save action is the first migration.
 */
export function useToast() {
  const { enqueueSnackbar } = useSnackbar();
  return {
    success: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'success', ...opts }),
    error: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'error', autoHideDuration: 6000, ...opts }),
    warning: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'warning', ...opts }),
    info: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'info', ...opts }),
  };
}
