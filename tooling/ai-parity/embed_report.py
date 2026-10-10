#!/usr/bin/env python3
"""Print the embedding-cassette counters of a proxy session (used by stack.sh down).

    embed_report.py '<json from /__parity/stats>' <out embed-stats.json> [<out llm-stats.json>]

Also prints the LLM-cassette counters when the proxy ran in replay mode.
"""
import json
import sys

s = json.loads(sys.argv[1])
e = s.get("embed", {})
with open(sys.argv[2], "w", encoding="utf-8") as f:
    json.dump(e, f, indent=1)
line = (f"[stack] embeddings ({e.get('mode')}): requests={e.get('requests')} texts={e.get('texts')} "
        f"hits={e.get('hits')} (via template {e.get('template_hits')}) misses={e.get('misses')} (model-generated, not stored {e.get('generated_misses')}) ollama_calls={e.get('ollama_calls')} "
        f"appended={e.get('appended')} cassette={e.get('cassette')}")
if e.get("mode") == "strict":
    line += f" strict_failures={e.get('strict_failures')}"
if e.get("mode") == "live":
    line += (f" compared={e.get('live_compared')} new={e.get('live_new')} drift={e.get('live_drift')} "
             f"dim_mismatch={e.get('live_dim_mismatch')} min_cosine={e.get('live_min_cosine')}")
print(line)

l = s.get("llm")
if l and len(sys.argv) > 3:
    with open(sys.argv[3], "w", encoding="utf-8") as f:
        json.dump(l, f, indent=1)
    print(f"[stack] llm cassette (miss={l.get('miss_policy')}): requests={l.get('requests')} hits={l.get('hits')} "
          f"context_hits={l.get('context_hits')} misses={l.get('misses')} recorded={l.get('recorded')} "
          f"upstream_calls={l.get('upstream_calls')} cassette={l.get('cassette')}")
