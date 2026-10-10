#!/usr/bin/env python3
"""Diff two scenario runs.

    compare.py <labelA> <labelB> [--max-diffs N] [--only payloads,responses,db]

Reads $PARITY_OUT/<label>/{payloads,responses,db}.jsonl (written normalised by
scenario.py) and prints a readable report. Exit status 0 only when every compared file
is identical; 1 otherwise; 2 when an input is missing.

How differences are reported
  payloads   grouped by step. Inside a step model calls are compared as a multiset
             (async calls such as RAGAS judging may interleave), and each unmatched
             call of A is paired with the most similar unmatched call of B and shown
             as a unified diff of the pretty-printed JSON.
  responses  compared step by step (status + normalised body).
  db         grouped by table, rows compared as a multiset.
"""
import argparse
import difflib
import json
import os
import sys
from collections import Counter, OrderedDict

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from parity_common import DB_VOLATILE, canonical, normalize_json, read_jsonl  # noqa: E402

OUT_ROOT = os.environ.get("PARITY_OUT", f"/tmp/claude-{os.getuid()}/ai-parity")


def pretty(o):
    return json.dumps(o, indent=1, sort_keys=True, ensure_ascii=False).splitlines()


def udiff(a, b, la, lb, context=2, max_lines=80):
    lines = list(difflib.unified_diff(pretty(a), pretty(b), la, lb, n=context, lineterm=""))
    if len(lines) > max_lines:
        lines = lines[:max_lines] + [f"... ({len(lines) - max_lines} more diff lines)"]
    return lines


def _flat(o, prefix=""):
    if isinstance(o, dict):
        for k, v in o.items():
            yield from _flat(v, f"{prefix}.{k}")
    elif isinstance(o, list):
        for i, v in enumerate(o):
            yield from _flat(v, f"{prefix}[{i}]")
    else:
        yield prefix, canonical(o)


def similarity(a, b):
    """Share of equal leaf fields (cheap, works on very large rows/payloads)."""
    fa, fb = dict(_flat(a)), dict(_flat(b))
    keys = set(fa) | set(fb)
    return sum(1 for k in keys if fa.get(k) == fb.get(k)) / (len(keys) or 1)


def multiset_diff(items_a, items_b):
    ca, cb = Counter(canonical(x) for x in items_a), Counter(canonical(x) for x in items_b)
    only_a = list((ca - cb).elements())
    only_b = list((cb - ca).elements())
    return [json.loads(x) for x in only_a], [json.loads(x) for x in only_b]


def pair_up(only_a, only_b, limit=None):
    """Greedy best-match pairing so a changed call is shown as one diff, not add+remove.
    Only the first `limit` items of A are paired (the rest would not be shown anyway)."""
    pairs, rest_b = [], list(only_b)
    for a in (only_a if limit is None else only_a[:limit]):
        if not rest_b:
            pairs.append((a, None))
            continue
        best = max(range(len(rest_b)), key=lambda i: similarity(a, rest_b[i]))
        pairs.append((a, rest_b.pop(best)))
    if limit is None or len(only_a) <= limit:
        pairs.extend((None, b) for b in rest_b)
    return pairs


def group(rows, key):
    g = OrderedDict()
    for r in rows:
        g.setdefault(r.get(key), []).append(r)
    return g


def describe(x):
    if x is None:
        return "-"
    req = x.get("request") or {}
    if x.get("kind") == "embed":
        inp = req.get("input", req.get("prompt"))
        n = len(inp) if isinstance(inp, list) else 1
        return f"embed[{n}]"
    msgs = req.get("messages") or []
    sys_len = sum(len(m.get("content") or "") for m in msgs if m.get("role") == "system")
    return f"{x.get('kind')} msgs={len(msgs)} system={sys_len}ch"


