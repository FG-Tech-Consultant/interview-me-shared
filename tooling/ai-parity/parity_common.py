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

# Known nondeterminism of the APP itself (present in the c40dbcf baseline): the skill
# graph is seeded from SkillTaxonomySeedService.TAXONOMY, a Map.of(...) whose iteration
# order depends on a per-JVM random salt (java.util.ImmutableCollections.SALT32L). The
# LadybugDB node insertion order — and with it the scan order behind GraphRagService's
# "Relevant domains: a, b, c" and the order of its "Skills related to 'X': ..." lines —
# therefore changes on every boot of the same build. The SET of domains / related skills
# is deterministic; only the order is not, so the order is canonicalised (sorted) here.
GRAPH_DOMAINS_RE = re.compile(r"(?m)^Relevant domains: (.*)$")
GRAPH_RELATED_BLOCK_RE = re.compile(r"(?m)((?:^Skills related to '[^\n]*\n)+)")


# Same root cause (per-JVM Map.ofEntries order) in LinkedInPostDraftService.buildUserMessage:
# its "- key: value" variable lines come out in a different order on every boot.
POST_DRAFT_VARS_RE = re.compile(r"(Generate a LinkedIn post for the following published job\. Variables:\n)((?:- [^\n]*\n)+)")


def canonical_map_order(s: str) -> str:
    if "Variables:" in s:
        s = POST_DRAFT_VARS_RE.sub(lambda m: m.group(1) + "".join(sorted(m.group(2).splitlines(keepends=True))), s)
    return canonical_graph_context(s)


def canonical_graph_context(s: str) -> str:
    if "--- Graph Context ---" not in s:
        return s
    s = GRAPH_DOMAINS_RE.sub(lambda m: "Relevant domains: " + ", ".join(sorted(m.group(1).split(", "))), s)
    return GRAPH_RELATED_BLOCK_RE.sub(lambda m: "".join(sorted(m.group(1).splitlines(keepends=True))), s)


def normalize_text(s: str, replacements=None) -> str:
    """Strip run-volatile substrings from free text (prompts, answers, column values)."""
    global _TODAY
    if not isinstance(s, str):
        return s
    s = canonical_map_order(s)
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
    r"|[Ll]atenc(y|ies)|Ms$|_ms$|^ms$|millis|Millis|^ref$|^version$|^created$|^updated$|^expires?(In|_in)?$"
    r"|^sessionKey$|^etag$|^nonce$|^jti$|^requestId$|^traceId$)"
)
# Keys we want to keep even though they match the pattern above (they carry behaviour).
KEEP_KEYS = {"maxTokens", "max_tokens", "inputTokens", "outputTokens", "totalTokens", "tokensUsed",
             "promptTokens", "completionTokens", "prompt_tokens", "completion_tokens", "total_tokens",
             "input_tokens", "output_tokens", "tokens_used", "prompt_tokens_est", "templateHash",
             "promptTemplateHash", "prompt_hash", "contentId", "content_id"}


# Racy in the APP itself (c40dbcf): RagTrace keeps `truncated` as a mutable field shared by
# the bounded build (API debug response) and the full build (async durable audit); the
# save/restore around them races, so the flag flips between runs of the same build.
RACY_KEYS = {"truncated"}

# DB columns that are secrets or harness-volatile (masked in db dumps; null-ness is kept).
DB_VOLATILE = ("password", "password_hash", "secret", "client_secret", "salt", "encrypted", "private_key",
               "public_key", "jwk", "kid", "ciphertext", "iv", "api_key", "key_material", "token_hash", "user_agent",
               "ip", "ip_address", "visitor_ip", "last_login", "retry_after",
               # random RSA key per boot, random temp file name
               "public_key_pem", "private_key_envelope", "linkedin_pdf_path")


def _vol_tree(v):
    if isinstance(v, dict):
        return {k: _vol_tree(x) for k, x in v.items()}
    if isinstance(v, list):
        return [_vol_tree(x) for x in v]
    return _vol(v, "v")


def _vol(value, tag):
    if value is None or value == "" or value == []:
        return value
    return f"<{tag}>"


# Lists whose ORDER is app nondeterminism (graph scan order, see canonical_graph_context):
# rag_audit.trace.graph.{domains,mentionedSkills}. Sorted; the content still counts.
ORDER_INSENSITIVE_LIST_KEYS = {"domains", "mentionedSkills",
                               }
# Public profile: UserSkillRepository.findByProfileIdAndVisibilityAndDeletedAtIsNull has no
# ORDER BY; rows follow the join with the skill catalog, whose ids come from the
# Map.of-ordered taxonomy seed -> per-boot order. "skills" is compared as a set; SEO
# "keywords" is the FIRST 10 names of that unordered list, so even its membership varies:
# only its size is compared.
PREFIX_OF_UNORDERED_KEYS = {"keywords"}
# Lists of objects with that marker field, sorted for the same reason (public profile "skills").
ORDER_INSENSITIVE_OBJECT_LISTS = {"skills": "skillName"}


def normalize_json(obj, replacements=None, extra_volatile=()):
    """Recursively normalise a decoded JSON value."""
    if isinstance(obj, dict):
        out = {}
        for k, v in obj.items():
            if k in RACY_KEYS and not isinstance(v, (dict, list)):
                out[k] = "<racy>"
            elif (k not in KEEP_KEYS and VOLATILE_KEY_RE.search(k)) or k in extra_volatile:
                if isinstance(v, list) and any(isinstance(x, (dict, list)) for x in v):
                    out[k] = normalize_json(v, replacements, extra_volatile)   # list of objects
                else:
                    # scalar, list of scalars (ids) or a map of volatile values
                    # (e.g. stageLatencies: {"vector": 41, ...}): mask every leaf, keep shape
                    out[k] = _vol_tree(v)
            else:
                out[k] = normalize_json(v, replacements, extra_volatile)
                if k in ORDER_INSENSITIVE_LIST_KEYS and isinstance(out[k], list) \
                        and all(isinstance(x, str) for x in out[k]):
                    out[k] = sorted(out[k])
                if k in PREFIX_OF_UNORDERED_KEYS and isinstance(out[k], list):
                    out[k] = f"<{len(out[k])} items of an unordered list>"
                marker = ORDER_INSENSITIVE_OBJECT_LISTS.get(k)
                if marker and isinstance(out[k], list) and out[k] \
                        and all(isinstance(x, dict) and marker in x for x in out[k]):
                    out[k] = sorted(out[k], key=canonical)
        return out
    if isinstance(obj, list):
        return [normalize_json(v, replacements, extra_volatile) for v in obj]
    if isinstance(obj, str):
        # A JSON document stored as a string (e.g. visitor_chat_log.llm_request): normalise
        # its content, otherwise escaped newlines hide it from the text rules.
        st = obj.lstrip()
        if st[:1] in ("{", "[") and len(st) > 1:
            try:
                inner = json.loads(obj)
            except ValueError:
                inner = None
            if isinstance(inner, (dict, list)):
                return "json:" + canonical(normalize_json(inner, replacements, extra_volatile))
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
