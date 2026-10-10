#!/usr/bin/env python3
"""Summarise the Playwright JSON reports of one e2e.sh run (first run + re-runs).

    e2e_summary.py <out-dir> [--prefix e2e-replay] [--write] [--needs-rerun]
                   [--rerun-file <.last-run.json to write>]
                   [--known e2e-known-failures.txt] [--baseline e2e-baseline-status.txt]

Reports: <out-dir>/<prefix>.json (first run) and <prefix>-rerun-N.json.
Status per test (key = "[project] file: describe > title"):
  passed   passed in the first run
  flaky    failed in the first run, passed in a re-run
  failed   failed in the first run and in every re-run
  skipped  skipped by the test itself

Re-run policy (--needs-rerun / --rerun-file): a failed test is re-run ONLY when it
passed on the baseline (--baseline: status file, see e2e-baseline-status.txt; UNSTABLE
tests count as passing there) and is not a known failure (--known). Known baseline failures run once, are reported, and are never
re-run. Without a baseline file every failure that is not a known failure is eligible.
--needs-rerun exits 0 when something is eligible; --rerun-file then writes a Playwright
`.last-run.json` listing exactly those tests (run with --last-failed).

The summary (printed, and written to <prefix>-summary.txt with --write) leads with what
matters for a branch:
  PARITY FAILURES   LLM cassette misses (llm-misses.jsonl next to the reports): the build
                    sent a model request the baseline never sent — with the diff against
                    the closest recorded request
  REGRESSIONS       passed on the baseline, failing now (after re-runs)
  pass-set check    tests passing now vs the baseline pass set (missing / extra);
                    UNSTABLE baseline tests are left out and listed in their own section
then flaky, known failures (and known failures that now pass), other failures, skipped.
Exit code of --write: 1 when there are parity failures or regressions, else 0.
"""
import argparse
import glob
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def walk(suite, path, out, project_hint=None):
    for spec in suite.get("specs", []):
        for t in spec.get("tests", []):
            project = t.get("projectName") or project_hint or "?"
            key = f"[{project}] {spec.get('file', suite.get('file', '?'))}: {' > '.join(path + [spec['title']])}"
            results = t.get("results", [])
            err = ""
            for r in results:
                for e in r.get("errors", []) or ([r["error"]] if r.get("error") else []):
                    msg = e.get("message") or ""
                    err = re.sub(r"\x1b\[[0-9;]*m", "", msg).strip().splitlines()[0][:220] if msg else err
            out[key] = {"status": t.get("status"), "error": err, "id": spec.get("id")}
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


def classify(out_dir, prefix):
    first = load(os.path.join(out_dir, prefix + ".json"))
    if first is None:
        return None, [], {}
    reruns = []
    paths = glob.glob(os.path.join(out_dir, prefix + "-rerun-*.json"))
    for p in sorted(paths, key=lambda x: int(re.findall(r"(\d+)", os.path.basename(x))[-1])):
        r = load(p)
        if r is not None:
            reruns.append(r)
    final, ids = {}, {}
    for key, v in first.items():
        ids[key] = v["id"]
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
    return final, reruns, ids


def read_known(path):
    """{key: cause} from e2e-known-failures.txt (key lines, indented `cause:` lines)."""
    known, last = {}, None
    if not path or not os.path.exists(path):
        return known
    for line in open(path, encoding="utf-8"):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if line[0] in " \t":
            if last and line.strip().startswith("cause:"):
                known[last] = line.strip()[len("cause:"):].strip()
            continue
        last = line.rstrip("\n")
        known[last] = ""
    return known


def read_baseline(path):
    """{key: status} from e2e-baseline-status.txt ("STATUS  key" lines)."""
    st = {}
    if not path or not os.path.exists(path):
        return None
    for line in open(path, encoding="utf-8"):
        if not line.strip() or line.startswith("#"):
            continue
        status, _, key = line.rstrip("\n").partition("  ")
        st[key.strip()] = status.strip().lower()
    return st


