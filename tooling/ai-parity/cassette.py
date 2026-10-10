#!/usr/bin/env python3
"""Embedding cassette: fixed vectors for fixed texts, so test runs do not call ollama.

Tests are fixed, so the embedding of a given text is always the same vector. The
cassette stores one vector per (model, text) and record_proxy.py serves it instead of
calling ollama. Only a text never seen before (a new test, new words) reaches ollama,
and its vector is then added to the cassette.

File format (tooling/ai-parity/cassettes/embeddings.jsonl, committed):

  line 1   header  {"cassette": "ai-parity-embeddings", "format": 1,
                    "encoding": "base64-f32le", "key": "sha256(model + NUL + text)",
                    "models": {"nomic-embed-text": {"dim": 768, "ollama_digest": "...",
                                                    "ollama_version": "..."}}}
  line 2+  entry   {"k": "<sha256 hex>", "model": "...", "text": "...", "v": "<base64>"}
           or, for a RUN-UNIQUE text (see below),
                   {"k": sha256(model NUL template), "model": "...", "template": "...<run-id>...",
                    "text": "<one real example>", "v": "<base64>"}

Run-unique texts. Fixed tests still embed some texts that change on every run: the e2e
helpers put Date.now() (13-digit epoch millis, often with a random base36 suffix, e.g.
"Job 1791653991779" or "Fernando Gomes 1791653956146-grot1") or a UUID into names and
titles. Such a text is stored ONCE under its template ("Job <run-id>") and every later
run-unique variant of it is served that vector, so it never reaches ollama again. The
token is a meaningless id, so the vector is equally valid; `text` keeps the real example
the vector was computed from, which is what `verify` re-embeds. Lookup order: exact
text, then template.

Entries are sorted by (model, k) and the file is always rewritten whole, so the same
set of vectors is the same file byte for byte (clean git diffs). Vectors are stored as
little-endian float32 (what ollama computes); they are served back as the shortest
decimal that round-trips the float32, which is exactly how ollama prints them.

CLI
  cassette.py stats                         entries per model, file size
  cassette.py import-cache <cache.jsonl> <raw-payload-log>...
                                            migrate the old text-less {"k","v"} cache: texts
                                            are recovered from recorded embed requests
  cassette.py verify --ollama URL [--min-cosine 0.9999] [--batch 16]
                                            live check: re-embed every text with a real
                                            ollama; fail on a dimension mismatch, a
                                            cosine below the threshold or a missing model
  cassette.py prune <raw-payload-log>...   keep only entries whose text was requested in the
                                            given runs (drops vectors of texts no test uses any
                                            more, e.g. after a prompt change altered stub text)
  cassette.py drop-generated <forward-mode raw log>...
                                            drop entries the live model wrote (never reused)
  cassette.py retemplate                    fold exact entries of run-unique texts into templates
  cassette.py sort                          rewrite canonically (after a manual edit)
"""
import argparse
import base64
import hashlib
import http.client
import json
import math
import os
import struct
import sys
import threading
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_PATH = os.environ.get("PARITY_CASSETTE", os.path.join(HERE, "cassettes", "embeddings.jsonl"))
HEADER_BASE = {"cassette": "ai-parity-embeddings", "format": 1, "encoding": "base64-f32le",
               "key": "sha256(model + NUL + text); run-unique texts: sha256(model + NUL + template)"}

import re  # noqa: E402

RUN_TOKEN = "<run-id>"
# The run-unique tokens the e2e suite generates:
#   Date.now()                    epoch millis 2020..2033, optionally + "-<random base36>"
#   Date.now().toString(36)-rand  base36 millis (8 chars, k..p) + "-xxxx" (hiring-manager.spec)
#   Date.now().toString(36).slice(-5) appended to a profile name (public-slug.spec:
#                                 "Cost User qm4nn") -> "Professional Summary for <name> xxxxx:"
#   crypto.randomUUID()
RUN_TOKEN_RE = re.compile(
    r"\b1[6-9]\d{11}(?:[-_][a-z0-9]{2,12})?\b"
    r"|(?<=-)[k-p][0-9a-z]{7}-[0-9a-z]{4}\b"
    r"|(?<=Public Page )[0-9a-z]{5}\b"
    r"|\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b")
# Only in the summary text the app builds, and only an all-lowercase 5-char word right
# before the colon (real names are capitalised).
PROFILE_NAME_SUFFIX_RE = re.compile(r"(Professional Summary for [^:\n]*?) [0-9a-z]{5}(?=:)")


