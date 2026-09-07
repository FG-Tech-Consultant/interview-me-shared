import { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Box, CircularProgress } from '@mui/material';
import { getCurrentUser } from '../api/auth';

interface RequireAdminProps {
  children: ReactNode;
}

/**
 * Security hotfix — defense-in-depth at the UI layer.
 *
 * Backend already enforces COMPANY_ADMIN/ADMIN at every /admin/* API endpoint
 * via @PreAuthorize + tenant-id checks, but the SPA was rendering the page
 * shell (and Page Object headers, navigation, etc.) for any logged-in user.
 * That UX leak is closed here: we resolve the current user once per session,
 * cache for 60 s, and short-circuit non-admin viewers to /dashboard before
 * the page mounts.
 *
 * Compose INSIDE <ProtectedRoute>: this gate assumes a token already exists
 * and only refines the role check.
 */
export default function RequireAdmin({ children }: RequireAdminProps) {
  const { data: user, isLoading, isError } = useQuery({
    queryKey: ['auth', 'me', 'requireAdmin'],
    queryFn: getCurrentUser,
    staleTime: 60_000,
    retry: 1,
  });

  if (isLoading) {
    return (
      <Box
        sx={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          minHeight: '50vh',
        }}
      >
        <CircularProgress />
      </Box>
    );
  }

  if (isError || !user) {
    return <Navigate to="/login" replace />;
  }

  if (user.role !== 'COMPANY_ADMIN' && user.role !== 'ADMIN') {
    return <Navigate to="/dashboard" replace />;
  }

  return <>{children}</>;
}
