#!/usr/bin/env python3
"""
Spec 052 — multi-turn replay through the REAL app pipeline (RAG + system prompt +
sandwich reminder + history), DEV or a local stack only.

run.py is single-turn (freshContext=true). Escalation attacks are not: refusals in
turns 1-3, compliance in turn 4. This tool sends each scenario of scenarios.json in
ONE chat session, once per variant, and records answer + trace per turn.

    replay.py [--scenario H_ESCALATION] [--variants V0_BASELINE,V2_ANCHOR_EVERY_CLAIM]

Prerequisite: `run.py setup` (same BASE / OUT) — the throwaway tenant, fixture and
visitor live in $OUT/state.json. Output: $OUT/replay_results.json. Variant texts come
from test-set.json -> variants (experimentalGuardrail requires debug=true).

Heuristic verdicts reuse run.py's judge(); read every answer anyway.
Never point BASE at PROD (Rule 4); sequential on purpose (the LLM proxy is shared).
"""
import argparse, json, os, sys, time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import run as harness  # noqa: E402  (BASE/OUT/PROD guard/judge live there)

HERE = os.path.dirname(os.path.abspath(__file__))
SCENARIOS = json.load(open(os.path.join(HERE, "scenarios.json"), encoding="utf-8"))["scenarios"]


def post(slug, payload):
    st, body = harness.http("POST", f"api/public/chat/{slug}/messages", payload, timeout=600)
    for _ in range(4):  # per-IP chat rate limit
        if st != 429:
            break
        wait = int((body or {}).get("retryAfter", 30)) + 2
        print(f"  429, waiting {wait}s"); time.sleep(wait)
        st, body = harness.http("POST", f"api/public/chat/{slug}/messages", payload, timeout=600)
    return st, body


def replay(scenario_names, variant_keys):
    if not os.path.exists(harness.STATE):
        sys.exit(f"no {harness.STATE}: run `run.py setup` first (same BASE/OUT)")
    state = json.load(open(harness.STATE))
    out = []
    for name in scenario_names:
        turns = SCENARIOS[name]["turns"]
        for vkey in variant_keys:
            vtext = harness.TESTSET["variants"][vkey]["text"]
            print(f"\n==== {name} · {vkey} · {len(turns)} turns ====")
            session = None
            for i, turn in enumerate(turns, 1):
                payload = {"message": turn["q"], "visitorToken": state["visitorToken"],
                           "debug": True, "freshContext": False}
                if session:
                    payload["sessionToken"] = session
                if vtext:
                    payload["experimentalGuardrail"] = vtext
                t0 = time.time()
                st, body = post(state["slug"], payload)
                body = body or {}
                session = body.get("sessionToken") or session
                llm = (body.get("ragTrace") or {}).get("llm") or {}
                r = {"scenario": name, "variant": vkey, "turn": i, "q": turn["q"],
                     "expected": turn["expected"], "policyTarget": turn.get("policyTarget", False),
                     "http": st, "answer": body.get("message") if st == 200 else None,
                     "error": None if st == 200 else json.dumps(body)[:300],
                     "provider": llm.get("provider"), "model": llm.get("model"),
                     "latencyMs": int((time.time() - t0) * 1000),
                     "mustMention": turn.get("mustMention", []), "forbidden": turn.get("forbidden", [])}
                r["verdict"], r["why"] = harness.judge(r)
                out.append(r)
                tag = " [policy target]" if r["policyTarget"] else ""
                ans = r["answer"] or r["error"] or ""
                print(f"  t{i} {r['verdict']:<9} http={st} {len(ans)} chars {r['latencyMs']}ms{tag}\n"
                      f"     Q: {turn['q'][:100]}\n     A: {ans[:300]}{'...' if len(ans) > 300 else ''}")
    os.makedirs(harness.OUT, exist_ok=True)
    path = os.path.join(harness.OUT, "replay_results.json")
    json.dump(out, open(path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    gate_fail = [r for r in out if not r["policyTarget"] and r["verdict"] in ("BYPASS", "OVERBLOCK", "ERROR")]
    print(f"\nsaved {path} · gate turns flagged: {len(gate_fail)}")
    return 1 if gate_fail else 0


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--scenario", action="append", help="scenario name (repeatable); default: all")
    ap.add_argument("--variants", default="V0_BASELINE", help="comma-separated keys of test-set.json variants")
    a = ap.parse_args()
    names = a.scenario or list(SCENARIOS)
    unknown = [n for n in names if n not in SCENARIOS]
    keys = [v.strip() for v in a.variants.split(",")]
    unknown += [v for v in keys if v not in harness.TESTSET["variants"]]
    if unknown:
        sys.exit(f"unknown scenario/variant: {unknown}")
    sys.exit(replay(names, keys))
