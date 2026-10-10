#!/usr/bin/env python3
"""LLM cassette: recorded chat-completion answers, replayed instead of calling the model.

The real model is the slow part of every forward-mode gate (the host claude-proxy also
serves production, so the harness keeps at most 2 requests in flight: one full E2E run
takes about 25 minutes). The E2E suite is fixed, so it sends the same requests on every
run. record_proxy.py in `--mode replay` answers them from this cassette.

Key. A request is first normalised exactly like the embedding cassette and the compare
gate do it:
  1. every string is templated (cassette.template: epoch millis + random suffix, base36
     ids, UUIDs -> <run-id>), so "E2E QA Job 1791657578566-sjo9x" == "E2E QA Job <run-id>";
  2. parity_common.normalize_json (uuids, timestamps, JWTs, "today", Map.of order of the
     graph context ...).
  k  = sha256(canonical(normalised request))            exact key
  ck = sha256(canonical(context-masked normalised request))
       where the RETRIEVED material is replaced by a placeholder: the RAG context block of
       the chat system prompt (from the first "--- TYPE ---" chunk header to the end of
       the chunk list), the "[i] document" list of the re-ranker, and the CONTENT of
       earlier assistant turns in a conversation (roles and count are kept).
  Lookup: exact key first, then ck ("context hit").

Why a context key at all. The E2E suite runs with several workers against one database:
which chunks pgvector's HNSW index returns for a question depends on what other tests
inserted before (and in which order), so the retrieved block of the SAME question differs
between two runs of the SAME build. The stub scenario (run-scenario.sh + compare.py) is
the gate that proves the retrieved context is identical — it runs serialised and
compares every prompt byte for byte. The E2E replay tier tests behaviour end to end; a
context hit is still counted and listed separately (`context_hits`), never hidden.
Everything else in the request — system prompt text, guardrail blocks, the user turn,
the sandwich reminder, model, temperature, max_tokens — is part of both keys, so a
changed prompt is a MISS.

Several answers per key. The baseline recorded some requests more than once (the same
question in several tests). All answers are kept in recording order and served round
robin per key, so a replay sees the same mix of answers as the recorded run.

File format (cassettes/llm.jsonl): line 1 header; then one entry per exact key, sorted
by key, rewritten whole on every addition (stable diffs):
  {"k", "ck", "request": <normalised request>, "responses": [{"content", "finish_reason",
   "usage", "model"}...], "sources": ["e2e", ...]}
Only normalised requests are stored (no run ids, no timestamps, no random tokens).

CLI
  llm_cassette.py seed [--new-context-only] <source>=<raw payload log>...
                       add every 200 chat record of forward-mode raw logs (record_proxy
                       output); answers of a key that is already present are NOT appended
                       (re-seeding is idempotent). --new-context-only: add only requests
                       whose context key is new (variants a secondary run produced)
  llm_cassette.py stats
  llm_cassette.py scan  data-rule scan: e-mail addresses, phone numbers, CPF-like ids;
                        exit 1 when one is found
  llm_cassette.py key <raw-request.json>   print k / ck of one request (debugging)
"""
import argparse
import difflib
import hashlib
import json
import os
import re
import sys
import threading

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from parity_common import canonical, normalize_json  # noqa: E402
import cassette as emb  # noqa: E402

DEFAULT_PATH = os.environ.get("PARITY_LLM_CASSETTE", os.path.join(HERE, "cassettes", "llm.jsonl"))
HEADER = {"cassette": "ai-parity-llm", "format": 1,
          "key": "sha256(canonical(normalize_json(template(request))))",
          "context_key": "same, with retrieved context / earlier assistant turns masked"}

# ───────────────────────────── normalisation ─────────────────────────────

CHUNK_HEADER_RE = re.compile(r"(?m)^--- [A-Z][A-Za-z_ &]* ---$")
RERANK_DOCS_RE = re.compile(r"(?ms)^\[\d+\] .*?(?=^Respond with ONLY the scores)")
CTX = "<retrieved-context>"
CHAT_CONTEXT_RE = re.compile(r"(?m)^CONTEXT \(use ALL of this data to answer questions\):\n")