def compare_payloads(A, B, la, lb, max_diffs, out):
    ga, gb = group(A, "step"), group(B, "step")
    steps = list(OrderedDict.fromkeys(list(ga) + list(gb)))
    bad, shown = 0, 0
    for s in steps:
        a, b = ga.get(s, []), gb.get(s, [])
        only_a, only_b = multiset_diff(a, b)
        if not only_a and not only_b:
            continue
        bad += 1
        out.append(f"  step {s}: {len(a)} vs {len(b)} model calls, {len(only_a)} only in {la}, {len(only_b)} only in {lb}")
        for pa, pb in pair_up(only_a, only_b, max(0, max_diffs - shown)):
            if shown >= max_diffs:
                break
            shown += 1
            out.append(f"    - {describe(pa)}  <->  {describe(pb)}")
            out.extend("      " + l for l in udiff(pa, pb, la, lb))
    return bad, len(steps)


def compare_responses(A, B, la, lb, max_diffs, out):
    ga, gb = group(A, "step"), group(B, "step")
    steps = list(OrderedDict.fromkeys(list(ga) + list(gb)))
    bad, shown = 0, 0
    for s in steps:
        a, b = ga.get(s, []), gb.get(s, [])
        if canonical(a) == canonical(b):
            continue
        bad += 1
        sa = [x.get("status") for x in a]
        sb = [x.get("status") for x in b]
        out.append(f"  step {s}: status {sa} vs {sb}")
        if shown < max_diffs:
            shown += 1
            out.extend("      " + l for l in udiff(a, b, la, lb))
    return bad, len(steps)


def compare_db(A, B, la, lb, max_diffs, out):
    ga, gb = group(A, "table"), group(B, "table")
    tables = sorted(set(ga) | set(gb))
    bad, shown = 0, 0
    for t in tables:
        a, b = ga.get(t, []), gb.get(t, [])
        only_a, only_b = multiset_diff(a, b)
        if not only_a and not only_b:
            continue
        bad += 1
        na = sum(1 for x in a if "row" in x) or (a[0].get("count") if a else 0)
        nb = sum(1 for x in b if "row" in x) or (b[0].get("count") if b else 0)
        out.append(f"  table {t}: {na} vs {nb} rows, {len(only_a)} only in {la}, {len(only_b)} only in {lb}")
        for pa, pb in pair_up(only_a, only_b, max(0, max_diffs - shown)):
            if shown >= max_diffs:
                break
            shown += 1
            out.extend("      " + l for l in udiff(pa, pb, la, lb, max_lines=40))
    return bad, len(tables)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("a")
    ap.add_argument("b")
    ap.add_argument("--max-diffs", type=int, default=15, help="diff bodies shown per section")
    ap.add_argument("--only", default="payloads,responses,db")
    args = ap.parse_args()
    sections = [s for s in args.only.split(",") if s]
    report, total_bad = [], 0
    report.append(f"ai-parity compare: {args.a}  vs  {args.b}")
    for name, fn in (("payloads", compare_payloads), ("responses", compare_responses), ("db", compare_db)):
        if name not in sections:
            continue
        pa = os.path.join(OUT_ROOT, args.a, f"{name}.jsonl")
        pb = os.path.join(OUT_ROOT, args.b, f"{name}.jsonl")
        if not os.path.exists(pa) or not os.path.exists(pb):
            report.append(f"\n[{name}] MISSING input: {pa if not os.path.exists(pa) else pb}")
            print("\n".join(report))
            return 2
        # Normalisation is idempotent: re-applying it lets an improved normaliser act on
        # runs recorded before the improvement.
        extra = DB_VOLATILE if name == "db" else ()
        A = [normalize_json(r, extra_volatile=extra) for r in read_jsonl(pa)]
        B = [normalize_json(r, extra_volatile=extra) for r in read_jsonl(pb)]
        body = []
        bad, units = fn(A, B, args.a, args.b, args.max_diffs, body)
        unit = {"payloads": "steps", "responses": "steps", "db": "tables"}[name]
        verdict = "IDENTICAL" if bad == 0 else f"DIFFERENT in {bad}/{units} {unit}"
        report.append(f"\n[{name}] {len(A)} vs {len(B)} records — {verdict}")
        report.extend(body)
        total_bad += bad
    report.append("\nRESULT: " + ("IDENTICAL" if total_bad == 0 else f"DIFFERENT ({total_bad} differing groups)"))
    print("\n".join(report))
    return 0 if total_bad == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
