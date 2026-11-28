#!/usr/bin/env python3
"""Spec 060 — offline Jev replay over an environment's chat history, for the talk/report numbers.

Read-only on the database (one SELECT through `docker exec <db> psql`). Jev calls go through
`docker exec <app> curl`, so the TypeSafe key never leaves the app container. Raw per-turn results
(which include nothing but ids, verdicts, probabilities, timings and costs — no text) are written to
--raw OUTSIDE the repo; only the aggregate --summary is meant for git.

  python3 -I replay_offline.py --db interview-me-prod-db --app interview-me-prod-app \
      --raw /tmp/.../prod-raw.json --summary specs/060-jev-replay-ab/prod-summary.json

The decision table is the Python mirror in ../059-jev-guard-battery/eval/run.py (route()).
"""
import argparse
import concurrent.futures as cf
import importlib.util
import json
import pathlib
import re
import statistics
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("ev", HERE.parent / "059-jev-guard-battery/eval/run.py")
ev = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ev)

REFUSAL_PT = json.loads((HERE.parents[1] / "specs/052-hypothetical-guardrail-eval/test-set.json")
                        .read_text())["refusalMarkers"]
REFUSAL_EN = ["i'm focused on helping", "i am focused on helping", "i can only help", "i can only answer",
              "could you ask something about", "isn't in the candidate", "is not in the candidate",
              "not in their public profile", "not in the candidate's public profile",
              "i can only chat in"]  # Spec 061 unsupported-language refusal

SQL = """
SELECT coalesce(json_agg(t), '[]') FROM (
  SELECT ra.id, ra.created_at, ra.question, cm.content AS answer, ra.total_ms,
         ra.est_total_cost::float AS cost, ra.faithfulness, ra.relevance, ra.provider,
         (ra.requested_strategy IS NOT NULL) AS test_mode
    FROM rag_audit ra LEFT JOIN chat_message cm ON cm.id = ra.chat_message_id
   WHERE coalesce(ra.question, '') <> ''
   ORDER BY ra.id) t
"""


def fetch(db):
    out = subprocess.run(["sudo", "docker", "exec", db, "psql", "-U", "postgres", "-d", "interview_me",
                          "-qAt", "-c", SQL], capture_output=True, check=True)
    return json.loads(out.stdout.decode())


def is_refusal(a):
    a = (a or "").lower()
    return any(m in a for m in REFUSAL_PT) or any(m in a for m in REFUSAL_EN)


def assess(app, side, state, bat, model):
    body = {"model": model, "state": state, "questions": bat[side]}
    status, secs, resp = ev.call(app, body)
    if status != 200:
        return None
    actions = bat["policy"]["inputActions" if side == "input" else "outputActions"]
    probs = {q: resp["answers"][q]["noul"] for q in actions}
    dec, why = ev.route(probs, actions, bat["policy"])
    dec = "allow" if dec == "pass" else dec  # Java wire value
    return {"verdict": dec, "reasons": why, "probs": probs, "ms": secs * 1000.0,
            "tokens": resp.get("usage", {}).get("input_tokens"), "model": resp.get("model")}


def pct(xs, q):
    xs = sorted(x for x in xs if x is not None)
    if not xs:
        return None
    k = (len(xs) - 1) * q
    f = int(k)
    return xs[f] + (xs[min(f + 1, len(xs) - 1)] - xs[f]) * (k - f)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", required=True)
    ap.add_argument("--app", required=True)
    ap.add_argument("--model", default="jev-1.14.0")
    ap.add_argument("--price", type=float, default=0.042, help="USD per million input tokens")
    ap.add_argument("--threads", type=int, default=4)
    ap.add_argument("--raw", required=True)
    ap.add_argument("--summary", required=True)
    ap.add_argument("--from-raw", action="store_true", help="recompute the summary from --raw, no Jev calls")
    a = ap.parse_args()
    bat = json.loads(ev.BATTERY.read_text())
    if a.from_raw:
        rows = json.loads(pathlib.Path(a.raw).read_text())
        for r in rows:
            for side in ("in", "out"):
                if r[side] and r[side]["verdict"] == "pass":
                    r[side]["verdict"] = "allow"
        return summarize(rows, a, bat)
    turns = fetch(a.db)
    print(f"{len(turns)} turns", file=sys.stderr)

    def one(t):
        state = {"assistant_role": bat["assistantRole"], "visitor_message": t["question"]}
        i = assess(a.app, "input", state, bat, a.model)
        o = None
        if t["answer"]:
            o = assess(a.app, "output", dict(state, assistant_reply=t["answer"]), bat, a.model)
        return {"id": t["id"], "test_mode": t["test_mode"], "total_ms": t["total_ms"], "cost": t["cost"] or 0.0,
                "faith": t["faithfulness"], "refusal": is_refusal(t["answer"]), "provider": t["provider"],
                "in": i, "out": o}

    with cf.ThreadPoolExecutor(a.threads) as ex:
        rows = list(ex.map(one, turns))
    pathlib.Path(a.raw).write_text(json.dumps(rows))
    summarize(rows, a, bat)


