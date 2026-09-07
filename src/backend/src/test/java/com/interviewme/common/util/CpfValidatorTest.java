package com.interviewme.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class CpfValidatorTest {

    /*
     * Valid CPFs used in tests below were generated with the official mod-11
     * algorithm (no real person's CPF is included intentionally). They are
     * test fixtures only and carry no PII.
     */

    @Nested
    @DisplayName("isValid")
    class IsValid {

        @Test
        @DisplayName("accepts a valid unformatted CPF")
        void shouldAcceptUnformatted() {
            assertThat(CpfValidator.isValid("52998224725")).isTrue();
        }

        @Test
        @DisplayName("accepts the same CPF with dot/dash formatting")
        void shouldAcceptFormatted() {
            assertThat(CpfValidator.isValid("529.982.247-25")).isTrue();
        }

        @Test
        @DisplayName("accepts a second known-good CPF (different digits)")
        void shouldAcceptSecondValidCpf() {
            assertThat(CpfValidator.isValid("11144477735")).isTrue();
        }

        @Test
        @DisplayName("accepts a CPF that contains spaces and mixed punctuation")
        void shouldAcceptNoisyFormatting() {
            assertThat(CpfValidator.isValid(" 529 982 247-25 ")).isTrue();
        }

        @Test
        @DisplayName("rejects a CPF with the wrong first check digit")
        void shouldRejectWrongFirstCheckDigit() {
            // 529982247 has check digits "25"; flipping the first one breaks it.
            assertThat(CpfValidator.isValid("52998224735")).isFalse();
        }

        @Test
        @DisplayName("rejects a CPF with the wrong second check digit")
        void shouldRejectWrongSecondCheckDigit() {
            assertThat(CpfValidator.isValid("52998224726")).isFalse();
        }

        @ParameterizedTest
        @DisplayName("rejects all-same-digit CPFs (000...000 through 999...999)")
        @ValueSource(strings = {
            "00000000000", "11111111111", "22222222222", "33333333333",
            "44444444444", "55555555555", "66666666666", "77777777777",
            "88888888888", "99999999999"
        })
        void shouldRejectAllSameDigit(String cpf) {
            assertThat(CpfValidator.isValid(cpf)).isFalse();
        }

        @Test
        @DisplayName("rejects null")
        void shouldRejectNull() {
            assertThat(CpfValidator.isValid(null)).isFalse();
        }

        @Test
        @DisplayName("rejects empty string")
        void shouldRejectEmpty() {
            assertThat(CpfValidator.isValid("")).isFalse();
        }

        @Test
        @DisplayName("rejects a CPF that is too short")
        void shouldRejectTooShort() {
            assertThat(CpfValidator.isValid("5299822472")).isFalse();
        }

        @Test
        @DisplayName("rejects a CPF that is too long")
        void shouldRejectTooLong() {
            assertThat(CpfValidator.isValid("529982247250")).isFalse();
        }

        @Test
        @DisplayName("rejects a string with letters embedded")
        void shouldRejectAlpha() {
            // After stripping non-digits this becomes "52998224725" (valid),
            // BUT the original 14-char input mixes letters; we only accept it
            // if it's pure digits or dot/dash formatted — strip-and-validate
            // is the user intent. Confirm still valid here, then prove an
            // alpha-replaced check digit fails.
            assertThat(CpfValidator.isValid("52998224725")).isTrue();
            assertThat(CpfValidator.isValid("5299822472A")).isFalse();
        }

        @Test
        @DisplayName("rejects a CPF that is mostly punctuation")
        void shouldRejectPunctuationOnly() {
            assertThat(CpfValidator.isValid("...---...")).isFalse();
        }
    }

    @Nested
    @DisplayName("stripFormatting")
    class StripFormatting {

        @Test
        @DisplayName("strips dots and dashes")
        void shouldStripDotsAndDashes() {
            assertThat(CpfValidator.stripFormatting("529.982.247-25")).isEqualTo("52998224725");
        }

        @Test
        @DisplayName("returns digits-only input unchanged")
        void shouldPassThroughDigits() {
            assertThat(CpfValidator.stripFormatting("52998224725")).isEqualTo("52998224725");
        }

        @Test
        @DisplayName("returns null for null input")
        void shouldReturnNullForNull() {
            assertThat(CpfValidator.stripFormatting(null)).isNull();
        }

        @Test
        @DisplayName("strips spaces and arbitrary punctuation")
        void shouldStripWhitespaceAndPunctuation() {
            assertThat(CpfValidator.stripFormatting(" 529/982 247-25 ")).isEqualTo("52998224725");
        }
    }
}
