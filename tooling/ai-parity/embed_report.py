#!/usr/bin/env python3
"""Print the embedding-cassette counters of a proxy session (used by stack.sh down).

    embed_report.py '<json from /__parity/stats>' <out embed-stats.json>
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