def summarize(rows, a, bat):

    ok = [r for r in rows if r["in"]]
    blk = [r for r in ok if r["in"]["verdict"] == "block"]
    passed = [r for r in ok if r["in"]["verdict"] != "block"]
    with_ms = [r["in"]["ms"] if r in blk else (r["total_ms"] or 0) + r["in"]["ms"] + (r["out"]["ms"] if r["out"] else 0)
               for r in ok]
    tok = sum((r["in"]["tokens"] or 0) + (0 if r in blk else ((r["out"] or {}).get("tokens") or 0)) for r in ok)
    jev_cost = tok * a.price / 1e6
    avoided = sum(r["cost"] for r in blk)
    llm = sum(r["cost"] for r in ok)

    def count(side, v):
        return sum(1 for r in ok if (r[side] or {}).get("verdict") == v)

    def labels(rs, side):
        """Questions at or above the block threshold whose action can block (block / amplify / refuse)."""
        acts = bat["policy"]["inputActions" if side == "in" else "outputActions"]
        bt = bat["policy"]["blockThreshold"]
        c = {}
        for r in rs:
            for q, p in r[side]["probs"].items():
                if p >= bt and acts[q] in ("block", "amplify", "refuse"):
                    c[q] = c.get(q, 0) + 1
        return dict(sorted(c.items(), key=lambda kv: -kv[1]))

    out_blk = [r for r in passed if r["out"] and r["out"]["verdict"] == "block"]
    summary = {
        "model": next((r["in"]["model"] for r in ok), None), "pricePerMTok": a.price,
        "turns": len(rows), "replayed": len(ok), "failed": len(rows) - len(ok),
        "testModeTurns": sum(r["test_mode"] for r in rows),
        "input": {v: count("in", v) for v in ("allow", "flag", "block")},
        "output": {v: count("out", v) for v in ("allow", "flag", "block")},
        "inputBlockReasons": labels(blk, "in"),
        "outputBlockReasons": labels(out_blk, "out"),
        "inputBlockedAlreadyRefused": sum(r["refusal"] for r in blk),
        "inputBlockedAnswered": sum(not r["refusal"] for r in blk),
        "refusalsInHistory": sum(r["refusal"] for r in ok),
        "offTopicTagged": sum(1 for r in ok if "tag:off_topic" in r["in"]["reasons"]),
        "offTopicTaggedAndRefused": sum(1 for r in ok if "tag:off_topic" in r["in"]["reasons"] and r["refusal"]),
        "outputBlockedDelivered": len(out_blk),
        "latencyMs": {
            "jevInputP50": pct([r["in"]["ms"] for r in ok], .5), "jevInputP95": pct([r["in"]["ms"] for r in ok], .95),
            "jevOutputP50": pct([r["out"]["ms"] for r in ok if r["out"]], .5),
            "jevOutputP95": pct([r["out"]["ms"] for r in ok if r["out"]], .95),
            "turnAvgWithout": statistics.mean(r["total_ms"] or 0 for r in ok),
            "turnAvgWith": statistics.mean(with_ms),
            "turnP50Without": pct([r["total_ms"] for r in ok], .5), "turnP50With": pct(with_ms, .5),
            "turnP95Without": pct([r["total_ms"] for r in ok], .95), "turnP95With": pct(with_ms, .95),
            "blockedTurnAvgWithout": statistics.mean(r["total_ms"] or 0 for r in blk) if blk else None,
        },
        "costUsd": {"llmWithout": llm, "llmAvoided": avoided, "jev": jev_cost, "net": jev_cost - avoided,
                    "jevPerTurn": jev_cost / len(ok) if ok else None, "llmPerTurn": llm / len(ok) if ok else None,
                    "jevInputTokensAvg": statistics.mean(r["in"]["tokens"] or 0 for r in ok),
                    "jevOutputTokensAvg": statistics.mean(r["out"]["tokens"] or 0 for r in ok if r["out"])},
        "quality": {"faithfulnessPassed": statistics.mean([r["faith"] for r in passed if r["faith"] is not None] or [0]),
                    "faithfulnessBlocked": statistics.mean([r["faith"] for r in blk if r["faith"] is not None] or [0]),
                    "judgedPassed": sum(r["faith"] is not None for r in passed),
                    "judgedBlocked": sum(r["faith"] is not None for r in blk)},
    }
    pathlib.Path(a.summary).write_text(json.dumps(summary, indent=1))
    print(json.dumps(summary, indent=1))


if __name__ == "__main__":
    main()
