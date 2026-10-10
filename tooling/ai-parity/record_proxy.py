#!/usr/bin/env python3
"""Recording proxy for every model call the app makes (chat completions + embeddings).

    record_proxy.py --mode stub|forward --log <payloads.raw.jsonl> [--port 13457]

The app under test is pointed at this proxy for BOTH model families:

  * OpenAI-compatible chat   OPENAI_BASE_URL = http://127.0.0.1:<port>/v1
                             CODEX_BASE_URL  = http://127.0.0.1:<port>/codex/v1
  * Ollama (embeddings, and ollama chat if a provider is switched to it)
                             OLLAMA_BASE_URL = http://127.0.0.1:<port>

Every request body (and the response, or a digest of it for vectors) is appended to
the --log file as one JSON line, tagged with the current *step* label that the
scenario driver sets through the control API. This is the raw material compare.py
diffs: if two builds send different prompts, messages, parameters or embedding inputs
for the same scripted flow, the logs differ.

Modes
  stub     chat completions get a deterministic canned answer derived from a hash of
           the (normalised) request. Structured callers get a minimal reply that their
           parser accepts (JSON for the JSON callers, [TAG:] markers for the tag
           callers, `[i]: score` lines for the re-ranker), so every caller takes its
           success path. No model is contacted.
  forward  chat completions are relayed to --upstream (the host claude-proxy), with at
           most --max-concurrent (default 2) requests in flight. /codex/* is never
           relayed (503) — it is not a service this harness may use.

Embeddings are always real (relayed to --ollama) but served through a content-keyed
cache (--embed-cache, shared across runs), so the same text always gets the same
vector. CPU float noise or batch-vs-single differences in ollama therefore cannot
change retrieval order between two runs.

Control API (all under /__parity/)
  POST /__parity/step?name=<label>      tag subsequent records with <label>
  GET  /__parity/idle?quiet_ms=800&timeout_ms=120000
                                        block until nothing is in flight and nothing
                                        arrived for quiet_ms; returns counters
  GET  /__parity/stats                  counters
"""
import argparse
import hashlib
import http.client
import json
import os
import re
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from parity_common import canonical, normalize_text, sha  # noqa: E402

STATE = {
    "step": "boot",
    "seq": 0,
    "inflight": 0,
    "last_activity": time.monotonic(),
    "counts": {},
}
LOCK = threading.Lock()
LOG_LOCK = threading.Lock()
CACHE_LOCK = threading.Lock()
EMBED_CACHE = {}
ARGS = None
UPSTREAM_SEM = None


# ───────────────────────────── stub answers ─────────────────────────────

def _messages(body):
    msgs = body.get("messages") or []
    system = "\n".join(m.get("content") or "" for m in msgs if m.get("role") == "system" and isinstance(m.get("content"), str))
    users = [m.get("content") or "" for m in msgs if m.get("role") == "user" and isinstance(m.get("content"), str)]
    return system, users, msgs


def _h(seed, n=8):
    return hashlib.sha256(seed.encode()).hexdigest()[:n]


def _pick(seed, options):
    return options[int(_h(seed, 8), 16) % len(options)]


COUNTRY_CURRENCY = {"BR": "BRL", "US": "USD", "GB": "GBP", "CA": "CAD", "DE": "EUR", "PT": "EUR", "IN": "INR",
                    "FR": "EUR", "ES": "EUR", "IT": "EUR", "NL": "EUR", "IE": "EUR", "AR": "ARS", "MX": "MXN"}


