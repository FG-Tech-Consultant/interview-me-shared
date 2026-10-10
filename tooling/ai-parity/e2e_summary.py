#!/usr/bin/env python3
"""Summarise Playwright JSON reports of one e2e.sh run (first run + re-runs).

    e2e_summary.py <out-dir> [--write] [--needs-rerun]

Status per test (key = project + file + title path):
  passed   passed in the first run
  flaky    failed in the first run, passed in a re-run
  failed   failed in the first run and in every re-run (stable failure)
  skipped  skipped by the test itself (test.skip / fixme / conditional skip)

--needs-rerun  exit 0 when some test failed in every report so far (a re-run is useful)
--write        write <out-dir>/e2e-summary.txt (also printed)

Stable failures that are known to be caused by the LOCAL environment (not by the code
under test) are tagged with the reason from KNOWN_ENVIRONMENTAL, so a baseline failure
list can be told apart from a regression at a glance. Matching is on "file: title"
substrings and is deliberately explicit — add an entry only after reading the failure.
"""
import glob
import json
import os
import re
import sys

# "spec file (or file: title substring)" -> why it cannot pass against a fresh local stack
KNOWN_ENVIRONMENTAL = {
}


def walk(suite, path, out, project_hint=None):
    for spec in suite.get("specs", []):
        for t in spec.get("tests", []):
            project = t.get("projectName") or project_hint or "?"
            key = f"[{project}] {spec.get('file', suite.get('file', '?'))}: {' > '.join(path + [spec['title']])}"
            results = t.get("results", [])
            statuses = [r.get("status") for r in results]
            err = ""
            for r in results:
                for e in r.get("errors", []) or ([r["error"]] if r.get("error") else []):
                    msg = e.get("message") or ""
                    err = re.sub(r"\x1b\[[0-9;]*m", "", msg).strip().splitlines()[0][:220] if msg else err
            out[key] = {"status": t.get("status"), "results": statuses, "error": err}
    for s in suite.get("suites", []):
        walk(s, path + ([s["title"]] if s.get("title") and not s["title"].endswith(".ts") else []), out, project_hint)


def load(path):
    try:
        data = json.load(open(path, encoding="utf-8"))
    except Exception:
        return None
    out = {}
    for s in data.get("suites", []):
        walk(s, [], out)
    return out


def classify(out_dir):
    first = load(os.path.join(out_dir, "e2e.json"))
    if first is None:
        return None, []
    reruns = []
    for p in sorted(glob.glob(os.path.join(out_dir, "e2e-rerun-*.json")), key=lambda x: int(re.findall(r"(\d+)", x)[-1])):
        r = load(p)
        if r is not None:
            reruns.append(r)
    final = {}
    for key, v in first.items():
        st = v["status"]
        if st == "skipped":
            final[key] = ("skipped", v["error"])
        elif st in ("expected", "flaky"):
            final[key] = ("passed" if st == "expected" else "flaky", "")
        else:
            outcome, err = "failed", v["error"]
            for r in reruns:
                rv = r.get(key)
                if rv and rv["status"] in ("expected", "flaky"):
                    outcome = "flaky"
                    break
                if rv and rv["error"]:
                    err = rv["error"]
            final[key] = (outcome, err)
    return final, reruns


def env_reason(key):
    for pat, why in KNOWN_ENVIRONMENTAL.items():
        if pat in key:
            return why
    return None


def main():
    out_dir = sys.argv[1]
    final, reruns = classify(out_dir)
    if final is None:
        print("no e2e.json")
        return 2
    if "--needs-rerun" in sys.argv:
        return 0 if any(s == "failed" for s, _ in final.values()) else 1
    counts = {k: sum(1 for s, _ in final.values() if s == k) for k in ("passed", "flaky", "failed", "skipped")}
    L = [f"E2E summary — {os.path.basename(out_dir.rstrip('/'))}",
         f"total={len(final)} passed={counts['passed']} flaky={counts['flaky']} failed={counts['failed']} "
         f"skipped={counts['skipped']} (re-runs: {len(reruns)})", ""]
    failed = sorted(k for k, (s, _) in final.items() if s == "failed")
    env = [k for k in failed if env_reason(k)]
    real = [k for k in failed if not env_reason(k)]
    L.append(f"## STABLE FAILURES not explained by the environment ({len(real)})")
    for k in real:
        L.append(f"FAILED  {k}\n        {final[k][1]}")
    L.append("")
    L.append(f"## STABLE FAILURES explained by the local environment ({len(env)})")
    for k in env:
        L.append(f"FAILED  {k}\n        env: {env_reason(k)}\n        {final[k][1]}")
    L.append("")
    for name in ("flaky", "skipped", "passed"):
        keys = sorted(k for k, (s, _) in final.items() if s == name)
        L.append(f"## {name.upper()} ({len(keys)})")
        L.extend(f"{name.upper():<7} {k}" for k in keys)
        L.append("")
    text = "\n".join(L)
    if "--write" in sys.argv:
        open(os.path.join(out_dir, "e2e-summary.txt"), "w", encoding="utf-8").write(text + "\n")
    print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
