package com.interviewme.moderation.accessibility;

import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

/**
 * WCAG 2.1 SC 1.4.3 contrast computations. Stateless; small enough that we
 * keep it as a plain @Service and do not bother with a separate interface.
 *
 * <p>References:
 * <ul>
 *   <li>https://www.w3.org/TR/WCAG21/#contrast-minimum</li>
 *   <li>https://www.w3.org/WAI/GL/wiki/Relative_luminance</li>
 * </ul>
 */
@Service
public class AccessibilityValidator {

    private static final Pattern HEX_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");
    public static final double AA_MIN_RATIO = 4.5;
    /**
     * Issue D (2026-05-06) — absolute hard floor for the brand-color contrast
     * gate. Even with the explicit "acknowledgeLowContrast" override, a ratio
     * below this is rejected because the result is genuinely unreadable
     * (yellow text on white, white-on-white, etc.). Empirically tuned: 1.5
     * sits below sage-blue/coral admin choices but above clearly-broken
     * #EEE-on-white pairs.
     */
    public static final double HARD_FLOOR_RATIO = 1.5;
    public static final String WHITE_HEX = "#FFFFFF";

    public boolean isValidHex(String s) {
        return s != null && HEX_PATTERN.matcher(s).matches();
    }

    public double contrastRatio(String hexFg, String hexBg) {
        double l1 = relativeLuminance(hexFg);
        double l2 = relativeLuminance(hexBg);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05) / (darker + 0.05);
    }

    public boolean meetsContrastAA(String hex, String backgroundHex) {
        if (hex == null) return true;
        if (!isValidHex(hex) || !isValidHex(backgroundHex)) return false;
        return contrastRatio(hex, backgroundHex) >= AA_MIN_RATIO;
    }

    /**
     * Convenience — most callers only ever check against pure white because
     * the chat widget header text is white in our design system.
     */
    public boolean meetsContrastAAAgainstWhite(String hex) {
        return meetsContrastAA(hex, WHITE_HEX);
    }

    public double contrastRatioAgainstWhite(String hex) {
        return contrastRatio(hex, WHITE_HEX);
    }

    private double relativeLuminance(String hex) {
        int r = Integer.parseInt(hex.substring(1, 3), 16);
        int g = Integer.parseInt(hex.substring(3, 5), 16);
        int b = Integer.parseInt(hex.substring(5, 7), 16);
        double rs = channelToLinear(r / 255.0);
        double gs = channelToLinear(g / 255.0);
        double bs = channelToLinear(b / 255.0);
        return 0.2126 * rs + 0.7152 * gs + 0.0722 * bs;
    }

    private double channelToLinear(double c) {
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
