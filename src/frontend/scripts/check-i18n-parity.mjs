#!/usr/bin/env node
// Checks that every locale has the same namespaces, the same keys and the same
// {{placeholders}} per key as the reference locale (en). Exit 1 on any mismatch.
// Usage (from src/frontend): npm run i18n:check
import { readdirSync, readFileSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const localesDir = join(dirname(fileURLToPath(import.meta.url)), '..', 'src', 'locales');
const REF = 'en';
const locales = readdirSync(localesDir, { withFileTypes: true })
  .filter((d) => d.isDirectory())
  .map((d) => d.name);

function flatten(obj, prefix = '', out = new Map()) {
  for (const [k, v] of Object.entries(obj)) {
    const key = prefix ? `${prefix}.${k}` : k;
    if (v !== null && typeof v === 'object' && !Array.isArray(v)) flatten(v, key, out);
    else out.set(key, v);
  }
  return out;
}

const signature = (v) => {
  if (typeof v !== 'string') return `<${Array.isArray(v) ? `array:${v.length}` : typeof v}>`;
  return [...v.matchAll(/\{\{\s*([^},\s]+)[^}]*\}\}/g)]
    .map((m) => m[1])
    .sort()
    .join(',');
};

const load = (loc, ns) => flatten(JSON.parse(readFileSync(join(localesDir, loc, ns), 'utf8')));

const namespaces = readdirSync(join(localesDir, REF)).filter((f) => f.endsWith('.json'));
let problems = 0;
const report = (msg) => {
  problems++;
  console.log(msg);
};

for (const loc of locales.filter((l) => l !== REF)) {
  readdirSync(join(localesDir, loc))
    .filter((f) => f.endsWith('.json') && !namespaces.includes(f))
    .forEach((f) => report(`[${loc}] extra namespace ${f}`));
  let keys = 0;
  for (const ns of namespaces) {
    if (!existsSync(join(localesDir, loc, ns))) {
      report(`[${loc}] missing namespace ${ns}`);
      continue;
    }
    const ref = load(REF, ns);
    const other = load(loc, ns);
    keys += other.size;
    for (const [k, v] of ref) {
      if (!other.has(k)) report(`[${loc}] ${ns}: missing key ${k}`);
      else if (signature(v) !== signature(other.get(k)))
        report(`[${loc}] ${ns}: placeholder/type mismatch at ${k} (${REF}: ${signature(v)} | ${loc}: ${signature(other.get(k))})`);
    }
    for (const k of other.keys()) if (!ref.has(k)) report(`[${loc}] ${ns}: extra key ${k}`);
  }
  console.log(`[${loc}] ${namespaces.length} namespaces, ${keys} keys checked against ${REF}`);
}

console.log(problems === 0 ? 'i18n parity OK' : `i18n parity FAILED: ${problems} problem(s)`);
process.exit(problems === 0 ? 0 : 1);