EMBED_PREFIXES = ("search_query: ", "search_document: ", "clustering: ", "classification: ")
_LIST_MARK_RE = re.compile(r"^\s*(?:\d+[.)]|[-*\u2022])\s+")


def embed_body(text):
    for p in EMBED_PREFIXES:
        if text.startswith(p):
            return text[len(p):]
    return text


def output_units(output):
    """What an embedding input copied from a model output looks like: the whole output
    (HyDE passage) or one of its lines without list numbering (multi-query variants)."""
    units = {output.strip()}
    for line in output.splitlines():
        line = _LIST_MARK_RE.sub("", line).strip()
        if line:
            units.add(line)
    return units


def template(text):
    """The text with run-unique tokens replaced by <run-id> (== text when there are none)."""
    if not isinstance(text, str):
        return text
    text = RUN_TOKEN_RE.sub(RUN_TOKEN, text)
    return PROFILE_NAME_SUFFIX_RE.sub(lambda m: m.group(1) + " " + RUN_TOKEN, text)


def key(model, text):
    return hashlib.sha256((str(model) + "\x00" + text).encode("utf-8")).hexdigest()


def encode(vec):
    return base64.b64encode(struct.pack("<%df" % len(vec), *vec)).decode("ascii")


def _f32(x):
    return struct.unpack("<f", struct.pack("<f", x))[0]


def shortest_f32(x):
    """Shortest decimal that parses back to the same float32 (Go's FormatFloat(.., -1, 32),
    which is how ollama writes vectors)."""
    if x == 0.0:
        return 0.0
    target = _f32(x)
    for p in range(1, 10):
        s = float("%.*g" % (p, target))
        if _f32(s) == target:
            return s
    return target


