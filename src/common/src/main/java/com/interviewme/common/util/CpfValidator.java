package com.interviewme.common.util;

/**
 * Brazilian CPF (Cadastro de Pessoas Fisicas) validator.
 *
 * <p>2026-05-06 PM feedback #5 — anti-fake-account guard for candidate
 * registration. CPF is a Brazilian taxpayer identifier issued by Receita
 * Federal; the last two digits are mod-11 check digits computed from the
 * first nine. A correct checksum is not proof of legitimacy (CPFs can be
 * borrowed/leaked), but it is a cheap, well-known filter against fully
 * fabricated values typed by bots or low-effort fraud.
 *
 * <p>The validator accepts both the formatted ("123.456.789-00") and
 * unformatted ("12345678900") forms — see {@link #stripFormatting(String)}
 * for the canonical 11-digit form that should be persisted.
 *
 * <p>Reference: https://en.wikipedia.org/wiki/CPF_number (algorithm),
 * https://www.geradorcpf.com/algoritmo_do_cpf.htm (PT-BR description).
 *
 * <p>LGPD: CPF is sensitive personal data. Callers must never log raw CPF
 * values, return them on public surfaces, or include them in lead/contact
 * payloads or chat exports.
 */
public final class CpfValidator {

    private static final int CPF_DIGIT_COUNT = 11;

    private CpfValidator() {}

    /**
     * Strips all non-digit characters. Accepts {@code null} (returns
     * {@code null}). Useful for normalizing user input before persistence
     * or before passing to {@link #isValid(String)}.
     */
    public static String stripFormatting(String input) {
        if (input == null) {
            return null;
        }
        return input.replaceAll("\\D", "");
    }

    /**
     * Returns true iff the input contains exactly 11 digits (after stripping
     * formatting), is not a trivial repeated-digit sequence (000... through
     * 999... — all known invalid by Receita Federal), and the two check
     * digits match the mod-11 algorithm.
     */
    public static boolean isValid(String input) {
        String digits = stripFormatting(input);
        if (digits == null || digits.length() != CPF_DIGIT_COUNT) {
            return false;
        }
        if (isAllSameDigit(digits)) {
            return false;
        }

        int firstCheck = computeCheckDigit(digits, 9);
        if (firstCheck != Character.digit(digits.charAt(9), 10)) {
            return false;
        }

        int secondCheck = computeCheckDigit(digits, 10);
        return secondCheck == Character.digit(digits.charAt(10), 10);
    }

    /**
     * Computes the mod-11 check digit for the first {@code prefixLength}
     * digits of the CPF. The weight pattern starts at {@code prefixLength + 1}
     * and decreases by 1 for each subsequent digit (10..2 for the first
     * check digit, 11..2 for the second).
     */
    private static int computeCheckDigit(String digits, int prefixLength) {
        int sum = 0;
        int weight = prefixLength + 1;
        for (int i = 0; i < prefixLength; i++) {
            sum += Character.digit(digits.charAt(i), 10) * weight;
            weight--;
        }
        int remainder = sum % 11;
        return remainder < 2 ? 0 : 11 - remainder;
    }

    private static boolean isAllSameDigit(String digits) {
        char first = digits.charAt(0);
        for (int i = 1; i < digits.length(); i++) {
            if (digits.charAt(i) != first) {
                return false;
            }
        }
        return true;
    }

    /**
     * Formats an 11-digit CPF as "123.456.789-00". Returns the input
     * unchanged (after stripping formatting) if it does not contain
     * exactly 11 digits — partial / malformed values render as the raw
     * digits string. Returns {@code null} when input is {@code null}.
     *
     * <p>Mirrors the frontend {@code formatCpf} helper in
     * {@code frontend/src/utils/cpfValidator.ts} so display strings stay
     * identical across the BE/FE boundary. Used by ProfileResponse so
     * the candidate's own profile editor renders the canonical
     * CPF string without the FE having to re-format on every render.
     *
     * <p>LGPD: this is a display formatter only; never log the result.
     */
    public static String format(String input) {
        String digits = stripFormatting(input);
        if (digits == null) {
            return null;
        }
        if (digits.length() != CPF_DIGIT_COUNT) {
            return digits;
        }
        return digits.substring(0, 3) + "."
            + digits.substring(3, 6) + "."
            + digits.substring(6, 9) + "-"
            + digits.substring(9);
    }
}