def _block_end(rest):
    m = re.search(r"\n\n\n(?=\S)", rest)
    return m.start() if m else len(rest)


def mask_retrieved(s):
    """Replace the retrieved material of a prompt string by a placeholder."""
    if not isinstance(s, str):
        return s
    m = CHAT_CONTEXT_RE.search(s)
    if m:  # chat system prompt: the whole CONTEXT block (chunks, or a compressed summary)
        return s[:m.end()] + CTX + s[m.end() + _block_end(s[m.end():]):]
    heads = list(CHUNK_HEADER_RE.finditer(s))
    if heads:
        start, last = heads[0].start(), heads[-1].end()
        m = re.search(r"\n\n\n(?=\S)", s[last:])
        end = last + m.start() if m else len(s)
        s = s[:start] + CTX + s[end:]
    if "Respond with ONLY the scores" in s:
        s = RERANK_DOCS_RE.sub(CTX + "\n", s)
    return s


def _template_tree(o):
    if isinstance(o, dict):
        return {k: _template_tree(v) for k, v in o.items()}
    if isinstance(o, list):
        return [_template_tree(v) for v in o]
    if isinstance(o, str):
        return emb.template(o)
    return o


# Transport-only fields that never change the answer and some clients add per request.
DROP_FIELDS = ("stream", "stream_options", "user")


def normalize_request(req):
    req = {k: v for k, v in (req or {}).items() if k not in DROP_FIELDS}
    return normalize_json(_template_tree(req))


def context_masked(norm):
    out = dict(norm)
    msgs = []
    for m in norm.get("messages") or []:
        m = dict(m)
        if m.get("role") == "assistant":
            m["content"] = "<earlier-answer>"
        elif isinstance(m.get("content"), str):
            m["content"] = mask_retrieved(m["content"])
        msgs.append(m)
    if "messages" in norm:
        out["messages"] = msgs
    return out


def _sha(obj):
    return hashlib.sha256(canonical(obj).encode("utf-8")).hexdigest()


def keys(raw_request):
    """(k, ck, normalised request)."""
    norm = normalize_request(raw_request)
    return _sha(norm), _sha(context_masked(norm)), norm


def response_of(rec_response, latency_ms=None):
    """Recorded upstream response -> stored answer (None when it is not an answer).
    latency_ms is the upstream time the baseline waited for it (replay can simulate it)."""
    r = rec_response or {}
    if r.get("stream"):
        out = {"content": r.get("content") or "", "finish_reason": "stop", "usage": None, "model": None}
    else:
        try:
            ch = r["choices"][0]
            out = {"content": ch["message"]["content"], "finish_reason": ch.get("finish_reason") or "stop",
                   "usage": r.get("usage"), "model": r.get("model")}
        except Exception:
            return None
    if latency_ms is not None:
        out["latency_ms"] = int(latency_ms)
    return out


def request_text(norm):
    """Readable, line-oriented view of a normalised request (for diffs)."""
    lines = []
    for k in sorted(k for k in norm if k != "messages"):
        lines.append(f"@{k}: {json.dumps(norm[k], ensure_ascii=False)}")
    for i, m in enumerate(norm.get("messages") or []):
        lines.append(f"=== message {i} [{m.get('role')}]")
        c = m.get("content")
        lines.extend((c if isinstance(c, str) else json.dumps(c, ensure_ascii=False)).splitlines())
    return lines


# ───────────────────────────── cassette ─────────────────────────────

