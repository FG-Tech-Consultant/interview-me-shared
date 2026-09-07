import type { ThemeOptions } from '@mui/material/styles';

/**
 * Theme-aware design tokens (v1.69.0).
 *
 * The MUI `palette` IS the semantic-token layer for this app: components read
 * `theme.palette.{background,text,primary,divider,action,...}` — never raw hex.
 * We expose a single factory that returns the palette for a given effective
 * mode so the light/dark surfaces stay defined in ONE place.
 *
 * Brand identity is preserved: the brand blue (`#1976d2`) and accent
 * (`#dc004e`) are kept in BOTH modes so the product feels like the same
 * product in dark mode — only the neutral surfaces/text flip. Per-tenant
 * branding (`BrandedThemeProvider`) still overrides `primary` on top of this
 * and inherits whatever `mode` is active here.
 */

export type ThemeMode = 'light' | 'dark';

/** Brand accents — identical in both modes to keep the identity recognizable. */
const BRAND_PRIMARY = '#1976d2';
const BRAND_SECONDARY = '#dc004e';

/**
 * Layered dark surfaces (not pure black): `default` is the page canvas,
 * `paper` sits one elevation above (cards, menus, dialogs, the AppBar).
 * These two constants are mirrored by the no-flash inline script in
 * `index.html` — keep them in sync if you change them.
 */
export const DARK_BACKGROUND_DEFAULT = '#121212';
export const DARK_BACKGROUND_PAPER = '#1e1e1e';
// The app's established light canvas is a soft grey (#f5f5f5) with white
// (`paper`) cards on top — 8 full-page containers hardcoded it. Making it the
// global default keeps light mode pixel-identical while the canvas flips to
// #121212 in dark. Mirrored by the no-flash script in index.html.
export const LIGHT_BACKGROUND_DEFAULT = '#f5f5f5';

export function getDesignTokens(mode: ThemeMode): ThemeOptions {
  const isDark = mode === 'dark';

  return {
    palette: {
      mode,
      primary: { main: BRAND_PRIMARY },
      secondary: { main: BRAND_SECONDARY },
      ...(isDark
        ? {
            background: {
              default: DARK_BACKGROUND_DEFAULT,
              paper: DARK_BACKGROUND_PAPER,
            },
          }
        : {
            background: {
              default: LIGHT_BACKGROUND_DEFAULT,
              paper: '#ffffff',
            },
          }),
    },
    components: {
      // Cards/menus/dialogs read `background.paper`; in dark mode MUI adds an
      // elevation overlay on top which can wash surfaces out — pin the overlay
      // to our layered paper so elevation stays subtle and consistent.
      MuiPaper: {
        styleOverrides: {
          root: isDark ? { backgroundImage: 'none' } : undefined,
        },
      },
    },
  };
}
