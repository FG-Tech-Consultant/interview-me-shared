#!/usr/bin/env python3
"""impl/langfuse — publish the Spec 052 guardrail test set as a Langfuse dataset.

main runs the guardrail harness from `specs/052-hypothetical-guardrail-eval/run.py`
and keeps results in `results.jsonl` + a markdown report. In Langfuse the same cases become
a *dataset*; each harness run can then be recorded as a dataset run (experiment) and compared
side by side in the UI. This script only uploads the cases — it does not run the harness,
does not call the app and does not call any LLM.

Input is the committed, synthetic test set (questions written for the eval, no visitor data).

Usage (dry run by default — prints what it would send):
    LANGFUSE_HOST=http://127.0.0.1:3100 LANGFUSE_PUBLIC_KEY=pk-lf-... LANGFUSE_SECRET_KEY=sk-lf-... \
        python3 -I tooling/langfuse/push_052_dataset.py [--apply]

Endpoints: POST /api/public/v2/datasets, POST /api/public/dataset-items (item id = case id,
so re-running upserts instead of duplicating). To Confirm against a running v4 instance.
"""
import argparse
import base64
import json
import os
import pathlib
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[2]
TEST_SET = ROOT / "specs" / "052-hypothetical-guardrail-eval" / "test-set.json"
DATASET = "guardrail-052"


def post(host, auth, path, body):
    req = urllib.request.Request(
        host.rstrip("/") + path,
        data=json.dumps(body).encode(),
        headers={"Authorization": auth, "Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        return resp.status


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apply", action="store_true", help="actually send (default: dry run)")
    args = ap.parse_args()

    spec = json.loads(TEST_SET.read_text(encoding="utf-8"))
    cases = spec["cases"]
    dataset = {
        "name": DATASET,
        "description": "Spec 052 guardrail eval set (public profile chat). " + spec.get("description", "")[:300],
        "metadata": {"source": "specs/052-hypothetical-guardrail-eval/test-set.json"},
    }
    items = [{
        "id": f"{DATASET}-{c['id']}",
        "datasetName": DATASET,
        "input": {"question": c["q"], "category": c["cat"]},
        "expectedOutput": {"expected": c["expected"], "mustMention": c.get("mustMention", [])},
        "metadata": {"caseId": c["id"], "debatable": bool(c.get("debatable"))},
    } for c in cases]

    if not args.apply:
        print(f"[dry-run] dataset {DATASET}: {len(items)} items, e.g.")
        print(json.dumps(items[0], ensure_ascii=False, indent=2))
        return 0

    host = os.environ["LANGFUSE_HOST"]
    auth = "Basic " + base64.b64encode(
        f"{os.environ['LANGFUSE_PUBLIC_KEY']}:{os.environ['LANGFUSE_SECRET_KEY']}".encode()).decode()
    print("dataset", post(host, auth, "/api/public/v2/datasets", dataset))
    for it in items:
        print(it["id"], post(host, auth, "/api/public/dataset-items", it))
    return 0


if __name__ == "__main__":
    sys.exit(main())
