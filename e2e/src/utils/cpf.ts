/**
 * CPF helpers for E2E tests.
 *
 * 2026-05-06 PM feedback #5 — backend now requires a valid CPF on
 * candidate registration with a unique-per-account constraint, so every
 * test that calls /api/auth/register must generate a fresh, valid CPF.
 *
 * The Receita Federal mod-11 algorithm is well-known and deterministic;
 * we generate the first 9 digits randomly then compute the two check
 * digits. Same algorithm as `frontend/src/utils/cpfValidator.ts` and
 * `backend/.../CpfValidator.java` — kept in sync by the unit tests
 * `CpfValidatorTest`.
 *
 * NOTE: these are TEST FIXTURES only — they look like CPFs but no real
 * person's number is intentionally produced. Same precaution as PII test
 * data anywhere: don't surface them outside the test environment.
 */

function computeCheckDigit(digits: number[], prefixLength: number): number {
  let sum = 0;
  let weight = prefixLength + 1;
  for (let i = 0; i < prefixLength; i++) {
    sum += digits[i] * weight;
    weight--;
  }
  const remainder = sum % 11;
  return remainder < 2 ? 0 : 11 - remainder;
}

export function generateValidCpf(): string {
  // Generate 9 base digits, retry if all-same (extremely rare).
  let base: number[];
  do {
    base = Array.from({ length: 9 }, () => Math.floor(Math.random() * 10));
  } while (base.every((d) => d === base[0]));

  const d10 = computeCheckDigit(base, 9);
  const full = [...base, d10];
  const d11 = computeCheckDigit(full, 10);
  return [...full, d11].join('');
}

/**
 * A canonical-but-invalid CPF (correct length, real-looking digits, but
 * the second check digit is wrong). Used to assert the backend rejects
 * fabricated CPFs.
 */
export const INVALID_CPF = '52998224726';
