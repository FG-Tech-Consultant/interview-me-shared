import { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Box, CircularProgress } from '@mui/material';
import { getCurrentUser } from '../api/auth';

interface RequireCpfProps {
  children: ReactNode;
}

/**
 * 2026-05-06 PM feedback #5 (gap A) — post-signup CPF capture gate.
 *
 * <p>Compose INSIDE {@code <ProtectedRoute>}: this guard assumes the
 * user already has a token, and refines on top of it. It calls
 * {@code GET /auth/me} once per session (60s stale window) and:
 *
 * <ul>
 *   <li>While loading: shows a spinner. Avoids a redirect flash.</li>
 *   <li>On error or no user: lets {@code <ProtectedRoute>} handle it on
 *       the next navigation — we don't override its behavior here.</li>
 *   <li>If {@code cpfRequired === true} and we're not already on the
 *       capture page: bounce there.</li>
 *   <li>If {@code cpfRequired === false} and we're sitting on the
 *       capture page (e.g. user navigated back after completing it):
 *       send them to {@code /dashboard}.</li>
 * </ul>
 *
 * <p>COMPANY_ADMIN paths are not gated — the backend reports
 * {@code cpfRequired=false} for them so this guard is a no-op there.
 */
export default function RequireCpf({ children }: RequireCpfProps) {
  const location = useLocation();
  const completeProfilePath = '/account/complete-profile';

  const { data: user, isLoading, isError } = useQuery({
    queryKey: ['auth', 'me'],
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

  // On error we silently render the children — the underlying axios 401
  // interceptor (apiClient) already redirects to /login when the token
  // is invalid, so we don't need to double-handle it here.
  if (isError || !user) {
    return <>{children}</>;
  }

  const onCapturePage = location.pathname === completeProfilePath;

  if (user.cpfRequired && !onCapturePage) {
    return <Navigate to={completeProfilePath} replace />;
  }

  if (!user.cpfRequired && onCapturePage) {
    return <Navigate to="/dashboard" replace />;
  }

  return <>{children}</>;
}
