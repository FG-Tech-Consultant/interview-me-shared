package com.interviewme.moderation.accessibility;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccessibilityValidatorTest {

    private final AccessibilityValidator validator = new AccessibilityValidator();

    @Test
    @DisplayName("isValidHex accepts #RRGGBB and rejects everything else")
    void isValidHex() {
        assertThat(validator.isValidHex("#1976D2")).isTrue();
        assertThat(validator.isValidHex("#000000")).isTrue();
        assertThat(validator.isValidHex("#ffffff")).isTrue();
        assertThat(validator.isValidHex("#FFF")).isFalse();   // shorthand rejected
        assertThat(validator.isValidHex("rgb(0,0,0)")).isFalse();
        assertThat(validator.isValidHex("red")).isFalse();
        assertThat(validator.isValidHex("not-a-hex")).isFalse();
        assertThat(validator.isValidHex(null)).isFalse();
        assertThat(validator.isValidHex("")).isFalse();
        assertThat(validator.isValidHex("#GGGGGG")).isFalse();
    }

    @Test
    @DisplayName("contrast ratio: black on white is 21:1")
    void blackOnWhite() {
        double ratio = validator.contrastRatio("#000000", "#FFFFFF");
        assertThat(ratio).isCloseTo(21.0, org.assertj.core.data.Offset.offset(0.1));
    }

    @Test
    @DisplayName("contrast ratio: white on white is 1:1")
    void whiteOnWhite() {
        double ratio = validator.contrastRatio("#FFFFFF", "#FFFFFF");
        assertThat(ratio).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.001));
    }

    @Test
    @DisplayName("Material Blue passes WCAG AA against white")
    void materialBluePasses() {
        assertThat(validator.meetsContrastAAAgainstWhite("#1976D2")).isTrue();
    }

    @Test
    @DisplayName("Yellow fails WCAG AA against white")
    void yellowFails() {
        assertThat(validator.meetsContrastAAAgainstWhite("#FFFF00")).isFalse();
        double ratio = validator.contrastRatioAgainstWhite("#FFFF00");
        assertThat(ratio).isLessThan(2.0);
    }

    @Test
    @DisplayName("null hex returns true (no color = no validation)")
    void nullPasses() {
        assertThat(validator.meetsContrastAAAgainstWhite(null)).isTrue();
    }

    @Test
    @DisplayName("invalid hex returns false")
    void invalidHexFails() {
        assertThat(validator.meetsContrastAAAgainstWhite("not-hex")).isFalse();
    }
}