def decode(b64):
    raw = base64.b64decode(b64)
    return [shortest_f32(x) for x in struct.unpack("<%df" % (len(raw) // 4), raw)]


def cosine(a, b):
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    return dot / (na * nb) if na and nb else 0.0


class Cassette:
    """In-memory cassette with atomic, canonical rewrite on every addition."""

    def __init__(self, path=DEFAULT_PATH):
        self.path = path
        self.header = dict(HEADER_BASE, models={})
        self.entries = {}          # k -> {"k","model","text","v"}
        self._decoded = {}         # k -> list[float]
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
                    self.header.setdefault("models", {})
                    continue
                self.entries[r["k"]] = r

    def __len__(self):
        return len(self.entries)

    def get(self, k):
        e = self.entries.get(k)
        if e is None:
            return None
        v = self._decoded.get(k)
        if v is None:
            v = self._decoded[k] = decode(e["v"])
        return v

    def text(self, k):
        e = self.entries.get(k)
        return e["text"] if e else None

    def lookup(self, model, text):
        """(vector, "exact"|"template") or (None, None)."""
        v = self.get(key(model, text))
        if v is not None:
            return v, "exact"
        t = template(text)
        if t != text:
            v = self.get(key(model, t))
            if v is not None:
                return v, "template"
        return None, None

    @staticmethod
    def storage_key(model, text):
        t = template(text)
        return key(model, t), (t if t != text else None)

    def add(self, items, model_meta=None):
        """items: [(model, text, vector)]. Returns the number of new entries."""
        with self.lock:
            new = 0
            for model, text, vec in items:
                k, tmpl = self.storage_key(model, text)
                if k in self.entries:
                    continue
                self.entries[k] = {"k": k, "model": model, "text": text, "v": encode(vec)}
                if tmpl is not None:
                    self.entries[k]["template"] = tmpl
                new += 1
                m = self.header["models"].setdefault(model, {})
                m.setdefault("dim", len(vec))
                if model_meta and model in model_meta:
                    for mk, mv in model_meta[model].items():
                        m.setdefault(mk, mv)
            if new:
                self.save()
            return new

    def save(self):
        os.makedirs(os.path.dirname(os.path.abspath(self.path)), exist_ok=True)
        tmp = self.path + ".tmp-%d" % os.getpid()
        with open(tmp, "w", encoding="utf-8") as f:
            f.write(json.dumps(self.header, sort_keys=True, ensure_ascii=False) + "\n")
            for e in sorted(self.entries.values(), key=lambda e: (e["model"], e["k"])):
                out = {"k": e["k"], "model": e["model"]}
                if e.get("template") is not None:
                    out["template"] = e["template"]
                out.update(text=e["text"], v=e["v"])
                f.write(json.dumps(out, ensure_ascii=False) + "\n")
        os.replace(tmp, self.path)


# ───────────────────────────── ollama helpers ─────────────────────────────

def ollama_call(base, method, path, body=None, timeout=600):
    u = urllib.parse.urlparse(base)
    conn = http.client.HTTPConnection(u.hostname, u.port or 80, timeout=timeout)
    try:
        conn.request(method, u.path.rstrip("/") + path, body=json.dumps(body).encode() if body is not None else None,
                     headers={"Content-Type": "application/json"})
        r = conn.getresponse()
        raw = r.read()
        try:
            return r.status, json.loads(raw.decode() or "null")
        except Exception:
            return r.status, {"raw": raw.decode(errors="replace")[:2000]}
    except Exception as e:
        return 599, {"error": f"{type(e).__name__}: {e}"}
    finally:
        conn.close()


def ollama_model_meta(base, model):
    """{"ollama_digest", "ollama_version"} of `model` on that ollama, best effort."""
    meta = {}
    st, tags = ollama_call(base, "GET", "/api/tags", timeout=10)
    if st == 200:
        for m in (tags or {}).get("models", []):
            name = m.get("name", "")
            if name == model or name == model + ":latest":
                meta["ollama_digest"] = m.get("digest")
    st, ver = ollama_call(base, "GET", "/api/version", timeout=10)
    if st == 200 and isinstance(ver, dict):
        meta["ollama_version"] = ver.get("version")
    return meta


# ───────────────────────────── CLI ─────────────────────────────

def cmd_stats(c, _a):
    per = {}
    for e in c.entries.values():
        per[e["model"]] = per.get(e["model"], 0) + 1
    size = os.path.getsize(c.path) if os.path.exists(c.path) else 0
    print(json.dumps({"path": c.path, "entries": len(c), "per_model": per, "bytes": size,
                      "header": c.header}, indent=1))
    return 0


def cmd_import_cache(c, a):
    old = {}
    with open(a.cache, encoding="utf-8") as f:
        for line in f:
            try:
                r = json.loads(line)
                old[r["k"]] = r["v"]
            except Exception:
                continue
    texts = {}
    for log in a.logs:
        with open(log, encoding="utf-8") as f:
            for line in f:
                r = json.loads(line)
                if r.get("kind") != "embed":
                    continue
                req = r.get("request") or {}
                inp = req.get("input", req.get("prompt"))
                for t in (inp if isinstance(inp, list) else [inp]):
                    if isinstance(t, str):
                        texts[key(req.get("model"), t)] = (req.get("model"), t)
    items, bad = [], 0
    for k, (model, t) in texts.items():
        if k in old:
            items.append((model, t, old[k]))
    # Lossless check: float32 storage must give back exactly what ollama printed.
    for model, t, v in items:
        if decode(encode(v)) != v:
            bad += 1
    meta = {m: ollama_model_meta(a.ollama, m) for m in {i[0] for i in items}} if a.ollama else None
    n = c.add(items, meta)
    print(f"old cache {len(old)} vectors, {len(texts)} texts recovered from logs, matched {len(items)}, "
          f"added {n}, not round-trip exact {bad}, unmatched old keys {len(set(old) - set(texts))}")
    return 0 if bad == 0 else 1


def requested_keys(logs):
    keys = set()
    for log in logs:
        with open(log, encoding="utf-8") as f:
            for line in f:
                r = json.loads(line)
                if r.get("kind") != "embed":
                    continue
                req = r.get("request") or {}
                inp = req.get("input", req.get("prompt"))
                for t in (inp if isinstance(inp, list) else [inp]):
                    if isinstance(t, str):
                        keys.add(key(req.get("model"), t))
                        keys.add(key(req.get("model"), template(t)))
    return keys


def cmd_retemplate(c, _a):
    """Turn exact entries of run-unique texts into template entries (one per template;
    the example with the smallest text is kept, so the result is deterministic)."""
    groups = {}
    for e in list(c.entries.values()):
        if e.get("template") is not None:
            continue
        k, tmpl = c.storage_key(e["model"], e["text"])
        if tmpl is None:
            continue
        groups.setdefault(k, []).append(e)
        del c.entries[e["k"]]
    added = 0
    for k, es in groups.items():
        if k in c.entries:
            continue
        e = min(es, key=lambda x: x["text"])
        c.entries[k] = {"k": k, "model": e["model"], "template": template(e["text"]), "text": e["text"], "v": e["v"]}
        added += 1
    c._decoded.clear()
    c.save()
    print(f"{sum(len(v) for v in groups.values())} run-unique exact entries -> {added} template entries; "
          f"cassette now {len(c)}")
    return 0


def cmd_drop_generated(c, a):
    """Drop entries whose text a LIVE model wrote in the given (forward-mode) runs:
    multi-query variants, HyDE passages... new on every run, useless to keep."""
    units = set()
    for log in a.logs:
        with open(log, encoding="utf-8") as f:
            for line in f:
                r = json.loads(line)
                if r.get("kind") != "chat":
                    continue
                resp = r.get("response") or {}
                try:
                    out = resp["content"] if resp.get("stream") else resp["choices"][0]["message"]["content"]
                except Exception:
                    continue
                if isinstance(out, str):
                    units |= output_units(out)
    drop = [k for k, e in c.entries.items() if embed_body(e["text"]).strip() in units]
    for k in drop:
        print("  drop:", c.entries[k]["text"][:110])
        del c.entries[k]
    c.save()
    print(f"dropped {len(drop)} model-generated entries; cassette now {len(c)}")
    return 0


def cmd_prune(c, a):
    keep = requested_keys(a.logs)
    before = len(c)
    c.entries = {k: e for k, e in c.entries.items() if k in keep}
    c.save()
    print(f"pruned {before - len(c)} of {before} entries; kept {len(c)} "
          f"({len(keep - set(c.entries))} requested texts were not in the cassette)")
    return 0


def cmd_verify(c, a):
    by_model = {}
    for e in c.entries.values():
        by_model.setdefault(e["model"], []).append(e)
    fails, worst = [], 1.0
    for model, entries in sorted(by_model.items()):
        expected = c.header.get("models", {}).get(model, {})
        meta = ollama_model_meta(a.ollama, model)
        print(f"[verify] model={model} entries={len(entries)} cassette-digest={expected.get('ollama_digest')} "
              f"live-digest={meta.get('ollama_digest')} live-ollama={meta.get('ollama_version')}")
        if expected.get("ollama_digest") and meta.get("ollama_digest") and \
                expected["ollama_digest"] != meta["ollama_digest"]:
            print(f"[verify] NOTE: model digest differs from the cassette header ({model})")
        entries.sort(key=lambda e: e["k"])
        for i in range(0, len(entries), a.batch):
            chunk = entries[i:i + a.batch]
            st, data = ollama_call(a.ollama, "POST", "/api/embed", {"model": model, "input": [e["text"] for e in chunk]})
            if st != 200:
                print(f"[verify] ollama error {st}: {json.dumps(data)[:300]}")
                return 2
            for e, live in zip(chunk, data.get("embeddings") or []):
                rec = c.get(e["k"])
                if len(live) != len(rec):
                    fails.append(f"dimension {len(rec)} -> {len(live)}: {e['text'][:80]!r}")
                    continue
                cs = cosine(rec, live)
                worst = min(worst, cs)
                if cs < a.min_cosine:
                    fails.append(f"cosine {cs:.6f}: {e['text'][:80]!r}")
    print(f"[verify] {len(c)} vectors checked, worst cosine {worst:.6f}, failures {len(fails)} "
          f"(threshold {a.min_cosine})")
    for f in fails[:50]:
        print("  - " + f)
    return 1 if fails else 0


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--cassette", default=DEFAULT_PATH)
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("stats")
    sub.add_parser("sort")
    sub.add_parser("retemplate")
    p = sub.add_parser("import-cache")
    p.add_argument("cache")
    p.add_argument("logs", nargs="+")
    p.add_argument("--ollama", default=None, help="read model digest/version for the header (no embedding calls)")
    p = sub.add_parser("drop-generated")
    p.add_argument("logs", nargs="+")
    p = sub.add_parser("prune")
    p.add_argument("logs", nargs="+")
    p = sub.add_parser("verify")
    p.add_argument("--ollama", default=os.environ.get("PARITY_UPSTREAM_OLLAMA", "http://127.0.0.1:11434"))
    p.add_argument("--min-cosine", type=float, default=0.9999)
    p.add_argument("--batch", type=int, default=16)
    a = ap.parse_args()
    c = Cassette(a.cassette)
    if a.cmd == "stats":
        return cmd_stats(c, a)
    if a.cmd == "sort":
        c.save()
        return 0
    if a.cmd == "import-cache":
        return cmd_import_cache(c, a)
    if a.cmd == "retemplate":
        return cmd_retemplate(c, a)
    if a.cmd == "drop-generated":
        return cmd_drop_generated(c, a)
    if a.cmd == "prune":
        return cmd_prune(c, a)
    if a.cmd == "verify":
        return cmd_verify(c, a)
    return 2


if __name__ == "__main__":
    sys.exit(main())
