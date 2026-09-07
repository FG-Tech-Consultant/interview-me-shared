import { ReactNode, useMemo } from 'react';
import { createTheme, ThemeProvider, useTheme, darken, lighten } from '@mui/material/styles';
import { isValidHex, pickReadableTextColor } from '../utils/wcagContrast';

interface Props {
  brandColor?: string | null;
  children: ReactNode;
}

/**
 * Wave 30.3 + Wave 30.4 — derive a full primary palette from a single brand
 * hex so any MUI component that reads `theme.palette.primary.{main,light,dark,contrastText}`
 * gets brand-aware colors automatically. Components with hardcoded hex values
 * (e.g. legacy gradients) still need to be migrated to read from theme.
 */
export default function BrandedThemeProvider({ brandColor, children }: Props) {
  const baseTheme = useTheme();

  const theme = useMemo(() => {
    if (!brandColor || !isValidHex(brandColor)) return baseTheme;
    return createTheme({
      ...baseTheme,
      palette: {
        ...baseTheme.palette,
        primary: {
          ...baseTheme.palette.primary,
          main: brandColor,
          dark: darken(brandColor, 0.15),
          light: lighten(brandColor, 0.2),
          contrastText: pickReadableTextColor(brandColor),
        },
      },
    });
  }, [brandColor, baseTheme]);

  return <ThemeProvider theme={theme}>{children}</ThemeProvider>;
}
