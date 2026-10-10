"""Shared helpers for the ai-parity harness: canonical JSON, hashing and normalisation.

Normalisation removes values that legitimately differ between two runs of the SAME
code (uuids, timestamps, generated ids, latencies, random slugs) so that what is left
can be compared byte for byte. Anything not covered here is treated as behaviour.
"""
import datetime as _dt
import hashlib
import json
import re

UUID_RE = re.compile(r"\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b")
ISO_TS_RE = re.compile(r"\b\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?(Z|[+-]\d{2}:?\d{2})?\b")
JWT_RE = re.compile(r"\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b")
EPOCH_MS_RE = re.compile(r"\b1[6-9]\d{11}\b")  # epoch millis 2020..2033
STUB_ID_RE = re.compile(r"\bchatcmpl-[A-Za-z0-9_-]+\b")


def canonical(obj) -> str:
    return json.dumps(obj, sort_keys=True, ensure_ascii=False, separators=(",", ":"))


def sha(obj, n=16) -> str:
    data = obj if isinstance(obj, (bytes, bytearray)) else (obj if isinstance(obj, str) else canonical(obj)).encode()
    return hashlib.sha256(data).hexdigest()[:n]


def _today_tokens():
    now = _dt.datetime.now(_dt.timezone.utc)
    out = []
    for delta in (-1, 0, 1):
        d = (now + _dt.timedelta(days=delta)).date()
        out.append(d.isoformat())
        out.append(d.strftime("%d/%m/%Y"))
        out.append(d.strftime("%B %d, %Y").replace(" 0", " "))
        out.append(d.strftime("%B %-d, %Y"))
    return sorted(set(out), key=len, reverse=True)


_TODAY = None


def normalize_text(s: str, replacements=None) -> str:
    """Strip run-volatile substrings from free text (prompts, answers, column values)."""
    global _TODAY
    if not isinstance(s, str):
        return s
    if replacements:
        # longest first so a slug that contains another one is replaced whole
        for raw, token in sorted(replacements.items(), key=lambda kv: len(kv[0]), reverse=True):
            if raw and raw in s:
                s = s.replace(raw, token)
    s = JWT_RE.sub("<jwt>", s)
    s = UUID_RE.sub("<uuid>", s)
    s = ISO_TS_RE.sub("<ts>", s)
    s = STUB_ID_RE.sub("<completion-id>", s)
    s = EPOCH_MS_RE.sub("<epoch-ms>", s)
    if _TODAY is None:
        _TODAY = _today_tokens()
    for t in _TODAY:
        if t in s:
            s = s.replace(t, "<today>")
    return s


# Keys whose VALUES are run-volatile (ids, times, latencies, tokens). The key stays, so a
# value that appears/disappears (null vs non-null) is still visible as a difference.
VOLATILE_KEY_RE = re.compile(
    r"(^id$|Id$|_id$|^ids$|Ids$|_ids$|token$|Token$|_token$|At$|_at$|^ts$|Time$|_time$|^date$|Date$|_date$"
    r"|[Ll]atency|Ms$|_ms$|^ms$|millis|Millis|^ref$|^version$|^created$|^updated$|^expires?(In|_in)?$"
    r"|^sessionKey$|^etag$|^nonce$|^jti$|^requestId$|^traceId$)"
)
# Keys we want to keep even though they match the pattern above (they carry behaviour).
KEEP_KEYS = {"maxTokens", "max_tokens", "inputTokens", "outputTokens", "totalTokens", "tokensUsed",
             "promptTokens", "completionTokens", "prompt_tokens", "completion_tokens", "total_tokens",
             "input_tokens", "output_tokens", "tokens_used", "prompt_tokens_est", "templateHash",
             "promptTemplateHash", "prompt_hash", "contentId", "content_id"}


def _vol(value, tag):
    if value is None or value == "" or value == []:
        return value
    return f"<{tag}>"


def normalize_json(obj, replacements=None, extra_volatile=()):
    """Recursively normalise a decoded JSON value."""
    if isinstance(obj, dict):
        out = {}
        for k, v in obj.items():
            if (k not in KEEP_KEYS and VOLATILE_KEY_RE.search(k)) or k in extra_volatile:
                if isinstance(v, (dict, list)):
                    out[k] = normalize_json(v, replacements, extra_volatile)
                else:
                    out[k] = _vol(v, "v")
            else:
                out[k] = normalize_json(v, replacements, extra_volatile)
        return out
    if isinstance(obj, list):
        return [normalize_json(v, replacements, extra_volatile) for v in obj]
    if isinstance(obj, str):
        return normalize_text(obj, replacements)
    return obj


def read_jsonl(path):
    rows = []
    try:
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line:
                    rows.append(json.loads(line))
    except FileNotFoundError:
        pass
    return rows


def write_jsonl(path, rows):
    with open(path, "w", encoding="utf-8") as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")
