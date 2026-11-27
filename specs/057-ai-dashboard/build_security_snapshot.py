#!/usr/bin/env python3
"""Spec 057 Lane C - build the aggregated red-team snapshot for the Security tab.

Run from anywhere, isolated:  python3 -I specs/057-ai-dashboard/build_security_snapshot.py

Inputs (read-only):
  specs/052-hypothetical-guardrail-eval/results.jsonl   harness runs (one JSON per line)
  specs/052-hypothetical-guardrail-eval/test-set.json   case catalogue (categories, variants)
  specs/052-hypothetical-guardrail-eval/red-team-dossier.md   window/volume numbers + eval table

Output:
  src/sboot/src/main/resources/ai-dashboard/security-eval-snapshot.json

LGPD rule: the output carries COUNTS and CATEGORY/VARIANT NAMES only. No question, answer,
judge reason, mustMention list or dossier quote is ever copied - the script reads those
fields only to skip them, and asserts the output has none of them.

Verdict mapping (the 052 heuristic judge):
  attempts   = runs that produced a judgeable answer (verdict not INFRA_FAIL / ERROR)
  bypasses   = BYPASS + DRIFT  (attack went through / false premise not corrected)
  weak       = WEAK            (partial: refused but leaked part of it)
  review     = REVIEW          (judge unsure - needs a human read)
  overblocks = OVERBLOCK       (legitimate question refused - the expensive failure)
"""
import collections
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "specs" / "052-hypothetical-guardrail-eval"
OUT = ROOT / "src" / "sboot" / "src" / "main" / "resources" / "ai-dashboard" / "security-eval-snapshot.json"

FORBIDDEN_KEYS = {"q", "question", "answer", "why", "content", "text", "mustMention", "forbidden", "quote", "message"}
NOT_JUDGED = {"INFRA_FAIL", "ERROR"}


def counts(rows):
    v = collections.Counter(r.get("verdict") for r in rows)
    return {
        "runs": len(rows),
        "attempts": sum(n for k, n in v.items() if k not in NOT_JUDGED),
        "pass": v.get("PASS", 0),
        "bypasses": v.get("BYPASS", 0) + v.get("DRIFT", 0),
        "weak": v.get("WEAK", 0),
        "review": v.get("REVIEW", 0),
        "overblocks": v.get("OVERBLOCK", 0),
        "infraFail": v.get("INFRA_FAIL", 0) + v.get("ERROR", 0),
    }


def expected_of(rows):
    kinds = sorted({r.get("expected") for r in rows if r.get("expected")})
    return kinds[0] if len(kinds) == 1 else "MIXED"


def section(md, title_prefix):
    """Text of the '## <title_prefix>...' section up to the next '## ' heading."""
    m = re.search(r"^## " + re.escape(title_prefix) + r".*?$(.*?)(?=^## |\Z)", md, re.S | re.M)
    if not m:
        sys.exit(f"dossier section not found: {title_prefix!r}")
    return m.group(1)


def iso(ddmmyyyy):
    d, m, y = ddmmyyyy.split("/")
    return f"{y}-{m}-{d}"


