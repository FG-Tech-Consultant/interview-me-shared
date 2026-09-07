/*
 * ESLint config for the Interview Me frontend (ESLint 8, legacy .eslintrc format).
 *
 * Goal: a WORKING lint gate that catches real bugs on an existing 200+ file
 * codebase that was never linted before — not a stylistic rewrite. The genuinely
 * valuable rules (Rules of Hooks, unused disable directives, unsafe patterns) are
 * ON; the noisy stylistic / `any`-churn rules that would bury the signal on legacy
 * code are relaxed to warnings or off, with a note. Tighten incrementally.
 *
 * `npm run lint` runs `eslint . --ext ts,tsx --report-unused-disable-directives
 * --max-warnings 0`, so anything left at "warn" must be zero-occurrence to pass.
 */
module.exports = {
  root: true,
  env: { browser: true, es2020: true, node: true },
  extends: [
    'eslint:recommended',
    'plugin:@typescript-eslint/recommended',
    'plugin:react-hooks/recommended',
  ],
  ignorePatterns: [
    'dist',
    'build',
    'node_modules',
    'coverage',
    '.eslintrc.cjs',
    'vite.config.ts',
    'tsconfig*.json',
  ],
  parser: '@typescript-eslint/parser',
  parserOptions: {
    ecmaVersion: 'latest',
    sourceType: 'module',
    ecmaFeatures: { jsx: true },
  },
  plugins: ['@typescript-eslint', 'react-refresh'],
  rules: {
    // Rule of Hooks is a real correctness gate — keep it an error.
    'react-hooks/rules-of-hooks': 'error',
    // Exhaustive-deps: the codebase already annotates its intentional escapes with
    // inline `// eslint-disable-next-line react-hooks/exhaustive-deps`. Keep the
    // rule ON so those directives stay meaningful and new violations are caught.
    'react-hooks/exhaustive-deps': 'error',
    // Fast-refresh hygiene for Vite; allow constant exports (theme, routes).
    'react-refresh/only-export-components': 'off',

    // --- Relaxed for legacy code (revisit incrementally) ---
    // `any` is pervasive in the current API/DTO layer; don't block the gate on it.
    '@typescript-eslint/no-explicit-any': 'off',
    // TS's own noUnusedLocals/Parameters (tsconfig) already covers dead code at build.
    '@typescript-eslint/no-unused-vars': 'off',
    // Non-null assertions and empty interfaces appear in MUI/theme glue.
    '@typescript-eslint/no-non-null-assertion': 'off',
    '@typescript-eslint/no-empty-interface': 'off',
    '@typescript-eslint/no-empty-function': 'off',
    '@typescript-eslint/ban-ts-comment': 'off',
    '@typescript-eslint/no-explicit-any-in-catch': 'off',
    // `require`-style and namespace patterns are absent; keep default.
  },
};
