import { IconButton, Tooltip } from '@mui/material';
import LightModeIcon from '@mui/icons-material/LightMode';
import DarkModeIcon from '@mui/icons-material/DarkMode';
import SettingsBrightnessIcon from '@mui/icons-material/SettingsBrightness';
import { useTranslation } from 'react-i18next';
import { useColorMode, type ThemePreference } from './ColorModeContext';

/**
 * Theme toggle (v1.69.0) — a single icon button that CYCLES the color-mode
 * preference light → dark → system on each click (no dropdown). The icon
 * reflects the current *preference* (not the resolved surface), so `system`
 * shows a distinct "auto" glyph. Accessible: real `aria-label` that names the
 * active mode + a tooltip; keyboard-operable as a native button; selected
 * state is conveyed by the glyph, not by color alone.
 */

const ICONS: Record<ThemePreference, typeof LightModeIcon> = {
  light: LightModeIcon,
  dark: DarkModeIcon,
  system: SettingsBrightnessIcon,
};

export default function ThemeToggle() {
  const { preference, cycleMode } = useColorMode();
  const { t } = useTranslation('common');

  const Icon = ICONS[preference];
  const modeLabel = t(`theme.${preference}`);
  const label = t('theme.toggleAriaLabel', { mode: modeLabel });

  return (
    <Tooltip title={label}>
      <IconButton
        color="inherit"
        onClick={cycleMode}
        size="small"
        aria-label={label}
        data-testid="theme-toggle"
        data-theme-preference={preference}
      >
        <Icon fontSize="small" />
      </IconButton>
    </Tooltip>
  );
}