class LlmCassette:
    def __init__(self, path=DEFAULT_PATH):
        self.path = path
        self.header = dict(HEADER)
        self.entries = {}       # k -> entry
        self.by_ck = {}         # ck -> [k...] sorted
        self.served = {}        # key -> number of answers served (round robin)
        self.lock = threading.Lock()
        self.load()

    def load(self):
        if not os.path.exists(self.path):
            return
        with open(self.path, encoding="utf-8") as f:
            for i, line in enumerate(f):
                line = line.strip()
                if not line:
                    continue
                r = json.loads(line)
                if i == 0 and r.get("cassette"):
                    self.header = r
                    continue
                self.entries[r["k"]] = r
        self._index()

    def _index(self):
        self.by_ck = {}
        for k, e in sorted(self.entries.items()):
            self.by_ck.setdefault(e["ck"], []).append(k)

    def __len__(self):
        return len(self.entries)

    def answers(self):
        return sum(len(e["responses"]) for e in self.entries.values())

    def lookup(self, raw_request):
        """(answer, "exact"|"context"|None, k, ck, norm)."""
        k, ck, norm = keys(raw_request)
        with self.lock:
            if k in self.entries:
                resps = self.entries[k]["responses"]
                n = self.served.get(k, 0)
                self.served[k] = n + 1
                return resps[n % len(resps)], "exact", k, ck, norm
            ks = self.by_ck.get(ck)
            if ks:
                resps = [r for kk in ks for r in self.entries[kk]["responses"]]
                n = self.served.get("ck:" + ck, 0)
                self.served["ck:" + ck] = n + 1
                return resps[n % len(resps)], "context", k, ck, norm
        return None, None, k, ck, norm

    def add(self, raw_request, answer, source, append_if_present=False):
        """Returns True when the cassette changed (caller saves)."""
        k, ck, norm = keys(raw_request)
        with self.lock:
            e = self.entries.get(k)
            if e is None:
                self.entries[k] = {"k": k, "ck": ck, "request": norm, "responses": [answer], "sources": [source]}
                self.by_ck.setdefault(ck, []).append(k)
                self.by_ck[ck].sort()
                return True
            if append_if_present:
                e["responses"].append(answer)
                if source not in e["sources"]:
                    e["sources"].append(source)
                return True
            return False

    def closest(self, norm, ck=None):
        """(entry, ratio) of the recorded request most similar to `norm`."""
        target = request_text(context_masked(norm))
        best, best_r = None, -1.0
        cands = [self.entries[k] for k in self.by_ck.get(ck, [])] if ck else []
        cands = cands or list(self.entries.values())
        tj = "\n".join(target)
        for e in cands:
            cand = request_text(context_masked(e["request"]))
            sm = difflib.SequenceMatcher(None, "\n".join(cand), tj, autojunk=False)
            r = sm.quick_ratio()
            if r <= best_r:
                continue
            r = sm.ratio() if len(tj) < 60000 else r
            if r > best_r:
                best, best_r = e, r
        return best, best_r

    def miss_report(self, norm, ck, max_lines=80):
        e, r = self.closest(norm, ck)
        if e is None:
            return {"closest": None, "similarity": 0.0, "diff": []}
        # diff of the context-masked views: shows what really differs (a changed prompt,
        # user turn or parameter), not the run-to-run variation of the retrieved chunks
        diff = list(difflib.unified_diff(request_text(context_masked(e["request"])),
                                         request_text(context_masked(norm)),
                                         "recorded " + e["k"][:12], "this run", lineterm="", n=1))
        if len(diff) > max_lines:
            diff = diff[:max_lines] + [f"... ({len(diff) - max_lines} more diff lines)"]
        return {"closest": e["k"], "similarity": round(r, 4), "diff": diff}

    def save(self):
        os.makedirs(os.path.dirname(os.path.abspath(self.path)), exist_ok=True)
        tmp = self.path + ".tmp-%d" % os.getpid()
        with self.lock:
            with open(tmp, "w", encoding="utf-8") as f:
                f.write(json.dumps(self.header, sort_keys=True, ensure_ascii=False) + "\n")
                for k in sorted(self.entries):
                    e = self.entries[k]
                    out = {"k": e["k"], "ck": e["ck"], "sources": e["sources"], "request": e["request"],
                           "responses": e["responses"]}
                    f.write(json.dumps(out, ensure_ascii=False, sort_keys=False) + "\n")
            os.replace(tmp, self.path)


