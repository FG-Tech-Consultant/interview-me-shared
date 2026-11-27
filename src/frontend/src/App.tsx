import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { HelmetProvider } from 'react-helmet-async';
import { SnackbarProvider } from 'notistack';
import LoginPage from './pages/LoginPage';
import RegisterPage from './pages/RegisterPage';
import ClaimPage from './pages/ClaimPage';
import CompleteProfilePage from './pages/CompleteProfilePage';
import DashboardPage from './pages/DashboardPage';
import { ProfileEditorPage } from './pages/ProfileEditorPage';
import { SkillsPage } from './pages/SkillsPage';
import { BillingPage } from './pages/BillingPage';
import { ExportsPage } from './pages/ExportsPage';
import { LinkedInAnalyzerPage } from './pages/LinkedInAnalyzerPage';
import { LinkedInInboxPage } from './pages/LinkedInInboxPage';
import { LinkedInImportPage } from './pages/LinkedInImportPage';
import { SettingsPage } from './pages/SettingsPage';
import { VisitorsPage } from './pages/VisitorsPage';
import { AdminPage } from './pages/AdminPage';
import PublicProfilePage from './pages/PublicProfilePage';
import AboutPage from './pages/AboutPage';
import TermsPage from './pages/legal/TermsPage';
import PrivacyPage from './pages/legal/PrivacyPage';
import ForgetMePage from './pages/legal/ForgetMePage';
import LandingPage from './pages/LandingPage';
import AgentsPage from './pages/AgentsPage';
import PublicJobPage from './pages/PublicJobPage';
import LegacyJobRedirect from './pages/LegacyJobRedirect';
import PublicCompanyPage from './pages/PublicCompanyPage';
import { CompanyRegisterPage } from './pages/CompanyRegisterPage';
import { CompanyDashboardPage } from './pages/CompanyDashboardPage';
import { CompanyProfilePage } from './pages/CompanyProfilePage';
import CompanyBrandingPreviewPage from './pages/CompanyBrandingPreviewPage';
import { JobPostingListPage } from './pages/JobPostingListPage';
import { JobPostingFormPage } from './pages/JobPostingFormPage';
import { JobCreateWizard } from './pages/admin/JobCreateWizard';
import CompanyLeadsPage from './pages/CompanyLeadsPage';
import HiringManagersPage from './pages/admin/HiringManagersPage';
import HiringManagerForm from './pages/admin/HiringManagerForm';
import PublicHiringManagerPage from './pages/PublicHiringManagerPage';
import AiPromptsPage from './pages/admin/AiPromptsPage';
import IndexingPage from './pages/admin/IndexingPage';
import TelemetryPage from './pages/admin/TelemetryPage';
import AiDashboardPage from './pages/admin/AiDashboardPage';
import { NotificationsPage } from './pages/NotificationsPage';
import { ApiClientsPage } from './pages/ApiClientsPage';
import ConsentPage from './pages/oauth2/ConsentPage';
import GoogleCallbackPage from './pages/auth/GoogleCallbackPage';
import ProtectedRoute from './components/ProtectedRoute';
import RequireAdmin from './components/RequireAdmin';
import RequireCpf from './components/RequireCpf';
import AppLayout from './components/layout/AppLayout';
import ErrorBoundary from './components/common/ErrorBoundary';
import { ColorModeProvider } from './theme/ColorModeContext';
import { isAiPromptsOverrideEnabled } from './config/featureFlags';

/**
 * Wave 35 / Spec 033 — premium-feature gate for the admin-editable AI
 * prompts page. Default OFF; only renders the page when
 * `VITE_FEATURE_AI_PROMPTS_OVERRIDE=true` at build time. Off → bounce
 * to /dashboard so deep links / pasted URLs cannot reach the page even
 * for COMPANY_ADMIN users. Backend mirrors this gate at the controller
 * with a 403 response, so flipping only one side cannot leak the UI.
 */
function AiPromptsGate({ children }: { children: React.ReactNode }) {
  if (!isAiPromptsOverrideEnabled()) {
    return <Navigate to="/dashboard" replace />;
  }
  return <>{children}</>;
}

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false
    }
  }
});

