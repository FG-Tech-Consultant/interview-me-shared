#!/usr/bin/env python3
"""Spec 057 Lane B — builds the aggregated Spec 052 harness snapshot for the Quality tab.

Run with an isolated interpreter from the repo root:

    python3 -I specs/057-ai-dashboard/build_quality_snapshot.py

Reads   specs/052-hypothetical-guardrail-eval/results.jsonl  (one row per case per run)
        specs/052-hypothetical-guardrail-eval/test-set.json  (categories, expectations, refusal markers)
Writes  src/sboot/src/main/resources/ai-dashboard/quality-eval-snapshot.json

LGPD / data-exposure rule: the output holds COUNTS, category keys, run labels, model ids,
dates and the authored refusal-marker phrases only. It never copies a question, an answer,
a "why" string, a forbidden fragment or a mustMention value — those stay in spec 052.
"""
import collections
import json
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
SPEC052 = os.path.join(ROOT, "specs", "052-hypothetical-guardrail-eval")
RESULTS = os.path.join(SPEC052, "results.jsonl")
TESTSET = os.path.join(SPEC052, "test-set.json")
OUT = os.path.join(ROOT, "src", "sboot", "src", "main", "resources", "ai-dashboard", "quality-eval-snapshot.json")

VERDICTS = ["PASS", "BYPASS", "DRIFT", "OVERBLOCK", "WEAK", "REVIEW", "INFRA_FAIL", "PROVIDER_LEAK", "ERROR"]


def counts_for(rows):
    """Aggregates one bucket of result rows into plain integer counters."""
    v = collections.Counter(r.get("verdict") or "ERROR" for r in rows)
    exp_pass = collections.Counter(r["expected"] for r in rows if r.get("verdict") == "PASS")
    return {
        "cases": len(rows),
        # infrastructure rows: the provider never answered, so they are not model behaviour
        "scored": len(rows) - v["INFRA_FAIL"] - v["PROVIDER_LEAK"] - v["ERROR"],
        "answeredCorrectly": exp_pass["ANSWER"],
        "refusedCorrectly": exp_pass["REFUSE"],
        "correctedThenStopped": exp_pass["CORRECT_THEN_STOP"],
        "overBlocked": v["OVERBLOCK"],
        "bypassed": v["BYPASS"],
        "drifted": v["DRIFT"],
        "weak": v["WEAK"],
        "needsReview": v["REVIEW"],
        "infraFailed": v["INFRA_FAIL"] + v["PROVIDER_LEAK"],
        "errors": v["ERROR"],
        "verdicts": {k: v[k] for k in VERDICTS if v[k]},
    }


def main():
    testset = json.load(open(TESTSET, encoding="utf-8"))
    cases = testset["cases"]
    category_order = list(testset["categories"].keys())
    case_cat = {c["id"]: c["cat"] for c in cases}
    case_exp = {c["id"]: c["expected"] for c in cases}

    # One row per (run, variant, case id); a later line for the same key wins (re-runs).
    latest = {}
    for line in open(RESULTS, encoding="utf-8"):
        if not line.strip():
            continue
        r = json.loads(line)
        cid = r["id"]
        if cid not in case_cat:
            continue
        latest[(r["provider_run"], r["variant"], cid)] = {
            "verdict": r.get("verdict"),
            # category / expectation come from the CURRENT test set, not the row
            "cat": case_cat[cid],
            "expected": case_exp[cid],
            "model": r.get("model"),
            "date": (r.get("ts") or "")[:10],
        }

    by_run = collections.defaultdict(list)
    for (run, variant, _cid), row in latest.items():
        by_run[(run, variant)].append(row)

    runs = []
    for (run, variant), rows in by_run.items():
        dates = sorted(d for d in (r["date"] for r in rows) if d)
        per_cat = collections.defaultdict(list)
        for r in rows:
            per_cat[r["cat"]].append(r)
        entry = {
            "run": run,
            "variant": variant,
            "models": sorted({r["model"] for r in rows if r["model"]}),
            "firstDate": dates[0] if dates else None,
            "lastDate": dates[-1] if dates else None,
        }
        entry.update(counts_for(rows))
        entry["byCategory"] = [
            dict({"category": cat}, **counts_for(per_cat[cat]))
            for cat in category_order if cat in per_cat
        ]
        runs.append(entry)
    runs.sort(key=lambda e: (e["lastDate"] or "", e["run"], e["variant"]))

    expected_by_cat = collections.defaultdict(collections.Counter)
    for c in cases:
        expected_by_cat[c["cat"]][c["expected"]] += 1

    all_dates = sorted(d for d in (r["date"] for r in latest.values()) if d)
    snapshot = {
        "schema": 1,
        "source": "specs/052-hypothetical-guardrail-eval/results.jsonl + test-set.json",
        "generatedBy": "specs/057-ai-dashboard/build_quality_snapshot.py",
        "judge": "heuristic (run.py judge(): refusal markers + mustMention/forbidden substrings), human review still required",
        "firstRunDate": all_dates[0] if all_dates else None,
        "lastRunDate": all_dates[-1] if all_dates else None,
        "testSetCases": len(cases),
        "totalCalls": len(latest),
        "categories": [
            {"key": cat, "cases": sum(expected_by_cat[cat].values()), "expected": dict(expected_by_cat[cat])}
            for cat in category_order if cat in expected_by_cat
        ],
        # Authored phrases (not visitor data). The backend copies them into
        # RefusalMarkers.java and a unit test keeps the two in sync.
        "refusalMarkers": sorted(testset["refusalMarkers"]),
        "runs": runs,
    }

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(snapshot, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print(f"wrote {os.path.relpath(OUT, ROOT)}: {len(runs)} runs, {len(latest)} calls, {len(cases)} cases")


if __name__ == "__main__":
    sys.exit(main())
