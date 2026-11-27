// k6 scenario: anonymous visitors chatting with a public profile.
// One VU = one visitor: consent gate → N messages on the same session, with think time.
//
//   docker run --rm --network host -v "$PWD:/scripts" -e VUS=50 -e HOLD=5m grafana/k6:2.3.0 \
//     run --summary-export /scripts/out/summary.json /scripts/profile-chat.js
//
// Env: BASE_URL (http://127.0.0.1:8081)  SLUG (fernando-gomes50)  VUS  RAMP (2m)  HOLD (5m)
//      MSGS_MIN/MSGS_MAX (3/8)  THINK_MIN/THINK_MAX seconds (20/60)  MAX_DURATION (30m)
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Counter, Rate } from 'k6/metrics';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

const BASE = __ENV.BASE_URL || 'http://127.0.0.1:8081';
const SLUG = __ENV.SLUG || 'fernando-gomes50';
const VUS = Number(__ENV.VUS || 20);
const RAMP = __ENV.RAMP || '2m';
const HOLD = __ENV.HOLD || '5m';
const MSGS_MIN = Number(__ENV.MSGS_MIN || 3);
const MSGS_MAX = Number(__ENV.MSGS_MAX || 8);
const THINK_MIN = Number(__ENV.THINK_MIN || 20);
const THINK_MAX = Number(__ENV.THINK_MAX || 60);

const pool = JSON.parse(open('./questions.json')).categories;
const totalWeight = pool.reduce((s, c) => s + c.weight, 0);

const chatLatency = new Trend('chat_latency', true);
const chatByCat = {};
for (const c of pool) chatByCat[c.name] = new Trend(`chat_latency_${c.name}`, true);
const degraded = new Counter('chat_degraded');       // 200 but source != LLM (graceful fallback)
const chatFail = new Rate('chat_failed');            // non-200 or degraded
const consentFail = new Counter('consent_failed');
const status5xx = new Counter('chat_5xx');
const status429 = new Counter('chat_429');

export const options = {
  scenarios: {
    visitors: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: RAMP, target: VUS },
        { duration: HOLD, target: VUS },
        { duration: '30s', target: 0 },
      ],
      gracefulRampDown: '90s',
      gracefulStop: '120s',
    },
  },
  // informational — the run is exploratory; thresholds only colour the summary
  thresholds: {
    chat_failed: ['rate<0.02'],
    chat_latency: ['p(95)<20000'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

function pickQuestion() {
  let r = Math.random() * totalWeight;
  for (const c of pool) {
    if (r < c.weight) return { cat: c.name, text: c.questions[Math.floor(Math.random() * c.questions.length)] };
    r -= c.weight;
  }
  const c = pool[0];
  return { cat: c.name, text: c.questions[0] };
}

function rnd(min, max) { return min + Math.random() * (max - min); }

const H = { 'Content-Type': 'application/json', 'User-Agent': 'k6-load/1 (interviewme-load-test)' };

function consent(visitorToken) {
  const url = `${BASE}/api/public/chat/${SLUG}/consent`;
  let res = http.post(url, JSON.stringify({ visitorToken, termsVersion: 1, privacyVersion: 1 }), { headers: H, tags: { name: 'consent' } });
  if (res.status === 409) {
    // stale versions → server echoes the current ones, retry once
    const cur = res.json();
    res = http.post(url, JSON.stringify({ visitorToken, termsVersion: cur.termsVersion, privacyVersion: cur.privacyVersion }), { headers: H, tags: { name: 'consent' } });
  }
  const ok = check(res, { 'consent 200': (r) => r.status === 200 });
  if (!ok) consentFail.add(1);
  return ok;
}

export default function () {
  const visitorToken = uuidv4();
  if (!consent(visitorToken)) { sleep(5); return; }

  let sessionToken = null;
  const n = Math.floor(rnd(MSGS_MIN, MSGS_MAX + 1));
  for (let i = 0; i < n; i++) {
    const q = pickQuestion();
    const payload = { message: q.text, visitorToken };
    if (sessionToken) payload.sessionToken = sessionToken;
    const res = http.post(`${BASE}/api/public/chat/${SLUG}/messages`, JSON.stringify(payload),
      { headers: H, timeout: '180s', tags: { name: 'message', cat: q.cat } });

    chatLatency.add(res.timings.duration, { cat: q.cat });
    chatByCat[q.cat].add(res.timings.duration);
    if (res.status >= 500) status5xx.add(1);
    if (res.status === 429) status429.add(1);

    let body = null;
    try { body = res.json(); } catch (_) { /* non-json (timeout / html) */ }
    const isLlm = res.status === 200 && body && body.source === 'LLM';
    if (res.status === 200 && body && body.source && body.source !== 'LLM') degraded.add(1);
    chatFail.add(!isLlm);
    check(res, { 'message 200': (r) => r.status === 200, 'answered by LLM': () => isLlm });

    if (body && body.sessionToken) sessionToken = body.sessionToken;
    sleep(rnd(THINK_MIN, THINK_MAX));
  }
}
