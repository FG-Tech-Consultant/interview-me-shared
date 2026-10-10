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
               "key": "sha256(model + NUL + text)"}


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

    def add(self, items, model_meta=None):
        """items: [(model, text, vector)]. Returns the number of new entries."""
        with self.lock:
            new = 0
            for model, text, vec in items:
                k = key(model, text)
                if k in self.entries:
                    continue
                self.entries[k] = {"k": k, "model": model, "text": text, "v": encode(vec)}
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
                f.write(json.dumps({"k": e["k"], "model": e["model"], "text": e["text"], "v": e["v"]},
                                   ensure_ascii=False) + "\n")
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
    return keys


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
    p = sub.add_parser("import-cache")
    p.add_argument("cache")
    p.add_argument("logs", nargs="+")
    p.add_argument("--ollama", default=None, help="read model digest/version for the header (no embedding calls)")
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
    if a.cmd == "prune":
        return cmd_prune(c, a)
    if a.cmd == "verify":
        return cmd_verify(c, a)
    return 2


if __name__ == "__main__":
    sys.exit(main())