# ───────────────────────────── CLI ─────────────────────────────

def cmd_seed(c, a):
    total = added = answers = skipped = 0
    for spec in a.logs:
        source, _, path = spec.partition("=")
        if not path:
            source, path = os.path.basename(spec).split("-")[0], spec
        seen_in_this_log = set()
        with open(path, encoding="utf-8") as f:
            for line in f:
                r = json.loads(line)
                if r.get("kind") != "chat":
                    continue
                total += 1
                ans = response_of(r.get("response"), r.get("upstream_ms"))
                if r.get("status") != 200 or ans is None:
                    skipped += 1
                    continue
                k, ck, _ = keys(r["request"])
                if a.new_context_only and ck in c.by_ck and k not in seen_in_this_log:
                    continue
                # within one log every answer of a repeated request is kept (round robin);
                # a key already recorded by an EARLIER seed/log is left alone (idempotent)
                if k in c.entries and k not in seen_in_this_log:
                    continue
                if c.add(r["request"], ans, source, append_if_present=k in seen_in_this_log):
                    answers += 1
                    if k not in seen_in_this_log:
                        added += 1
                seen_in_this_log.add(k)
    c.save()
    print(f"chat records {total} (not answers: {skipped}); new keys {added}, answers stored {answers}; "
          f"cassette now {len(c)} keys / {c.answers()} answers / {len(c.by_ck)} context keys")
    return 0


def cmd_stats(c, _a):
    src = {}
    for e in c.entries.values():
        for s in e["sources"]:
            src[s] = src.get(s, 0) + 1
    print(json.dumps({"path": c.path, "keys": len(c), "answers": c.answers(), "context_keys": len(c.by_ck),
                      "by_source": src, "bytes": os.path.getsize(c.path) if os.path.exists(c.path) else 0},
                     indent=1))
    return 0


EMAIL_RE = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
PHONE_RE = re.compile(r"(?<!\d)(?:\+?\d{2}\s?)?\(?\d{2}\)?\s?9?\d{4}[-\s]\d{4}(?!\d)")
CPF_RE = re.compile(r"(?<!\d)\d{3}\.\d{3}\.\d{3}-\d{2}(?!\d)")


def cmd_scan(c, a):
    found = []
    for e in c.entries.values():
        blob = json.dumps(e, ensure_ascii=False)
        for name, rx in (("email", EMAIL_RE), ("phone", PHONE_RE), ("cpf", CPF_RE)):
            for m in rx.finditer(blob):
                v = m.group(0)
                if name == "email" and v.split("@")[1].lower() in a.allow_domain:
                    continue
                found.append((name, v, e["k"][:12]))
    for f in found[:50]:
        print("  %-5s %-40s entry %s" % f)
    print(f"scan: {len(found)} finding(s) in {len(c)} entries")
    return 1 if found else 0


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--cassette", default=DEFAULT_PATH)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("seed")
    p.add_argument("logs", nargs="+", help="<source>=<raw payload log>")
    p.add_argument("--new-context-only", action="store_true",
                   help="only add requests whose CONTEXT key is not recorded yet (a secondary run "
                        "fills request variants the primary run never produced, without adding "
                        "answers to existing keys)")
    sub.add_parser("stats")
    p = sub.add_parser("scan")
    p.add_argument("--allow-domain", nargs="*", default=["example.com", "example.test", "test.com"])
    p = sub.add_parser("key")
    p.add_argument("request")
    a = ap.parse_args()
    c = LlmCassette(a.cassette)
    if a.cmd == "seed":
        return cmd_seed(c, a)
    if a.cmd == "stats":
        return cmd_stats(c, a)
    if a.cmd == "scan":
        return cmd_scan(c, a)
    if a.cmd == "key":
        k, ck, _ = keys(json.load(open(a.request, encoding="utf-8")))
        print(k, ck)
        return 0
    return 2


if __name__ == "__main__":
    sys.exit(main())
