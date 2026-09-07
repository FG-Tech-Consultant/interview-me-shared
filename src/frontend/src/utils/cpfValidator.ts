/**
 * Brazilian CPF (Cadastro de Pessoas Fisicas) checksum validator.
 *
 * 2026-05-06 PM feedback #5 — anti-fake-account guard for candidate
 * registration. Mirrors the backend `CpfValidator` (Java) so the user gets
 * inline feedback as they type, before the form hits the server.
 *
 * Accepts both formatted ("123.456.789-00") and unformatted ("12345678900")
 * input; the form strips formatting on submit and the backend re-strips
 * defensively before persistence.
 *
 * LGPD: never log raw CPF values. Console.error / analytics events that
 * mention the field MUST refer to it by name only ("cpf"), not by value.
 */

const CPF_DIGIT_COUNT = 11;

export function stripCpfFormatting(input: string | null | undefined): string {
  if (input == null) return '';
  return input.replace(/\D/g, '');
}

export function isValidCpf(input: string | null | undefined): boolean {
  const digits = stripCpfFormatting(input);
  if (digits.length !== CPF_DIGIT_COUNT) return false;

  // Reject all-same-digit sequences (000.000.000-00 .. 999.999.999-99 — all
  // known-invalid by Receita Federal even though their checksum technically
  // computes correctly).
  if (/^(\d)\1+$/.test(digits)) return false;

  const firstCheck = computeCheckDigit(digits, 9);
  if (firstCheck !== Number(digits[9])) return false;

  const secondCheck = computeCheckDigit(digits, 10);
  return secondCheck === Number(digits[10]);
}

function computeCheckDigit(digits: string, prefixLength: number): number {
  let sum = 0;
  let weight = prefixLength + 1;
  for (let i = 0; i < prefixLength; i++) {
    sum += Number(digits[i]) * weight;
    weight--;
  }
  const remainder = sum % 11;
  return remainder < 2 ? 0 : 11 - remainder;
}

/**
 * Formats an 11-digit CPF as "123.456.789-00". Returns the input unchanged
 * if it isn't exactly 11 digits, so partial-typing states render naturally.
 */
export function formatCpf(input: string | null | undefined): string {
  const digits = stripCpfFormatting(input);
  if (digits.length !== CPF_DIGIT_COUNT) return digits;
  return `${digits.slice(0, 3)}.${digits.slice(3, 6)}.${digits.slice(6, 9)}-${digits.slice(9)}`;
}
