import { useLocation, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import {
  Drawer,
  List,
  ListItemButton,
  ListItemIcon,
  ListItemText,
  IconButton,
  Box,
  useTheme,
  useMediaQuery,
} from '@mui/material';
import DashboardIcon from '@mui/icons-material/Dashboard';
import PersonIcon from '@mui/icons-material/Person';
import PsychologyIcon from '@mui/icons-material/Psychology';
import DescriptionIcon from '@mui/icons-material/Description';
import AssessmentIcon from '@mui/icons-material/Assessment';
import AccountBalanceWalletIcon from '@mui/icons-material/AccountBalanceWallet';
import InboxIcon from '@mui/icons-material/Inbox';
import FileUploadIcon from '@mui/icons-material/FileUpload';
import PeopleIcon from '@mui/icons-material/People';
import AdminPanelSettingsIcon from '@mui/icons-material/AdminPanelSettings';
import ManageSearchIcon from '@mui/icons-material/ManageSearch';
import InsightsIcon from '@mui/icons-material/Insights';
import BadgeIcon from '@mui/icons-material/Badge';
import PsychologyAltIcon from '@mui/icons-material/PsychologyAlt';
import SettingsIcon from '@mui/icons-material/Settings';
import VpnKeyIcon from '@mui/icons-material/VpnKey';
import BusinessIcon from '@mui/icons-material/Business';
import WorkOutlineIcon from '@mui/icons-material/WorkOutline';
import GroupIcon from '@mui/icons-material/Group';
import ChevronLeftIcon from '@mui/icons-material/ChevronLeft';
import ChevronRightIcon from '@mui/icons-material/ChevronRight';
import AppVersion from '../common/AppVersion';
import { getCurrentUser } from '../../api/auth';
import { isAiPromptsOverrideEnabled } from '../../config/featureFlags';

const DRAWER_WIDTH_OPEN = 240;
const DRAWER_WIDTH_COLLAPSED = 72;

/**
 * NavItem.requireRole — defense-in-depth for the sidebar.
 *
 * Backend already enforces every protected endpoint with @PreAuthorize +
 * tenant-id checks, and the SPA refines /admin/* via RequireAdmin. The
 * sidebar itself, however, was rendering admin-only links (AI Prompts,
 * Hiring Managers) for any authenticated user inside a company tenant
 * — those who clicked were redirected to /dashboard, which leaked the
 * existence of admin features and confused non-admin viewers.
 *
 * Tag each item with the minimum role needed to USE it. Items without a
 * requireRole are visible to every authenticated user. The filter is
 * applied at render time and FAILS CLOSED: while currentUser is still
 * loading, every requireRole-tagged item is hidden.
 */
type RequiredRole = 'COMPANY_ADMIN' | 'ADMIN';

interface NavItem {
  labelKey: string;
  path: string;
  icon: React.ReactNode;
  requireRole?: RequiredRole;
}

const baseNavItems: NavItem[] = [
  { labelKey: 'nav.dashboard', path: '/dashboard', icon: <DashboardIcon /> },
  { labelKey: 'nav.profile', path: '/profile', icon: <PersonIcon /> },
  { labelKey: 'nav.skills', path: '/skills', icon: <PsychologyIcon /> },
  { labelKey: 'nav.exports', path: '/exports', icon: <DescriptionIcon /> },
  { labelKey: 'nav.linkedinAnalyzer', path: '/linkedin-analyzer', icon: <AssessmentIcon /> },
  { labelKey: 'nav.linkedinInbox', path: '/linkedin-inbox', icon: <InboxIcon /> },
  { labelKey: 'nav.linkedinImport', path: '/linkedin-import', icon: <FileUploadIcon /> },
  { labelKey: 'nav.visitors', path: '/visitors', icon: <PeopleIcon /> },
  { labelKey: 'nav.billing', path: '/billing', icon: <AccountBalanceWalletIcon /> },
  { labelKey: 'nav.apiClients', path: '/api-clients', icon: <VpnKeyIcon /> },
  { labelKey: 'nav.settings', path: '/settings', icon: <SettingsIcon /> },
];

const adminNavItem: NavItem = { labelKey: 'nav.admin', path: '/admin', icon: <AdminPanelSettingsIcon /> };

// v1.63.0 — RAG indexing controls. Platform-ADMIN only (global reindex
// crosses tenants); the route is RequireAdmin-gated and the API is ADMIN-only.
const indexingNavItem: NavItem = { labelKey: 'nav.indexing', path: '/admin/indexing', icon: <ManageSearchIcon />, requireRole: 'ADMIN' };

// Spec 049 — LLM telemetry & cost analytics. Platform-ADMIN only: the dashboard
// can roll up across tenants and exposes cost estimates.
const telemetryNavItem: NavItem = { labelKey: 'nav.telemetry', path: '/admin/telemetry', icon: <InsightsIcon />, requireRole: 'ADMIN' };
// Spec 057 — AI dashboard (costs, quality, security).
const aiDashboardNavItem: NavItem = { labelKey: 'nav.aiDashboard', path: '/admin/ai-dashboard', icon: <InsightsIcon />, requireRole: 'ADMIN' };

/**
 * Company-side nav. Items tagged requireRole='COMPANY_ADMIN' map to
 * routes guarded by RequireAdmin or backed by COMPANY_ADMIN-only API
 * controllers. Untagged items (Dashboard, Notifications, Settings) are
 * safe for any authenticated user inside a company tenant.
 */
const companyNavItems: NavItem[] = [
  { labelKey: 'nav.companyDashboard', path: '/company/dashboard', icon: <DashboardIcon /> },
  { labelKey: 'nav.companyLeads', path: '/company/leads', icon: <GroupIcon />, requireRole: 'COMPANY_ADMIN' },
  { labelKey: 'nav.companyJobs', path: '/company/jobs', icon: <WorkOutlineIcon />, requireRole: 'COMPANY_ADMIN' },
  { labelKey: 'nav.hiringManagers', path: '/admin/hiring-managers', icon: <BadgeIcon />, requireRole: 'COMPANY_ADMIN' },
  // Wave 35 / Spec 033 — AI prompts override is gated by BOTH role
  // (COMPANY_ADMIN) AND feature flag (`VITE_FEATURE_AI_PROMPTS_OVERRIDE`).
  // Default OFF in DEV + PROD until premium tier ships. The route + backend
  // also have guards — sidebar visibility is the additional UX layer.
  { labelKey: 'nav.aiPrompts', path: '/admin/ai-prompts', icon: <PsychologyAltIcon />, requireRole: 'COMPANY_ADMIN' },
  { labelKey: 'nav.companyProfile', path: '/company/profile', icon: <BusinessIcon />, requireRole: 'COMPANY_ADMIN' },
  { labelKey: 'nav.apiClients', path: '/api-clients', icon: <VpnKeyIcon />, requireRole: 'COMPANY_ADMIN' },
  { labelKey: 'nav.notifications', path: '/notifications', icon: <InboxIcon /> },
  { labelKey: 'nav.settings', path: '/settings', icon: <SettingsIcon /> },
];

/**
 * Resolve whether the current user satisfies the item's required role.
 * Platform ADMIN implicitly satisfies COMPANY_ADMIN-tagged items.
 *
 * IMPORTANT: when `currentRole` is undefined (auth probe still in
 * flight or failed), every requireRole-tagged item is hidden. Untagged
 * items remain visible.
 */
function canSeeNavItem(item: NavItem, currentRole: string | undefined): boolean {
  if (!item.requireRole) return true;
  if (!currentRole) return false; // fail closed while loading
  if (item.requireRole === 'ADMIN') return currentRole === 'ADMIN';
  // requireRole === 'COMPANY_ADMIN' — both COMPANY_ADMIN and platform
  // ADMIN satisfy it.
  return currentRole === 'COMPANY_ADMIN' || currentRole === 'ADMIN';
}

interface SidebarProps {
  open: boolean;
  onToggle: () => void;
  mobileOpen: boolean;
  onMobileClose: () => void;
}

export default function Sidebar({ open, onToggle, mobileOpen, onMobileClose }: SidebarProps) {
  const location = useLocation();
  const navigate = useNavigate();
  const theme = useTheme();
  const isMobile = useMediaQuery(theme.breakpoints.down('md'));
  const { t } = useTranslation('common');

  const { data: currentUser } = useQuery({
    queryKey: ['currentUser'],
    queryFn: getCurrentUser,
    staleTime: 5 * 60 * 1000,
  });

  const sourceItems =
    currentUser?.role === 'COMPANY_ADMIN'
      ? companyNavItems
      : currentUser?.role === 'ADMIN'
        ? [...baseNavItems, adminNavItem, indexingNavItem, telemetryNavItem, aiDashboardNavItem]
        : baseNavItems;

  // Fail-closed role filter — hides admin-tagged items while the role
  // probe is still in flight (prevents the brief "AI Prompts flash" for
  // non-admin viewers on slow networks).
  const roleFiltered = sourceItems.filter((item) => canSeeNavItem(item, currentUser?.role));

  // Feature-flag filter: hide nav.aiPrompts entirely when the override
  // feature is disabled. This composes additively with any role-based
  // filter (sidebar role-filter branch in flight) — both gates must
  // pass for the entry to render.
  const aiPromptsEnabled = isAiPromptsOverrideEnabled();
  const navItems = roleFiltered.filter((item) => {
    if (item.labelKey === 'nav.aiPrompts' && !aiPromptsEnabled) {
      return false;
    }
    return true;
  });

  const drawerWidth = open ? DRAWER_WIDTH_OPEN : DRAWER_WIDTH_COLLAPSED;

  const handleNavClick = (path: string) => {
    navigate(path);
    if (isMobile) {
      onMobileClose();
    }
  };

  const drawerContent = (
    <Box sx={{ display: 'flex', flexDirection: 'column', height: '100%' }}>
      <Box sx={{ flexGrow: 1, pt: 8 }}>
        <List>
          {navItems.map((item) => (
            <ListItemButton
              key={item.path}
              selected={location.pathname === item.path}
              onClick={() => handleNavClick(item.path)}
              sx={{
                minHeight: 48,
                justifyContent: open || isMobile ? 'initial' : 'center',
                px: 2.5,
              }}
            >
              <ListItemIcon
                sx={{
                  minWidth: 0,
                  mr: open || isMobile ? 2 : 'auto',
                  justifyContent: 'center',
                }}
              >
                {item.icon}
              </ListItemIcon>
              {(open || isMobile) && <ListItemText primary={t(item.labelKey)} />}
            </ListItemButton>
          ))}
        </List>
      </Box>
      {(open || isMobile) && (
        <Box sx={{ px: 2, pb: 1 }}>
          <AppVersion />
        </Box>
      )}
      {!isMobile && (
        <Box sx={{ p: 1, display: 'flex', justifyContent: 'center' }}>
          <IconButton onClick={onToggle}>
            {open ? <ChevronLeftIcon /> : <ChevronRightIcon />}
          </IconButton>
        </Box>
      )}
    </Box>
  );

  if (isMobile) {
    return (
      <Drawer
        variant="temporary"
        open={mobileOpen}
        onClose={onMobileClose}
        ModalProps={{ keepMounted: true }}
        sx={{
          '& .MuiDrawer-paper': {
            width: DRAWER_WIDTH_OPEN,
            boxSizing: 'border-box',
          },
        }}
      >
        {drawerContent}
      </Drawer>
    );
  }

  return (
    <Drawer
      variant="permanent"
      sx={{
        width: drawerWidth,
        flexShrink: 0,
        '& .MuiDrawer-paper': {
          width: drawerWidth,
          boxSizing: 'border-box',
          transition: theme.transitions.create('width', {
            easing: theme.transitions.easing.sharp,
            duration: theme.transitions.duration.enteringScreen,
          }),
          overflowX: 'hidden',
        },
      }}
    >
      {drawerContent}
    </Drawer>
  );
}

export { DRAWER_WIDTH_OPEN, DRAWER_WIDTH_COLLAPSED };
