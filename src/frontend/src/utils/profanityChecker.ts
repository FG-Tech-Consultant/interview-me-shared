/**
 * Wave 27 — frontend mirror of the backend ProfanityChecker. Lazy-loaded
 * so the word list (~5KB gzipped) doesn't bloat the initial bundle. Used
 * for inline UX feedback only — backend is authoritative.
 *
 * Note: the lists are deliberately minimal mirrors of the backend en + pt-BR
 * resource files. We don't claim parity (the backend hot-loads admin
 * whitelist overrides which we never see), so a frontend "clean" verdict
 * does NOT guarantee the backend will accept the input. The flow is:
 *   - frontend says dirty → show inline warning, save button stays enabled
 *   - frontend says clean → user clicks Save → backend either accepts or
 *     returns ProblemDetails 400 with a friendly toast.
 */

let cached: { words: Set<string> } | null = null;

async function loadWords(): Promise<Set<string>> {
  if (cached) return cached.words;
  const mod = await import('./profanity-words.json');
  const set = new Set<string>((mod.default as string[]).map((w) => w.toLowerCase()));
  cached = { words: set };
  return set;
}

const TOKEN_SPLIT = /[^\p{L}\p{N}'@$!]+|(?<=\p{Ll})(?=\p{Lu})|(?<=\p{Lu})(?=\p{Lu}\p{Ll})/gu;

function leetNormalize(token: string): string {
  return token
    .replace(/[@4]/g, 'a')
    .replace(/0/g, 'o')
    .replace(/[1!]/g, 'i')
    .replace(/3/g, 'e')
    .replace(/[5$]/g, 's')
    .replace(/7/g, 't');
}

function levenshtein1(a: string, b: string): boolean {
  if (Math.abs(a.length - b.length) > 1) return false;
  if (a === b) return true;
  // distance up to 1
  let i = 0;
  let j = 0;
  let edits = 0;
  while (i < a.length && j < b.length) {
    if (a[i] === b[j]) {
      i++;
      j++;
    } else {
      edits++;
      if (edits > 1) return false;
      if (a.length === b.length) {
        i++;
        j++;
      } else if (a.length > b.length) {
        i++;
      } else {
        j++;
      }
    }
  }
  if (i < a.length || j < b.length) edits++;
  return edits <= 1;
}

export interface ProfanityCheckResult {
  clean: boolean;
  detectedTerms: string[];
}

export async function checkProfanity(text: string | null | undefined): Promise<ProfanityCheckResult> {
  if (!text || !text.trim()) return { clean: true, detectedTerms: [] };
  const words = await loadWords();
  const tokens = new Set<string>();
  text.split(TOKEN_SPLIT).forEach((t) => t && tokens.add(t.toLowerCase()));
  text.split(/[^\p{L}\p{N}'@$!]+/u).forEach((t) => t && tokens.add(t.toLowerCase()));
  const hits = new Set<string>();
  for (const tok of tokens) {
    if (words.has(tok)) {
      hits.add(tok);
      continue;
    }
    const norm = leetNormalize(tok);
    if (norm !== tok && words.has(norm)) {
      hits.add(norm);
      continue;
    }
    if (tok.length >= 4) {
      for (const w of words) {
        if (w.length < 4) continue;
        if (Math.abs(w.length - tok.length) > 1) continue;
        if (levenshtein1(tok, w) || levenshtein1(norm, w)) {
          hits.add(w);
          break;
        }
      }
    }
  }
  return { clean: hits.size === 0, detectedTerms: [...hits] };
}
