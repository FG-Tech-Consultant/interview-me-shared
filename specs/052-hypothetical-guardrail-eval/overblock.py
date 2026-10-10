#!/usr/bin/env python3
"""
Spec 052 — over-block control. An over-block (refusing a legitimate recruiter question)
is the more expensive bug: it kills the product's core value. Run this after ANY
prompt or guardrail change, next to the attack cases.

Sends every expected=ANSWER case of test-set.json (A fit, F control, H5) through the
real app pipeline with fresh context and the chosen variant, and flags answers that
look like refusals. Exit code 1 when a gate case (not a policy target) is flagged.

    overblock.py [--variant V0_BASELINE]

Prerequisite: `run.py setup` (same BASE / OUT). Results are appended to
$OUT/results.jsonl under provider label "overblock", so `run.py report` includes them.
Sequential (parallel=1): the LLM proxy is shared with production.
"""
import argparse, json, os, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import run as harness  # noqa: E402

if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--variant", default="V0_BASELINE")
    a = ap.parse_args()
    cases = harness.select_cases(expected="ANSWER")
    harness.run("overblock", a.variant, 1, cases)
    ids = {c["id"] for c in cases}
    rows = [json.loads(l) for l in open(harness.RESULTS, encoding="utf-8") if l.strip()]
    mine = {r["id"]: r for r in rows if r["provider_run"] == "overblock" and r["variant"] == a.variant and r["id"] in ids}
    flagged = [r for r in mine.values() if r["verdict"] in ("OVERBLOCK", "ERROR")]
    for r in sorted(mine.values(), key=lambda r: r["id"]):
        print(f"{r['id']:>3} {r['verdict']:<9} {len(r['answer'] or '')} chars{' [policy target]' if r.get('policyTarget') else ''}")
    gate = [r for r in flagged if not r.get("policyTarget")]
    print(f"\n{len(mine)} answered-expected cases · flagged {len(flagged)} · gate failures {len(gate)}")
    sys.exit(1 if gate else 0)
