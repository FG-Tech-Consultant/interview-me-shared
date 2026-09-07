import { Component, type ErrorInfo, type ReactNode } from 'react';
import { Box, Button, Paper, Typography } from '@mui/material';
import RefreshIcon from '@mui/icons-material/Refresh';
import ErrorOutlineIcon from '@mui/icons-material/ErrorOutline';
import { useTranslation } from 'react-i18next';

/**
 * Friendly MUI-styled fallback rendered when a render-phase error is caught.
 * Functional component so it can use the i18n hook (the boundary itself must
 * be a class component — React only supports componentDidCatch on classes).
 */
function ErrorBoundaryFallback({ onReload }: { onReload: () => void }) {
  const { t } = useTranslation('errors');
  return (
    <Box
      sx={{
        display: 'flex',
        justifyContent: 'center',
        alignItems: 'center',
        minHeight: '50vh',
        p: 3,
      }}
      data-testid="error-boundary-fallback"
    >
      <Paper
        elevation={2}
        sx={{ p: 4, maxWidth: 480, textAlign: 'center', borderRadius: 2 }}
      >
        <ErrorOutlineIcon color="warning" sx={{ fontSize: 48, mb: 1 }} />
        <Typography variant="h6" gutterBottom>
          {t('boundary.title')}
        </Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
          {t('boundary.message')}
        </Typography>
        <Button
          variant="contained"
          startIcon={<RefreshIcon />}
          onClick={onReload}
        >
          {t('boundary.reload')}
        </Button>
      </Paper>
    </Box>
  );
}

interface ErrorBoundaryProps {
  children: ReactNode;
  /**
   * Optional fallback override. When omitted, the default friendly
   * MUI fallback with a reload action is rendered.
   */
  fallback?: ReactNode;
}

interface ErrorBoundaryState {
  hasError: boolean;
}

/**
 * Reusable error boundary. Mounted globally (App.tsx, inside the theme +
 * QueryClient providers) and at route level (AppLayout, around the Outlet)
 * so a crash in a single page never blanks the whole shell.
 */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  constructor(props: ErrorBoundaryProps) {
    super(props);
    this.state = { hasError: false };
  }

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true };
  }

  componentDidCatch(error: Error, errorInfo: ErrorInfo) {
    console.error('[ErrorBoundary] Uncaught render error:', error, errorInfo.componentStack);
  }

  handleReload = () => {
    window.location.reload();
  };

  render() {
    if (this.state.hasError) {
      if (this.props.fallback !== undefined) {
        return this.props.fallback;
      }
      return <ErrorBoundaryFallback onReload={this.handleReload} />;
    }
    return this.props.children;
  }
}

export default ErrorBoundary;