def stub_content(body):
    """Deterministic reply for one chat-completion request.

    The seed is the NORMALISED request (uuids/timestamps/today stripped), so the same
    scripted flow gets the same reply on every run while a changed prompt gets a
    different (but still well-formed) reply.
    """
    system, users, msgs = _messages(body)
    last_user = users[-1] if users else ""
    seed = normalize_text(canonical(msgs))
    tag = _h(seed)
    everything = system + "\n" + "\n".join(users)

    # RAG re-ranker: "[i] text" blocks -> "[i]: score" lines.
    if "relevance scoring system" in system:
        idx = [int(m) for m in re.findall(r"^\[(\d+)\] ", last_user, flags=re.M)]
        return "\n".join(f"[{i}]: {(int(_h(seed + str(i), 4), 16) % 101) / 10:.1f}" for i in idx) or "[0]: 5.0"

    # RAGAS judge prompts (JSON).
    if "atomic factual claims" in system:
        return json.dumps({"claims": [f"Claim one {tag}.", f"Claim two {tag}."]})
    if "decide whether a CONTEXT supports each CLAIM" in system:
        claims_part = last_user.split("CLAIMS:", 1)[-1]
        n = len(re.findall(r"^\[(\d+)\] ", claims_part, flags=re.M)) or 1
        return json.dumps({"verdicts": [{"index": i, "verdict": (i + 1) % 2, "reason": "stub"} for i in range(n)]})
    if "write the questions it most directly answers" in system:
        m = re.search(r"Write exactly (\d+) questions", last_user)
        n = int(m.group(1)) if m else 3
        return json.dumps({"questions": [f"Stub question {i + 1} {tag}?" for i in range(n)]})
    if "USEFUL for producing the reference answer" in system:
        n = len(re.findall(r"^\[(\d+)\] ", last_user, flags=re.M)) or 1
        return json.dumps({"verdicts": [{"index": i, "useful": 1 if i % 2 == 0 else 0} for i in range(n)]})
    if "how much of a REFERENCE ANSWER the CONTEXT covers" in system:
        return json.dumps({"verdicts": [{"claim": "stub claim a", "supported": 1}, {"claim": "stub claim b", "supported": 0}]})

    # Skill extraction (JSON array).
    if "skill extraction assistant" in system:
        return json.dumps([{"name": "Java", "category": "Programming Languages"},
                           {"name": "Spring Boot", "category": "Frameworks & Libraries"},
                           {"name": "Docker", "category": "Cloud & DevOps"}])

    # Salary suggestion (single-line JSON with bounds the validator accepts).
    if "compensation-data assistant" in system:
        cur = None
        m = re.search(r"Requested currency: ([A-Z]{3})", last_user)
        if m:
            cur = m.group(1)
        else:
            m = re.search(r"Location: ([A-Z]{2})", last_user)
            cur = COUNTRY_CURRENCY.get(m.group(1) if m else "", "USD")
        lo = 10000 + 500 * (int(tag[:2], 16) % 8)
        return json.dumps({"currency": cur, "min": lo, "max": lo + 5000,
                           "reasoning": f"Stub estimate {tag}."}, separators=(",", ":"))

    # Job posting generator ([TAG] sections).
    if "[DESCRIPTION]" in everything and "[SUGGESTED_SKILLS" in everything:
        return ("[DESCRIPTION]\nStub job description " + tag + ".\n[/DESCRIPTION]\n"
                "[REQUIREMENTS]\n- Requirement A\n- Requirement B\n[/REQUIREMENTS]\n"
                "[BENEFITS]\n- Benefit A\n- Benefit B\n[/BENEFITS]\n"
                "[SUGGESTED_SKILLS:Java,Spring Boot,PostgreSQL]\n[NICE_TO_HAVE:Kafka,AWS]\n")

    # LinkedIn profile scorer (JSON with sections).
    if "LINKEDIN_PROFILE_SCORER" in everything or '"would_interview"' in everything:
        sections = ["HEADLINE", "ABOUT", "EXPERIENCE", "EDUCATION", "SKILLS", "RECOMMENDATIONS", "OTHER"]
        return json.dumps({
            "module": "LINKEDIN_PROFILE_SCORER",
            "ten_second_impression": f"Stub impression {tag}.",
            "would_interview": ["Clear backend focus"], "would_skip": ["Few metrics"],
            "sections": [{"sectionName": s, "score": 40 + 5 * i, "explanation": f"Stub explanation {s}.",
                          "suggestion": f"Stub suggestion {s}.", "severity": "medium"} for i, s in enumerate(sections)],
            "scores": {"clarity": 7, "perceived_seniority": 7, "role_fit": 6, "keyword_coverage": 6,
                       "linkedin_strength": 6, "intl_competitiveness": 6, "scannability": 7, "overall": 6.4},
            "overallScore": 64,
            "action_plan": {"today": ["a"], "7_day": ["b"], "30_day": ["c"]},
            "gaps": [], "needs_from_user": []})

    # LinkedIn per-section extra suggestions.
    if '"suggestions"' in everything and "NEW, concrete, actionable improvement suggestions" in everything:
        m = re.search(r"Generate (\d+) NEW", everything)
        n = int(m.group(1)) if m else 3
        return json.dumps({"suggestions": [f"Stub suggestion {i + 1} {tag}." for i in range(n)]})

    # LinkedIn inbound-message reply draft.
    if "Categorize it as one of: RECRUITER" in everything:
        return json.dumps({"category": "RECRUITER", "suggestedReply": f"Thanks for reaching out. Stub reply {tag}."})

    # Application LinkedIn PDF extraction ([TAG] markers).
    if "Extract structured data from this LinkedIn profile" in everything:
        return ("[NAME:Stub Candidate]\n[HEADLINE:Senior Engineer]\n[SKILLS:Java,Spring Boot]\n"
                f"[SUMMARY:Stub summary {tag}.]\n")

    # AI-guided application chat ([PHASE:] markers).
    if "[PHASE:greeting|collecting_name" in system:
        n_user = len(users)
        phases = ["greeting", "collecting_name", "collecting_email", "collecting_experience", "scoring"]
        phase = phases[min(n_user - 1, len(phases) - 1)] if n_user else "greeting"
        extra = ""
        if n_user >= 2:
            extra += "[NAME:Stub Applicant]"
        if n_user >= 3:
            extra += "[EMAIL:stub.applicant@example.test]"
        if n_user >= 4:
            extra += "[SKILLS:Java,Spring Boot][SUMMARY:Stub applicant summary.][FIT_SCORE:70]"
        return f"Stub application reply {tag}.\n[PHASE:{phase}]{extra}"

    # Job-fit chat ([FIT_SCORE:] markers, required or after 2 exchanges).
    if "[FIT_SCORE:XX]" in system:
        text = f"Stub fit answer {tag}."
        if "REQUIRED on this response" in system or len(users) >= 2:
            score = 50 + int(tag[:2], 16) % 40
            text += f"\n[FIT_SCORE:{score}][MATCHED:Java,Spring Boot][GAPS:Kubernetes][RECOMMENDATION:Stub recommendation {tag}.]"
        return text

    # Query expansion (numbered lines), HyDE passage, contextual compression.
    if "numbered 1-3" in system:
        return f"1. stub query a {tag}\n2. stub query b {tag}\n3. stub query c {tag}"

    # Generic JSON request we do not know: an empty object keeps lenient parsers alive.
    if re.search(r"Respond with ONLY a JSON object|Return ONLY a JSON|Reply with ONLY this JSON", everything):
        return "{}"

    # Everything else (visitor chat answers, post drafts, HyDE, compression, probes).
    return f"Stub answer {tag}. The profile shows relevant experience."