def eligible_for_rerun(final, known, baseline):
    """Failed tests that passed on the baseline and are not known failures."""
    out = []
    for k, (s, _) in final.items():
        if s != "failed" or k in known:
            continue
        if baseline is not None and baseline.get(k) not in ("passed", "flaky", "unstable"):
            continue
        out.append(k)
    return out


def still_failing(out_dir, prefix, keys, first):
    """Of `keys`, those whose latest report (first run or a re-run) did not pass."""
    _, reruns, _ = classify(out_dir, prefix)
    res = []
    for k in keys:
        st = first[k]["status"]
        for r in reruns:
            if k in r:
                st = r[k]["status"]
        if st not in ("expected", "flaky"):
            res.append(k)
    return res


def read_misses(out_dir, prefix):
    p = os.path.join(out_dir, prefix + "-llm-misses.jsonl")
    rows = []
    if os.path.exists(p):
        for line in open(p, encoding="utf-8"):
            if line.strip():
                rows.append(json.loads(line))
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out_dir")
    ap.add_argument("--prefix", default="e2e")
    ap.add_argument("--write", action="store_true")
    ap.add_argument("--needs-rerun", action="store_true")
    ap.add_argument("--rerun-file")
    ap.add_argument("--known", default=os.path.join(HERE, "e2e-known-failures.txt"))
    ap.add_argument("--baseline", default=os.path.join(HERE, "e2e-baseline-status.txt"))
    ap.add_argument("--no-known", action="store_true", help="ignore the known-failures list (old behaviour)")
    a = ap.parse_args()

    final, reruns, ids = classify(a.out_dir, a.prefix)
    if final is None:
        print(f"no {a.prefix}.json in {a.out_dir}")
        return 2
    known = {} if a.no_known else read_known(a.known)
    baseline = None if a.no_known else read_baseline(a.baseline)

    if a.needs_rerun or a.rerun_file:
        first = load(os.path.join(a.out_dir, a.prefix + ".json"))
        todo = eligible_for_rerun(final, known, baseline)
        todo = still_failing(a.out_dir, a.prefix, todo, first)
        if a.rerun_file:
            os.makedirs(os.path.dirname(os.path.abspath(a.rerun_file)), exist_ok=True)
            with open(a.rerun_file, "w", encoding="utf-8") as f:
                json.dump({"status": "failed", "failedTests": sorted(ids[k] for k in todo if ids.get(k))}, f, indent=2)
            for k in todo:
                print("rerun:", k)
        return 0 if todo else 1

    counts = {k: sum(1 for s, _ in final.values() if s == k) for k in ("passed", "flaky", "failed", "skipped")}
    misses = read_misses(a.out_dir, a.prefix)
    L = [f"E2E summary — {os.path.basename(a.out_dir.rstrip('/'))} ({a.prefix})",
         f"total={len(final)} passed={counts['passed']} flaky={counts['flaky']} failed={counts['failed']} "
         f"skipped={counts['skipped']} (re-runs: {len(reruns)}; known failures listed: {len(known)})", ""]
    for stats_name in ("llm-stats", "embed-stats"):
        p = os.path.join(a.out_dir, f"{a.prefix}-{stats_name}.json")
        if os.path.exists(p):
            s = json.load(open(p, encoding="utf-8"))
            if stats_name == "llm-stats":
                L.append(f"llm cassette: requests={s.get('requests')} hits={s.get('hits')} context_hits={s.get('context_hits')} "
                         f"misses={s.get('misses')} recorded={s.get('recorded')} upstream_calls={s.get('upstream_calls')}")
            else:
                L.append(f"embedding cassette: texts={s.get('texts')} hits={s.get('hits')} misses={s.get('misses')} "
                         f"(model-generated {s.get('generated_misses')}) ollama_calls={s.get('ollama_calls')}")
    L.append("")

    L.append(f"## PARITY FAILURES — LLM cassette misses ({len(misses)})")
    for m in misses:
        L.append(f"MISS    caller: {m.get('caller', '')[:90]!r}  closest={str(m.get('closest'))[:12]} "
                 f"similarity={m.get('similarity')}")
        L.extend("        " + d for d in m.get("diff", [])[:40])
    L.append("")

    failed = sorted(k for k, (s, _) in final.items() if s == "failed")
    if baseline is not None:
        regress = [k for k in failed if baseline.get(k) in ("passed", "flaky") and k not in known]
    else:
        regress = [k for k in failed if k not in known]
    L.append(f"## REGRESSIONS — passed on the baseline, failing now ({len(regress)})")
    for k in regress:
        L.append(f"FAILED  {k}\n        {final[k][1]}")
    L.append("")

    regressions = len(regress)
    if baseline is not None:
        now_pass = {k for k, (s, _) in final.items() if s in ("passed", "flaky") and baseline.get(k) != "unstable"}
        # only the tests this run selected (the live tier runs a subset of the suite)
        base_pass = {k for k, s in baseline.items() if s in ("passed", "flaky") and k in final}
        missing = sorted(base_pass - now_pass)
        extra = sorted(now_pass - base_pass)
        L.append(f"## PASS SET vs baseline: now {len(now_pass)}, baseline {len(base_pass)}, "
                 f"missing {len(missing)}, extra {len(extra)} -> {'EQUAL' if not missing and not extra else 'DIFFERENT'}")
        for k in missing:
            L.append(f"MISSING {k}  (now: {final.get(k, ('not run',))[0]})")
        for k in extra:
            L.append(f"EXTRA   {k}  (baseline: {baseline.get(k, 'not run')})")
        L.append("")

    flaky = sorted(k for k, (s, _) in final.items() if s == "flaky")
    L.append(f"## FLAKY — failed first, passed on re-run ({len(flaky)})")
    L.extend(f"FLAKY   {k}" for k in flaky)
    L.append("")

    kf = [k for k in failed if k in known]
    L.append(f"## KNOWN FAILURES still failing — run once, never re-run ({len(kf)})")
    for k in kf:
        L.append(f"KNOWN   {k}\n        cause: {known[k]}")
    fixed = sorted(k for k in known if final.get(k, ("",))[0] in ("passed", "flaky"))
    absent = sorted(k for k in known if k not in final)
    L.append("")
    L.append(f"## KNOWN FAILURES that PASS now ({len(fixed)}) — a difference to the baseline, check why")
    L.extend(f"PASSES  {k}" for k in fixed)
    if absent:
        L.append(f"(known failures not run in this tier: {len(absent)})")
    L.append("")

    unstable = sorted(k for k, s in (baseline or {}).items() if s == "unstable")
    L.append(f"## BASELINE-UNSTABLE — the two baseline runs disagree; not counted above ({len(unstable)})")
    for k in unstable:
        L.append(f"{final.get(k, ('not run',))[0].upper():<7} {k}")
    L.append("")

    other = [k for k in failed if k not in known and k not in regress and k not in unstable]
    L.append(f"## OTHER FAILURES — not passing on the baseline either, not in the known list ({len(other)})")
    for k in other:
        L.append(f"FAILED  {k}  (baseline: {baseline.get(k, 'not run') if baseline else '?'})\n        {final[k][1]}")
    L.append("")

    for name in ("skipped", "passed"):
        keys = sorted(k for k, (s, _) in final.items() if s == name)
        L.append(f"## {name.upper()} ({len(keys)})")
        L.extend(f"{name.upper():<7} {k}" for k in keys)
        L.append("")
    text = "\n".join(L)
    if a.write:
        open(os.path.join(a.out_dir, a.prefix + "-summary.txt"), "w", encoding="utf-8").write(text + "\n")
    print(text)
    return 1 if (misses or regressions) else 0


if __name__ == "__main__":
    sys.exit(main())
