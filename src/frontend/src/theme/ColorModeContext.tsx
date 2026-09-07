import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { CssBaseline, ThemeProvider, createTheme } from '@mui/material';
import { getDesignTokens, type ThemeMode } from './designTokens';

/**
 * Color-mode state (v1.69.0).
 *
 * `ThemePreference` is what the USER picked; `ThemeMode` is the EFFECTIVE
 * surface (`system` resolves to light/dark via `prefers-color-scheme`, live).
 *
 * Persistence mirrors the app convention (bare, unprefixed localStorage key,
 * like `token` / i18next's `i18nextLng`). The key + resolution logic is also
 * duplicated by the no-flash inline script in `index.html` — if you rename the
 * key here, rename it there too.
 */

export type ThemePreference = 'light' | 'dark' | 'system';

export const THEME_STORAGE_KEY = 'themeMode';

const PREFERENCE_ORDER: ThemePreference[] = ['light', 'dark', 'system'];
const DARK_QUERY = '(prefers-color-scheme: dark)';

interface ColorModeContextValue {
  /** The user's stored choice: light | dark | system. */
  preference: ThemePreference;
  /** The resolved surface actually being rendered: light | dark. */
  effectiveMode: ThemeMode;
  /** Whether the effective mode is following the OS (preference === 'system'). */
  isSystem: boolean;
  setPreference: (next: ThemePreference) => void;
  /** Cycle light → dark → system → light (drives the toggle button). */
  cycleMode: () => void;
}

const ColorModeContext = createContext<ColorModeContextValue | undefined>(undefined);

function readStoredPreference(): ThemePreference {
  try {
    const stored = localStorage.getItem(THEME_STORAGE_KEY);
    if (stored === 'light' || stored === 'dark' || stored === 'system') {
      return stored;
    }
  } catch {
    /* localStorage unavailable (private mode / SSR) — fall through to default. */
  }
  // Default to light for first-time visitors (no stored choice). The toggle
  // still offers dark + system; only the initial surface is opinionated.
  return 'light';
}

function systemPrefersDark(): boolean {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia(DARK_QUERY).matches
    : false;
}

function resolveMode(preference: ThemePreference, prefersDark: boolean): ThemeMode {
  if (preference === 'system') return prefersDark ? 'dark' : 'light';
  return preference;
}

export function ColorModeProvider({ children }: { children: ReactNode }) {
  const [preference, setPreferenceState] = useState<ThemePreference>(readStoredPreference);
  const [systemDark, setSystemDark] = useState<boolean>(systemPrefersDark);

  // Track the OS preference so `system` updates live without a reload.
  useEffect(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
    const mql = window.matchMedia(DARK_QUERY);
    const onChange = (e: MediaQueryListEvent) => setSystemDark(e.matches);
    mql.addEventListener('change', onChange);
    return () => mql.removeEventListener('change', onChange);
  }, []);

  const effectiveMode = resolveMode(preference, systemDark);

  // Keep the DOM attributes in sync so the no-flash script's initial paint
  // matches once React takes over (and so native form controls / scrollbars
  // adopt the right scheme).
  useEffect(() => {
    const root = document.documentElement;
    root.setAttribute('data-theme', effectiveMode);
    root.style.colorScheme = effectiveMode;
  }, [effectiveMode]);

  const setPreference = useCallback((next: ThemePreference) => {
    setPreferenceState(next);
    try {
      localStorage.setItem(THEME_STORAGE_KEY, next);
    } catch {
      /* best-effort persistence */
    }
  }, []);

  const cycleMode = useCallback(() => {
    setPreferenceState((current) => {
      const idx = PREFERENCE_ORDER.indexOf(current);
      const next = PREFERENCE_ORDER[(idx + 1) % PREFERENCE_ORDER.length];
      try {
        localStorage.setItem(THEME_STORAGE_KEY, next);
      } catch {
        /* best-effort persistence */
      }
      return next;
    });
  }, []);

  const theme = useMemo(() => createTheme(getDesignTokens(effectiveMode)), [effectiveMode]);

  const value = useMemo<ColorModeContextValue>(
    () => ({
      preference,
      effectiveMode,
      isSystem: preference === 'system',
      setPreference,
      cycleMode,
    }),
    [preference, effectiveMode, setPreference, cycleMode]
  );

  return (
    <ColorModeContext.Provider value={value}>
      <ThemeProvider theme={theme}>
        <CssBaseline />
        {children}
      </ThemeProvider>
    </ColorModeContext.Provider>
  );
}

export function useColorMode(): ColorModeContextValue {
  const ctx = useContext(ColorModeContext);
  if (!ctx) {
    throw new Error('useColorMode must be used within a ColorModeProvider');
  }
  return ctx;
}