def stub_completion(body):
    content = stub_content(body)
    prompt_chars = sum(len(m.get("content") or "") for m in (body.get("messages") or []) if isinstance(m.get("content"), str))
    pt = max(1, prompt_chars // 4)
    ct = max(1, len(content) // 4)
    return {
        "id": "chatcmpl-stub-" + _h(content + str(pt), 12),
        "object": "chat.completion",
        "created": 0,
        "model": body.get("model") or "stub",
        "choices": [{"index": 0, "message": {"role": "assistant", "content": content}, "finish_reason": "stop"}],
        "usage": {"prompt_tokens": pt, "completion_tokens": ct, "total_tokens": pt + ct},
    }


def stub_stream_chunks(body):
    full = stub_completion(body)
    content = full["choices"][0]["message"]["content"]
    base = {"id": full["id"], "object": "chat.completion.chunk", "created": 0, "model": full["model"]}
    chunks = [
        dict(base, choices=[{"index": 0, "delta": {"role": "assistant", "content": content}, "finish_reason": None}]),
        dict(base, choices=[{"index": 0, "delta": {}, "finish_reason": "stop"}], usage=full["usage"]),
    ]
    return "".join(f"data: {json.dumps(c)}\n\n" for c in chunks) + "data: [DONE]\n\n", content


def stub_ollama_chat(body):
    as_openai = {"messages": body.get("messages") or [{"role": "user", "content": body.get("prompt", "")}]}
    content = stub_content(as_openai)
    if body.get("messages") is not None:
        return {"model": body.get("model"), "created_at": "1970-01-01T00:00:00Z",
                "message": {"role": "assistant", "content": content}, "done": True,
                "prompt_eval_count": 1, "eval_count": max(1, len(content) // 4)}
    return {"model": body.get("model"), "created_at": "1970-01-01T00:00:00Z", "response": content, "done": True,
            "prompt_eval_count": 1, "eval_count": max(1, len(content) // 4)}


# ───────────────────────────── embeddings cache ─────────────────────────────

def _cache_key(model, text):
    return hashlib.sha256((str(model) + "\x00" + text).encode()).hexdigest()


def load_cache(path):
    if not path or not os.path.exists(path):
        return
    with open(path, encoding="utf-8") as f:
        for line in f:
            try:
                r = json.loads(line)
                EMBED_CACHE[r["k"]] = r["v"]
            except Exception:
                continue


def store_cache(path, items):
    if not path:
        return
    with CACHE_LOCK:
        with open(path, "a", encoding="utf-8") as f:
            for k, v in items:
                if k not in EMBED_CACHE:
                    EMBED_CACHE[k] = v
                    f.write(json.dumps({"k": k, "v": v}) + "\n")


def vector_digest(vectors):
    rounded = [[round(x, 6) for x in v] for v in vectors]
    return {"n": len(vectors), "dims": len(vectors[0]) if vectors else 0, "sha": sha(rounded)}


def ollama_embed(body, legacy):
    """Return (status, response_json, digest). Inputs served from cache when possible."""
    model = body.get("model")
    if legacy:
        texts = [body.get("prompt", "")]
    else:
        inp = body.get("input")
        texts = inp if isinstance(inp, list) else [inp if inp is not None else ""]
    keys = [_cache_key(model, t) for t in texts]
    missing = [i for i, k in enumerate(keys) if k not in EMBED_CACHE]
    if missing:
        req = {"model": model, "input": [texts[i] for i in missing]}
        for opt in ("options", "truncate", "keep_alive", "dimensions"):
            if opt in body:
                req[opt] = body[opt]
        status, data = http_json(ARGS.ollama, "/api/embed", req, timeout=600)
        if status != 200:
            return status, data, None
        vecs = data.get("embeddings") or []
        if len(vecs) != len(missing):
            return 502, {"error": "ollama returned %d vectors for %d inputs" % (len(vecs), len(missing))}, None
        store_cache(ARGS.embed_cache, [(keys[i], vecs[j]) for j, i in enumerate(missing)])
    vectors = [EMBED_CACHE[k] for k in keys]
    if legacy:
        resp = {"embedding": vectors[0]}
    else:
        resp = {"model": model, "embeddings": vectors, "total_duration": 0, "load_duration": 0,
                "prompt_eval_count": sum(max(1, len(t) // 4) for t in texts)}
    return 200, resp, dict(vector_digest(vectors), cache_hits=len(texts) - len(missing))


# ───────────────────────────── upstream helpers ─────────────────────────────

def http_json(base, path, body, timeout=300, headers=None):
    u = urllib.parse.urlparse(base)
    conn_cls = http.client.HTTPSConnection if u.scheme == "https" else http.client.HTTPConnection
    conn = conn_cls(u.hostname, u.port or (443 if u.scheme == "https" else 80), timeout=timeout)
    full = (u.path.rstrip("/") + path) if path else u.path
    h = {"Content-Type": "application/json"}
    if headers:
        h.update(headers)
    try:
        conn.request("POST", full, body=json.dumps(body).encode(), headers=h)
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


def write_record(rec):
    with LOCK:
        STATE["seq"] += 1
        rec["seq"] = STATE["seq"]
        rec["step"] = STATE["step"]
        STATE["counts"][rec["kind"]] = STATE["counts"].get(rec["kind"], 0) + 1
    with LOG_LOCK:
        with open(ARGS.log, "a", encoding="utf-8") as f:
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "ai-parity-proxy/1"

    def log_message(self, fmt, *a):
        if ARGS.verbose:
            sys.stderr.write("[proxy] " + (fmt % a) + "\n")

    # ── plumbing ──
    def _send(self, status, obj, ctype="application/json"):
        data = obj if isinstance(obj, (bytes, bytearray)) else (json.dumps(obj).encode() if ctype == "application/json" else str(obj).encode())
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _body(self):
        if "chunked" in (self.headers.get("Transfer-Encoding") or "").lower():
            parts = []
            while True:
                size_line = self.rfile.readline().strip()
                size = int(size_line.split(b";")[0] or b"0", 16)
                if size == 0:
                    while self.rfile.readline() not in (b"\r\n", b"\n", b""):
                        pass  # trailers
                    break
                parts.append(self.rfile.read(size))
                self.rfile.readline()  # CRLF after each chunk
            raw = b"".join(parts)
        else:
            n = int(self.headers.get("Content-Length") or 0)
            raw = self.rfile.read(n) if n else b""
        try:
            return raw, json.loads(raw.decode() or "null")
        except Exception:
            return raw, None

    def _enter(self):
        with LOCK:
            STATE["inflight"] += 1
            STATE["last_activity"] = time.monotonic()

    def _leave(self):
        with LOCK:
            STATE["inflight"] -= 1
            STATE["last_activity"] = time.monotonic()

    # ── verbs ──
    def do_HEAD(self):
        # LlmHealthIndicator HEADs the base URL; any < 500 means reachable.
        self.send_response(200)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_GET(self):
        path = urllib.parse.urlparse(self.path)
        if path.path.startswith("/__parity/"):
            return self._control(path)
        if path.path in ("/v1/models", "/codex/v1/models"):
            return self._send(200, {"object": "list", "data": [{"id": ARGS.model_hint, "object": "model"}]})
        if path.path in ("/api/tags", "/api/version"):
            return self._send(200, {"models": [], "version": "parity-proxy"})
        return self._send(200, {"status": "ok"})

    def do_POST(self):
        path = urllib.parse.urlparse(self.path)
        if path.path.startswith("/__parity/"):
            return self._control(path)
        raw, body = self._body()
        self._enter()
        try:
            if path.path.endswith("/chat/completions"):
                return self._chat(path.path, body, raw)
            if path.path in ("/api/embed", "/api/embeddings"):
                return self._embed(path.path, body)
            if path.path in ("/api/chat", "/api/generate"):
                return self._ollama_chat(path.path, body, raw)
            write_record({"kind": "other", "path": path.path, "request": body, "status": 404})
            return self._send(404, {"error": f"parity proxy: unsupported path {path.path}"})
        finally:
            self._leave()

    # ── handlers ──
    def _control(self, path):
        q = urllib.parse.parse_qs(path.query)
        if path.path == "/__parity/step":
            name = (q.get("name") or ["unnamed"])[0]
            with LOCK:
                STATE["step"] = name
            return self._send(200, {"step": name})
        if path.path == "/__parity/idle":
            quiet = int((q.get("quiet_ms") or ["800"])[0]) / 1000.0
            timeout = int((q.get("timeout_ms") or ["120000"])[0]) / 1000.0
            deadline = time.monotonic() + timeout
            while True:
                with LOCK:
                    idle = STATE["inflight"] == 0 and time.monotonic() - STATE["last_activity"] >= quiet
                if idle:
                    break
                if time.monotonic() > deadline:
                    return self._send(504, dict(self._stats(), idle=False))
                time.sleep(0.05)
            return self._send(200, dict(self._stats(), idle=True))
        if path.path == "/__parity/stats":
            return self._send(200, self._stats())
        return self._send(404, {"error": "unknown control path"})

    def _stats(self):
        with LOCK:
            return {"step": STATE["step"], "seq": STATE["seq"], "inflight": STATE["inflight"],
                    "counts": dict(STATE["counts"]), "embedCache": len(EMBED_CACHE), "mode": ARGS.mode}

    def _chat(self, p, body, raw):
        provider = "codex" if p.startswith("/codex/") else "openai"
        rec = {"kind": "chat", "provider": provider, "path": p, "request": body}
        if body is None:
            rec.update(status=400)
            write_record(rec)
            return self._send(400, {"error": {"message": "invalid json"}})
        stream = bool(body.get("stream"))
        if ARGS.mode == "stub":
            if stream:
                payload, content = stub_stream_chunks(body)
                rec.update(status=200, response={"stream": True, "content": content})
                write_record(rec)
                return self._send(200, payload.encode(), ctype="text/event-stream")
            resp = stub_completion(body)
            rec.update(status=200, response=resp)
            write_record(rec)
            return self._send(200, resp)
        # forward mode
        if provider == "codex":
            rec.update(status=503, response={"error": "codex upstream is not used by the parity harness"})
            write_record(rec)
            return self._send(503, {"error": {"message": "codex upstream disabled in parity harness"}})
        t0 = time.monotonic()
        with UPSTREAM_SEM:
            waited = time.monotonic() - t0
            if stream:
                return self._relay_stream(rec, raw, waited)
            status, data = http_json(ARGS.upstream, "/chat/completions", body, timeout=ARGS.upstream_timeout,
                                     headers={"Authorization": self.headers.get("Authorization", "Bearer not-needed")})
        rec.update(status=status, response=data, upstream_ms=int((time.monotonic() - t0) * 1000),
                   queue_ms=int(waited * 1000))
        write_record(rec)
        code = status if status != 599 else 502
        return self._send(code, data)

    def _relay_stream(self, rec, raw, waited):
        u = urllib.parse.urlparse(ARGS.upstream)
        conn = http.client.HTTPConnection(u.hostname, u.port or 80, timeout=ARGS.upstream_timeout)
        t0 = time.monotonic()
        try:
            conn.request("POST", u.path.rstrip("/") + "/chat/completions", body=raw,
                         headers={"Content-Type": "application/json",
                                  "Authorization": self.headers.get("Authorization", "Bearer not-needed")})
            r = conn.getresponse()
            self.send_response(r.status)
            self.send_header("Content-Type", r.getheader("Content-Type", "text/event-stream"))
            self.send_header("Transfer-Encoding", "chunked")
            self.end_headers()
            captured = []
            while True:
                chunk = r.read1(65536) if hasattr(r, "read1") else r.read(65536)
                if not chunk:
                    break
                captured.append(chunk)
                self.wfile.write(b"%x\r\n%s\r\n" % (len(chunk), chunk))
                self.wfile.flush()
            self.wfile.write(b"0\r\n\r\n")
            text = b"".join(captured).decode(errors="replace")
            content = []
            for line in text.splitlines():
                if line.startswith("data: ") and line[6:].strip() not in ("", "[DONE]"):
                    try:
                        d = json.loads(line[6:])
                        for c in d.get("choices") or []:
                            content.append((c.get("delta") or {}).get("content") or "")
                    except Exception:
                        pass
            rec.update(status=r.status, response={"stream": True, "content": "".join(content)},
                       upstream_ms=int((time.monotonic() - t0) * 1000), queue_ms=int(waited * 1000))
        except Exception as e:
            rec.update(status=599, response={"error": str(e)})
        finally:
            conn.close()
            write_record(rec)

    def _embed(self, p, body):
        rec = {"kind": "embed", "path": p, "request": body}
        if body is None:
            rec.update(status=400)
            write_record(rec)
            return self._send(400, {"error": "invalid json"})
        status, resp, digest = ollama_embed(body, legacy=(p == "/api/embeddings"))
        rec.update(status=status, response=digest if status == 200 else resp)
        write_record(rec)
        return self._send(status if status != 599 else 502, resp)

    def _ollama_chat(self, p, body, raw):
        rec = {"kind": "ollama-chat", "path": p, "request": body}
        if body is None:
            rec.update(status=400)
            write_record(rec)
            return self._send(400, {"error": "invalid json"})
        if ARGS.mode == "stub":
            resp = stub_ollama_chat(body)
            rec.update(status=200, response=resp)
            write_record(rec)
            return self._send(200, resp)
        with UPSTREAM_SEM:
            status, data = http_json(ARGS.ollama, p, body, timeout=ARGS.upstream_timeout)
        rec.update(status=status, response=data)
        write_record(rec)
        return self._send(status if status != 599 else 502, data)


def main():
    global ARGS, UPSTREAM_SEM
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--mode", choices=["stub", "forward"], required=True)
    ap.add_argument("--log", required=True, help="JSONL file the records are appended to")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=13457)
    ap.add_argument("--upstream", default=os.environ.get("PARITY_UPSTREAM_LLM", "http://127.0.0.1:3457/v1"))
    ap.add_argument("--ollama", default=os.environ.get("PARITY_UPSTREAM_OLLAMA", "http://127.0.0.1:11434"))
    ap.add_argument("--max-concurrent", type=int, default=2, help="forward mode: max requests in flight upstream")
    ap.add_argument("--upstream-timeout", type=int, default=300)
    ap.add_argument("--embed-cache", default=None, help="JSONL embedding cache shared across runs")
    ap.add_argument("--model-hint", default="claude-sonnet-5")
    ap.add_argument("--verbose", action="store_true")
    ARGS = ap.parse_args()
    UPSTREAM_SEM = threading.BoundedSemaphore(ARGS.max_concurrent)
    load_cache(ARGS.embed_cache)
    os.makedirs(os.path.dirname(os.path.abspath(ARGS.log)), exist_ok=True)
    srv = ThreadingHTTPServer((ARGS.host, ARGS.port), Handler)
    srv.daemon_threads = True
    print(f"[proxy] mode={ARGS.mode} listening on {ARGS.host}:{ARGS.port} log={ARGS.log} "
          f"embedCache={len(EMBED_CACHE)} upstream={ARGS.upstream if ARGS.mode == 'forward' else '-'}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