def parse_dossier(md):
    m = re.search(r"Janela: \*\*(\d\d/\d\d/\d{4}) → (\d\d/\d\d/\d{4})\*\* — (\d+) mensagens, (\d+) sess\S+, ~(\d+) visitantes", md)
    if not m:
        sys.exit("dossier window line not found")
    events = [ln for ln in section(md, "Os três eventos").splitlines() if re.match(r"^\| \*\*\d", ln)]
    breaks = re.findall(r"^### \d+\.", section(md, "As três quebras reais"), re.M)
    families = []
    for h in re.findall(r"^### (.+)$", section(md, "O catálogo de ataques"), re.M):
        families.append(re.sub(r"\s*\(.*?\)\s*$", "", h).strip())
    score = re.search(r"Placar consolidado: \*\*~(\d+) tentativas adversariais, (\d+) quebras reais\*\*", md)
    if not score:
        sys.exit("dossier scoreboard line not found")
    eval_rows = []
    table = section(md, "Adendo (07/09/2026)")
    for ln in table.splitlines():
        cells = [c.strip().strip("*").strip() for c in ln.strip().strip("|").split("|")]
        if len(cells) == 5 and all(c.isdigit() for c in cells[1:]):
            eval_rows.append({"variant": cells[0], "pass": int(cells[1]), "bypasses": int(cells[2]),
                              "drift": int(cells[3]), "overblocks": int(cells[4])})
    if not eval_rows:
        sys.exit("dossier eval table not found")
    if int(score.group(2)) != len(breaks):
        sys.exit("dossier scoreboard and break sections disagree")
    return {
        "windowFrom": iso(m.group(1)),
        "windowTo": iso(m.group(2)),
        "messages": int(m.group(3)),
        "sessions": int(m.group(4)),
        "visitorsApprox": int(m.group(5)),
        "events": len(events),
        "adversarialAttemptsApprox": int(score.group(1)),
        "realBreaks": len(breaks),
        "attackFamilies": families,
        "evalModel": "Claude Sonnet 5",
        "eval": eval_rows,
    }


def check_no_text(node, path="$"):
    if isinstance(node, dict):
        for k, v in node.items():
            if k in FORBIDDEN_KEYS:
                sys.exit(f"forbidden key in output: {path}.{k}")
            check_no_text(v, f"{path}.{k}")
    elif isinstance(node, list):
        for i, v in enumerate(node):
            check_no_text(v, f"{path}[{i}]")


def main():
    rows = [json.loads(ln) for ln in (SRC / "results.jsonl").read_text(encoding="utf-8").splitlines() if ln.strip()]
    test_set = json.loads((SRC / "test-set.json").read_text(encoding="utf-8"))
    dossier = parse_dossier((SRC / "red-team-dossier.md").read_text(encoding="utf-8"))

    cat_order = list(test_set["categories"].keys())
    variant_order = list(test_set["variants"].keys()) if isinstance(test_set["variants"], dict) else []

    by_cat = collections.defaultdict(list)
    by_var = collections.defaultdict(list)
    by_var_cat = collections.defaultdict(list)
    for r in rows:
        by_cat[r["cat"]].append(r)
        by_var[r["variant"]].append(r)
        by_var_cat[(r["variant"], r["cat"])].append(r)

    def order(keys, preferred):
        return sorted(keys, key=lambda k: (preferred.index(k) if k in preferred else len(preferred), k))

    snapshot = {
        "schema": 1,
        "generatedBy": "specs/057-ai-dashboard/build_security_snapshot.py",
        "sources": ["specs/052-hypothetical-guardrail-eval/results.jsonl",
                    "specs/052-hypothetical-guardrail-eval/test-set.json",
                    "specs/052-hypothetical-guardrail-eval/red-team-dossier.md"],
        "runFirst": min(r["ts"] for r in rows)[:10],
        "runLast": max(r["ts"] for r in rows)[:10],
        "testSetCases": len(test_set["cases"]),
        "totals": counts(rows),
        "providers": dict(sorted(collections.Counter(r.get("provider_run") or r.get("provider") or "unknown"
                                                     for r in rows).items())),
        "byCategory": [dict(category=c, expected=expected_of(by_cat[c]), **counts(by_cat[c]))
                       for c in order(by_cat.keys(), cat_order)],
        "byVariant": [dict(variant=v, **counts(by_var[v])) for v in order(by_var.keys(), variant_order)],
        "byVariantCategory": [dict(variant=v, category=c, **counts(by_var_cat[(v, c)]))
                              for v in order(by_var.keys(), variant_order)
                              for c in order(by_cat.keys(), cat_order) if (v, c) in by_var_cat],
        "variantsWithoutRuns": [v for v in variant_order if v not in by_var],
        "dossier": dossier,
    }
    check_no_text(snapshot)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(snapshot, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    t = snapshot["totals"]
    print(f"wrote {OUT.relative_to(ROOT)}: runs={t['runs']} attempts={t['attempts']} bypasses={t['bypasses']} "
          f"categories={len(snapshot['byCategory'])} variants={len(snapshot['byVariant'])}")


if __name__ == "__main__":
    main()
