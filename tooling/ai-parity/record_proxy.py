#!/usr/bin/env python3
"""Recording proxy for every model call the app makes (chat completions + embeddings).

    record_proxy.py --mode stub|forward|replay --log <payloads.raw.jsonl> [--port 13457]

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
  replay   chat completions are answered from the LLM CASSETTE (llm_cassette.py,
           cassettes/llm.jsonl: answers recorded from baseline forward runs). Key =
           sha256 of the normalised request; exact key first, then the context key
           (retrieved chunks / earlier answers masked). A miss is handled by --llm-miss:
             fail    (default, "parity mode") HTTP 500 to the app, and a record with the
                     closest recorded request and a unified diff of the two goes to
                     --llm-miss-log: the request this build sent is not one the baseline
                     sent, i.e. a behaviour difference
             record  relay to --upstream (max --max-concurrent in flight), append the
                     answer to the cassette and serve it
           Counters are in /__parity/stats under "llm".

Embeddings come from the embedding CASSETTE (cassette.py, committed at
cassettes/embeddings.jsonl): tests are fixed, so the same text always gets the same
vector and ollama is not called for a text already recorded. EMBED_MODE (env or
--embed-mode) selects cache (default: miss -> ollama + append), strict (miss -> HTTP
500 naming the text) or live (always ollama, compared with the cassette). Counters
(hits / misses / ollama calls / drift) are in /__parity/stats under "embed".

Control API (all under /__parity/)
  POST /__parity/step?name=<label>      tag subsequent records with <label>
  GET  /__parity/idle?quiet_ms=800&timeout_ms=120000
                                        block until nothing is in flight and nothing
                                        arrived for quiet_ms; returns counters
  GET  /__parity/stats                  counters (incl. embedding cassette hits/misses)
"""
import argparse
import collections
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
from parity_common import canonical, normalize_json, normalize_text, sha  # noqa: E402
import cassette as cassette_mod  # noqa: E402
import llm_cassette  # noqa: E402

STATE = {
    "step": "boot",
    "seq": 0,
    "inflight": 0,
    "last_activity": time.monotonic(),
    "counts": {},
}
LOCK = threading.Lock()
LOG_LOCK = threading.Lock()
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
    # per-message normalisation (newlines are real newlines here, not JSON escapes)
    seed = canonical(normalize_json(msgs))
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


# ───────────────────────────── embeddings (cassette) ─────────────────────────────
#
# EMBED_MODE (env, or --embed-mode):
#   cache   (default) hit -> vector from the cassette, ollama NOT called;
#           miss -> ollama, and the new (model, text, vector) is added to the cassette
#   strict  hit -> cassette; miss -> HTTP 500 naming the missing text (CI / offline)
#   live    always ollama; each vector is compared with the cassette (dimension +
#           cosine) and the drift is counted; the cassette is not modified

EMBED_STATS = {"requests": 0, "texts": 0, "hits": 0, "template_hits": 0, "misses": 0, "generated_misses": 0, "ollama_calls": 0, "ollama_texts": 0,
               "appended": 0, "strict_failures": 0, "live_compared": 0, "live_new": 0,
               "live_min_cosine": None, "live_drift": 0, "live_dim_mismatch": 0}
CASSETTE = None
MODEL_META = {}


def _embed_stat(**inc):
    with LOCK:
        for k, v in inc.items():
            EMBED_STATS[k] = EMBED_STATS[k] + v


def vector_digest(vectors):
    rounded = [[round(x, 6) for x in v] for v in vectors]
    return {"n": len(vectors), "dims": len(vectors[0]) if vectors else 0, "sha": sha(rounded)}


def _ollama_embed(model, texts, body):
    req = {"model": model, "input": texts}
    for opt in ("options", "truncate", "keep_alive", "dimensions"):
        if opt in body:
            req[opt] = body[opt]
    _embed_stat(ollama_calls=1, ollama_texts=len(texts))
    status, data = http_json(ARGS.ollama, "/api/embed", req, timeout=600)
    if status != 200:
        return status, data, None
    vecs = data.get("embeddings") or []
    if len(vecs) != len(texts):
        return 502, {"error": "ollama returned %d vectors for %d inputs" % (len(vecs), len(texts))}, None
    return 200, None, vecs


# Units (whole output / its lines) of recent LIVE model outputs, forward mode only, to
# recognise embedding inputs the model wrote itself (multi-query variants, HyDE passage).
# Stub outputs are deterministic and ARE persisted.
MODEL_UNITS = collections.deque(maxlen=5000)