function App() {
  const token = localStorage.getItem('token');

  return (
    <HelmetProvider>
    <QueryClientProvider client={queryClient}>
      <ColorModeProvider>
        <SnackbarProvider
          maxSnack={3}
          anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
          autoHideDuration={4000}
        >
        <ErrorBoundary>
        <BrowserRouter basename="/interviewme-app">
          <Routes>
            {/* Public routes (no auth) */}
            <Route path="/p/:slug" element={<PublicProfilePage />} />
            {/* Wave 30 — canonical hierarchical URL takes precedence. */}
            <Route path="/jobs/:companySlug/:jobSlug" element={<PublicJobPage />} />
            {/* Wave 30 — legacy single-segment route resolves via API + 301. */}
            <Route path="/jobs/:legacySlug" element={<LegacyJobRedirect />} />
            <Route path="/companies/:slug" element={<PublicCompanyPage />} />
            {/* Wave 33 / Spec 030 — Public hiring manager profile. */}
            <Route path="/m/:companySlug/:hmSlug" element={<PublicHiringManagerPage />} />
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />
            <Route path="/claim" element={<ClaimPage />} />
            <Route path="/about" element={<AboutPage />} />
            {/* Spec 039 — public legal pages (versioned Terms/Privacy + right-to-deletion). */}
            <Route path="/legal/terms" element={<TermsPage />} />
            <Route path="/legal/privacy" element={<PrivacyPage />} />
            <Route path="/legal/forget-me" element={<ForgetMePage />} />
            {/* Spec 032 — public devrel landing for the MCP/agent surface. */}
            <Route path="/agents" element={<AgentsPage />} />
            <Route path="/company/register" element={<CompanyRegisterPage />} />
            {/* OAuth2 PKCE consent screen — protection enforced by ConsentPage itself
                (it redirects to /login?return_to=… on missing token). */}
            <Route path="/oauth2/consent" element={<ConsentPage />} />

            {/* Wave 26 (spec 018) — Google OAuth2 sign-in bounce page.
                Reads JWT from URL fragment and routes to role dashboard. */}
            <Route path="/auth/google/callback" element={<GoogleCallbackPage />} />

            {/* Wave 30.2 — branding preview opens in a separate tab/window.
                Auth-gated but rendered without AppLayout chrome for a clean preview surface. */}
            <Route
              path="/company/branding/preview"
              element={
                <ProtectedRoute>
                  <CompanyBrandingPreviewPage />
                </ProtectedRoute>
              }
            />

            {/* 2026-05-06 PM feedback #5 (gap A) — post-signup CPF capture
                gate. Auth-required, rendered without AppLayout chrome
                (clean form like Login/Register). RequireCpf wraps it so
                a user who already has a CPF set bounces back to /dashboard
                if they navigate here directly. */}
            <Route
              path="/account/complete-profile"
              element={
                <ProtectedRoute>
                  <RequireCpf>
                    <CompleteProfilePage />
                  </RequireCpf>
                </ProtectedRoute>
              }
            />

            {/* Authenticated routes with app layout — RequireCpf gates the
                whole AppLayout block so any attempt to use the app while
                cpfRequired=true bounces to /account/complete-profile. */}
            <Route element={<ProtectedRoute><RequireCpf><AppLayout /></RequireCpf></ProtectedRoute>}>
              <Route path="/dashboard" element={<DashboardPage />} />
              <Route path="/profile" element={<ProfileEditorPage />} />
              <Route path="/skills" element={<SkillsPage />} />
              <Route path="/billing" element={<BillingPage />} />
              <Route path="/exports" element={<ExportsPage />} />
              <Route path="/linkedin-analyzer" element={<LinkedInAnalyzerPage />} />
              <Route path="/linkedin-inbox" element={<LinkedInInboxPage />} />
              <Route path="/linkedin-import" element={<LinkedInImportPage />} />
              <Route path="/visitors" element={<VisitorsPage />} />
              <Route path="/admin" element={<AdminPage />} />
              <Route path="/settings" element={<SettingsPage />} />
              <Route path="/api-clients" element={<ApiClientsPage />} />
              <Route path="/notifications" element={<NotificationsPage />} />
              <Route path="/company/dashboard" element={<CompanyDashboardPage />} />
              <Route path="/company/profile" element={<CompanyProfilePage />} />
              <Route path="/company/jobs" element={<JobPostingListPage />} />
              <Route path="/company/jobs/new" element={<JobPostingFormPage />} />
              {/* Wave 31 — explicit wizard route, distinct from /company/jobs/new
                  (which auto-routes to wizard unless VITE_WIZARD_DISABLED=true).
                  Stable URL for deep links + e2e tests. */}
              <Route path="/admin/jobs/wizard" element={<RequireAdmin><JobCreateWizard /></RequireAdmin>} />
              <Route path="/company/jobs/:id/edit" element={<JobPostingFormPage />} />
              <Route path="/company/leads" element={<CompanyLeadsPage />} />
              {/* Wave 33 / Spec 030 — Hiring Manager admin CRUD. */}
              <Route path="/admin/hiring-managers" element={<RequireAdmin><HiringManagersPage /></RequireAdmin>} />
              <Route path="/admin/hiring-managers/new" element={<RequireAdmin><HiringManagerForm /></RequireAdmin>} />
              <Route path="/admin/hiring-managers/:id/edit" element={<RequireAdmin><HiringManagerForm /></RequireAdmin>} />
              {/* Wave 35 / Spec 033 — admin-editable AI prompts.
                  Wrapped in AiPromptsGate so the route only mounts when
                  VITE_FEATURE_AI_PROMPTS_OVERRIDE=true at build time —
                  default OFF until the premium tier ships. RequireAdmin
                  remains a defense-in-depth role check. */}
              <Route
                path="/admin/ai-prompts"
                element={
                  <AiPromptsGate>
                    <RequireAdmin><AiPromptsPage /></RequireAdmin>
                  </AiPromptsGate>
                }
              />

              {/* v1.63.0 — ADMIN-only RAG indexing controls. */}
              <Route path="/admin/indexing" element={<RequireAdmin><IndexingPage /></RequireAdmin>} />
              {/* Spec 049 — LLM telemetry & cost analytics (platform ADMIN only). */}
              <Route path="/admin/telemetry" element={<RequireAdmin><TelemetryPage /></RequireAdmin>} />
              {/* Spec 057 — AI dashboard: costs, quality, security (platform ADMIN only). */}
              <Route path="/admin/ai-dashboard" element={<RequireAdmin><AiDashboardPage /></RequireAdmin>} />
            </Route>

            <Route
              path="/"
              element={token ? <Navigate to="/dashboard" replace /> : <LandingPage />}
            />
          </Routes>
        </BrowserRouter>
        </ErrorBoundary>
        </SnackbarProvider>
      </ColorModeProvider>
    </QueryClientProvider>
    </HelmetProvider>
  );
}

export default App;
