/**
 * Wave 27 — frontend mirror of the backend AccessibilityValidator. Used to
 * give live red/green feedback on the brand-color picker before the user
 * hits Save. Backend remains authoritative — this is purely UX.
 */

const HEX_RE = /^#[0-9a-fA-F]{6}$/;

export const WCAG_AA_MIN_RATIO = 4.5;
export const WHITE_HEX = '#FFFFFF';

export function isValidHex(s: string | null | undefined): boolean {
  return typeof s === 'string' && HEX_RE.test(s);
}

function channelToLinear(c: number): number {
  return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
}

function relativeLuminance(hex: string): number {
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  return (
    0.2126 * channelToLinear(r / 255) +
    0.7152 * channelToLinear(g / 255) +
    0.0722 * channelToLinear(b / 255)
  );
}

export function contrastRatio(fg: string, bg: string): number {
  const l1 = relativeLuminance(fg);
  const l2 = relativeLuminance(bg);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return (lighter + 0.05) / (darker + 0.05);
}

export function meetsAAAgainstWhite(hex: string | null | undefined): boolean {
  if (!hex) return true;
  if (!isValidHex(hex)) return false;
  return contrastRatio(hex, WHITE_HEX) >= WCAG_AA_MIN_RATIO;
}

export function ratioAgainstWhite(hex: string): number {
  if (!isValidHex(hex)) return 0;
  return contrastRatio(hex, WHITE_HEX);
}

const BLACK_HEX = '#000000';

function hexToRgb(hex: string): { r: number; g: number; b: number } {
  return {
    r: parseInt(hex.slice(1, 3), 16),
    g: parseInt(hex.slice(3, 5), 16),
    b: parseInt(hex.slice(5, 7), 16),
  };
}

export function tintBackground(hex: string | null | undefined, alpha = 0.06): string | undefined {
  if (!isValidHex(hex)) return undefined;
  const { r, g, b } = hexToRgb(hex as string);
  return `rgba(${r}, ${g}, ${b}, ${alpha})`;
}

export function subtleAccent(hex: string | null | undefined, alpha = 0.12): string | undefined {
  return tintBackground(hex, alpha);
}

export function pickReadableTextColor(bgHex: string | null | undefined): string {
  if (!isValidHex(bgHex)) return BLACK_HEX;
  const ratioWhite = contrastRatio(WHITE_HEX, bgHex as string);
  const ratioBlack = contrastRatio(BLACK_HEX, bgHex as string);
  return ratioWhite >= ratioBlack ? WHITE_HEX : BLACK_HEX;
}