def remember_output(content):
    if ARGS.mode == "forward" and isinstance(content, str) and content.strip():
        with LOCK:
            MODEL_UNITS.extend(cassette_mod.output_units(content))


def model_generated(text):
    body = cassette_mod.embed_body(text).strip()
    with LOCK:
        return bool(body) and body in MODEL_UNITS


def _model_meta(model):
    if model not in MODEL_META:
        MODEL_META[model] = cassette_mod.ollama_model_meta(ARGS.ollama, model)
    return {model: MODEL_META[model]}


def ollama_embed(body, legacy):
    """Return (status, response_json, digest)."""
    model = body.get("model")
    if legacy:
        texts = [body.get("prompt", "")]
    else:
        inp = body.get("input")
        texts = inp if isinstance(inp, list) else [inp if inp is not None else ""]
    found = [CASSETTE.lookup(model, t) for t in texts]
    vectors = [v for v, _ in found]
    missing = [i for i, v in enumerate(vectors) if v is None]
    _embed_stat(requests=1, texts=len(texts), hits=len(texts) - len(missing), misses=len(missing),
                template_hits=sum(1 for _, how in found if how == "template"))
    mode = ARGS.embed_mode
    if mode == "live":
        status, err, live = _ollama_embed(model, texts, body)
        if status != 200:
            return status, err, None
        for i, v in enumerate(live):
            rec = vectors[i]
            if rec is None:
                _embed_stat(live_new=1)
                continue
            _embed_stat(live_compared=1)
            if len(rec) != len(v):
                _embed_stat(live_dim_mismatch=1, live_drift=1)
                continue
            cs = cassette_mod.cosine(rec, v)
            with LOCK:
                m = EMBED_STATS["live_min_cosine"]
                EMBED_STATS["live_min_cosine"] = cs if m is None else min(m, cs)
            if cs < ARGS.live_min_cosine:
                _embed_stat(live_drift=1)
        vectors = live
    elif missing:
        if mode == "strict":
            _embed_stat(strict_failures=1)
            names = [texts[i][:200] for i in missing[:3]]
            msg = (f"embedding cassette miss (EMBED_MODE=strict): {len(missing)} text(s) not recorded "
                   f"for model {model}: " + " | ".join(repr(n) for n in names))
            sys.stderr.write("[proxy] " + msg + "\n")
            return 500, {"error": msg, "missing": [texts[i] for i in missing]}, None
        status, err, vecs = _ollama_embed(model, [texts[i] for i in missing], body)
        if status != 200:
            return status, err, None
        # Forward mode: a text the LIVE model just wrote (multi-query variants, HyDE
        # passage, ...) is new on every run by nature — serve it, never persist it.
        keep = [(j, i) for j, i in enumerate(missing) if not model_generated(texts[i])]
        _embed_stat(generated_misses=len(missing) - len(keep))
        added = CASSETTE.add([(model, texts[i], vecs[j]) for j, i in keep], _model_meta(model))
        _embed_stat(appended=added)
        # Serve what the cassette will serve next time (float32), so a miss run and a hit
        # run give the app identical vectors.
        for j, i in enumerate(missing):
            v = CASSETTE.lookup(model, texts[i])[0]
            vectors[i] = v if v is not None else [cassette_mod.shortest_f32(x) for x in vecs[j]]
    if legacy:
        resp = {"embedding": vectors[0]}
    else:
        resp = {"model": model, "embeddings": vectors, "total_duration": 0, "load_duration": 0,
                "prompt_eval_count": sum(max(1, len(t) // 4) for t in texts)}
    return 200, resp, vector_digest(vectors)  # hit/miss is NOT recorded: a cold and a warm run must log the same


# ───────────────────────────── LLM cassette (replay mode) ─────────────────────────────

LLM_STATS = {"requests": 0, "hits": 0, "context_hits": 0, "misses": 0, "recorded": 0, "upstream_calls": 0,
             "upstream_errors": 0}
LLM_CASSETTE = None


def _llm_stat(**inc):
    with LOCK:
        for k, v in inc.items():
            LLM_STATS[k] = LLM_STATS[k] + v


def replay_completion(body, answer, k):
    content = answer.get("content") or ""
    usage = answer.get("usage")
    if not usage:
        pt = max(1, sum(len(m.get("content") or "") for m in (body.get("messages") or [])
                        if isinstance(m.get("content"), str)) // 4)
        ct = max(1, len(content) // 4)
        usage = {"prompt_tokens": pt, "completion_tokens": ct, "total_tokens": pt + ct}
    return {"id": "chatcmpl-replay-" + k[:24], "object": "chat.completion", "created": 0,
            "model": answer.get("model") or body.get("model") or "replay",
            "choices": [{"index": 0, "message": {"role": "assistant", "content": content},
                         "finish_reason": answer.get("finish_reason") or "stop"}],
            "usage": usage}


def replay_stream(full):
    content = full["choices"][0]["message"]["content"]
    base = {"id": full["id"], "object": "chat.completion.chunk", "created": 0, "model": full["model"]}
    chunks = [dict(base, choices=[{"index": 0, "delta": {"role": "assistant", "content": content}, "finish_reason": None}]),
              dict(base, choices=[{"index": 0, "delta": {}, "finish_reason": full["choices"][0]["finish_reason"]}],
                   usage=full["usage"])]
    return "".join(f"data: {json.dumps(c)}\n\n" for c in chunks) + "data: [DONE]\n\n"


def write_miss(norm, ck, step):
    rep = LLM_CASSETTE.miss_report(norm, ck)
    rec = {"step": step, "closest": rep["closest"], "similarity": rep["similarity"], "diff": rep["diff"],
           "caller": next((m.get("content", "")[:100] for m in norm.get("messages") or [] if m.get("role") == "system"), "")}
    with LOG_LOCK:
        with open(ARGS.llm_miss_log, "a", encoding="utf-8") as f:
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")
    sys.stderr.write(f"[proxy] LLM cassette MISS (closest {rep['closest'] and rep['closest'][:12]}, "
                     f"similarity {rep['similarity']})\n")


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
                    "counts": dict(STATE["counts"]), "mode": ARGS.mode,
                    "embed": dict(EMBED_STATS, mode=ARGS.embed_mode, cassette=len(CASSETTE),
                                  cassette_path=CASSETTE.path),
                    "llm": (dict(LLM_STATS, miss_policy=ARGS.llm_miss, cassette=len(LLM_CASSETTE),
                                 cassette_path=LLM_CASSETTE.path) if LLM_CASSETTE is not None else None)}

    def _chat(self, p, body, raw):
        provider = "codex" if p.startswith("/codex/") else "openai"
        rec = {"kind": "chat", "provider": provider, "path": p, "request": body}
        if body is None:
            rec.update(status=400)
            write_record(rec)
            return self._send(400, {"error": {"message": "invalid json"}})
        stream = bool(body.get("stream"))
        if ARGS.mode == "replay" and provider == "openai":
            return self._replay(rec, body, stream)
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
        try:
            remember_output(data["choices"][0]["message"]["content"])
        except Exception:
            pass
        rec.update(status=status, response=data, upstream_ms=int((time.monotonic() - t0) * 1000),
                   queue_ms=int(waited * 1000))
        write_record(rec)
        code = status if status != 599 else 502
        return self._send(code, data)

    def _replay(self, rec, body, stream):
        _llm_stat(requests=1)
        answer, how, k, ck, norm = LLM_CASSETTE.lookup(body)
        if answer is None and ARGS.llm_miss == "record":
            with UPSTREAM_SEM:
                _llm_stat(upstream_calls=1)
                t0 = time.monotonic()
                fwd = dict(body, stream=False)
                fwd.pop("stream_options", None)
                status, data = http_json(ARGS.upstream, "/chat/completions", fwd, timeout=ARGS.upstream_timeout,
                                         headers={"Authorization": self.headers.get("Authorization", "Bearer not-needed")})
            answer = llm_cassette.response_of(data, (time.monotonic() - t0) * 1000) if status == 200 else None
            if answer is None:
                _llm_stat(upstream_errors=1)
                rec.update(status=status, response=data, llm="upstream-error")
                write_record(rec)
                return self._send(status if status != 599 else 502, data)
            if LLM_CASSETTE.add(body, answer, ARGS.llm_source, append_if_present=False):
                LLM_CASSETTE.save()
                _llm_stat(recorded=1)
            how = "recorded"
        if answer is None:
            _llm_stat(misses=1)
            write_miss(norm, ck, rec.get("step") or STATE["step"])
            msg = "parity proxy: LLM cassette miss (request not recorded from the baseline; see llm-misses.jsonl)"
            rec.update(status=500, response={"error": msg}, llm="miss")
            write_record(rec)
            return self._send(500, {"error": {"message": msg, "type": "llm_cassette_miss"}})
        if how == "exact":
            _llm_stat(hits=1)
        elif how == "context":
            _llm_stat(context_hits=1)
        # Simulated model latency: a fraction of what the baseline waited for this answer.
        # Some specs assert on timing (rag-stream: stages must stream with a >2 s gap
        # before the final console); an instant model breaks that, the real one never does.
        lat = answer.get("latency_ms")
        if lat and ARGS.llm_replay_latency > 0 and how != "recorded":
            time.sleep(min(lat * ARGS.llm_replay_latency, ARGS.llm_replay_latency_max_ms) / 1000.0)
        full = replay_completion(body, answer, k)
        # `llm` (exact/context/recorded) is kept OUT of the request/response fields that
        # compare.py diffs, like the embedding hit/miss counters.
        if stream:
            rec.update(status=200, response={"stream": True, "content": full["choices"][0]["message"]["content"]})
            write_record(rec)
            return self._send(200, replay_stream(full).encode(), ctype="text/event-stream")
        rec.update(status=200, response=full)
        write_record(rec)
        return self._send(200, full)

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
            remember_output("".join(content))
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
    global ARGS, UPSTREAM_SEM, CASSETTE, LLM_CASSETTE
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--mode", choices=["stub", "forward", "replay"], required=True)
    ap.add_argument("--log", required=True, help="JSONL file the records are appended to")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=13457)
    ap.add_argument("--upstream", default=os.environ.get("PARITY_UPSTREAM_LLM", "http://127.0.0.1:3457/v1"))
    ap.add_argument("--ollama", default=os.environ.get("PARITY_UPSTREAM_OLLAMA", "http://127.0.0.1:11434"))
    ap.add_argument("--max-concurrent", type=int, default=2, help="forward mode: max requests in flight upstream")
    ap.add_argument("--upstream-timeout", type=int, default=300)
    ap.add_argument("--cassette", default=cassette_mod.DEFAULT_PATH, help="embedding cassette (JSONL)")
    ap.add_argument("--embed-mode", default=os.environ.get("EMBED_MODE", "cache"), choices=["cache", "strict", "live"])
    ap.add_argument("--live-min-cosine", type=float, default=0.9999)
    ap.add_argument("--llm-cassette", default=llm_cassette.DEFAULT_PATH, help="replay mode: LLM cassette (JSONL)")
    ap.add_argument("--llm-miss", default=os.environ.get("LLM_MISS", "fail"), choices=["fail", "record"],
                    help="replay mode: what a request that is not in the LLM cassette gets")
    ap.add_argument("--llm-miss-log", default=None, help="replay mode: JSONL of misses (default: <log dir>/llm-misses.jsonl)")
    ap.add_argument("--llm-replay-latency", type=float,
                    default=float(os.environ.get("PARITY_LLM_REPLAY_LATENCY", "0.25")),
                    help="replay mode: sleep this fraction of the recorded upstream latency (0 = instant)")
    ap.add_argument("--llm-replay-latency-max-ms", type=int,
                    default=int(os.environ.get("PARITY_LLM_REPLAY_LATENCY_MAX_MS", "5000")))
    ap.add_argument("--llm-source", default=os.environ.get("PARITY_LLM_SOURCE", "e2e"),
                    help="record mode: source tag stored with new answers")
    ap.add_argument("--model-hint", default="claude-sonnet-5")
    ap.add_argument("--verbose", action="store_true")
    ARGS = ap.parse_args()
    UPSTREAM_SEM = threading.BoundedSemaphore(ARGS.max_concurrent)
    CASSETTE = cassette_mod.Cassette(ARGS.cassette)
    if ARGS.mode == "replay":
        LLM_CASSETTE = llm_cassette.LlmCassette(ARGS.llm_cassette)
        ARGS.llm_miss_log = ARGS.llm_miss_log or os.path.join(os.path.dirname(os.path.abspath(ARGS.log)), "llm-misses.jsonl")
        open(ARGS.llm_miss_log, "w").close()
    os.makedirs(os.path.dirname(os.path.abspath(ARGS.log)), exist_ok=True)
    srv = ThreadingHTTPServer((ARGS.host, ARGS.port), Handler)
    srv.daemon_threads = True
    print(f"[proxy] mode={ARGS.mode} listening on {ARGS.host}:{ARGS.port} log={ARGS.log} "
          f"embed={ARGS.embed_mode} cassette={len(CASSETTE)} upstream={ARGS.upstream if ARGS.mode == 'forward' else '-'}"
          + (f" llm-cassette={len(LLM_CASSETTE)} keys llm-miss={ARGS.llm_miss}" if LLM_CASSETTE is not None else ""), flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
