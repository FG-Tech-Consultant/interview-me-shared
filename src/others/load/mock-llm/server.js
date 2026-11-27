#!/usr/bin/env node
/**
 * Mock OpenAI-compatible chat endpoint for load-testing the app WITHOUT the
 * CLI-backed proxies (claude-proxy / codex-proxy hang at ~6 concurrent calls
 * and burn Max-plan quota). Unbounded concurrency, configurable latency, no deps.
 *
 *   PORT=3459 DELAY_MIN_MS=6000 DELAY_MAX_MS=12000 node server.js
 *
 * Point DEV at it:  IM_OPENAI_BASE_URL=http://host.docker.internal:3459/v1
 * (UFW must admit the DEV bridge 172.19.0.0/16 on the port — see README.)
 *
 * GET /stats → {inflight, peakInflight, totalReqs, totalErrs, p50, p90, p99}
 */
'use strict';
const http = require('http');

const PORT = Number(process.env.PORT || 3459);
const DELAY_MIN = Number(process.env.DELAY_MIN_MS || 6000);
const DELAY_MAX = Number(process.env.DELAY_MAX_MS || 12000);
const MODEL = process.env.MODEL || 'mock-sonnet';

const ANSWERS = [
  'Fernando Gomes é Tech Lead e Senior Software Engineer com mais de 16 anos de experiência, com foco atual em FinTech, pagamentos e plataformas cloud-native. O núcleo técnico dele é Java, Spring e arquitetura de software, com mensageria em Kafka e RabbitMQ e orquestração em Kubernetes. Ao longo da carreira atuou como desenvolvedor, arquiteto, Tech Lead e CTO, passando por empresas de gestão documental, marketplaces e fintechs. Posso detalhar alguma dessas experiências, se for útil.',
  'Estou focado em ajudar você a conhecer o perfil profissional deste candidato. Pode perguntar algo sobre a experiência, habilidades ou carreira dele?',
  'O perfil documenta uma modernização de plataforma legada de dez anos, migrando de Java 11 para Java 21 e de Spring Boot 2.2 para 3.5, com redução de cerca de 70% nos tickets de suporte e 90% nos incidentes críticos. Não há detalhes das dificuldades técnicas específicas enfrentadas durante essa migração — o perfil registra o resultado, não o passo a passo. Posso falar sobre as tecnologias envolvidas ou sobre outras experiências dele com Spring, se ajudar.',
  'Não tenho essa informação no perfil dele — o que consta é a trajetória profissional, as tecnologias usadas em cada experiência e os resultados documentados. Posso te contar sobre a experiência em FinTech, liderança técnica ou arquitetura de sistemas, se for do seu interesse.',
];

let inflight = 0, peak = 0, total = 0, errs = 0;
const lat = [];

function pct(arr, p) {
  if (!arr.length) return 0;
  const s = [...arr].sort((a, b) => a - b);
  return s[Math.min(s.length - 1, Math.floor(p * s.length))];
}

function json(res, code, body) {
  const s = JSON.stringify(body);
  res.writeHead(code, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(s) });
  res.end(s);
}

const server = http.createServer((req, res) => {
  if (req.method === 'GET' && req.url === '/stats') {
    return json(res, 200, { inflight, peakInflight: peak, totalReqs: total, totalErrs: errs,
      p50: pct(lat, 0.5), p90: pct(lat, 0.9), p99: pct(lat, 0.99) });
  }
  if (req.method === 'GET' && req.url.endsWith('/models')) {
    return json(res, 200, { object: 'list', data: [{ id: MODEL, object: 'model' }] });
  }
  if (req.method !== 'POST' || !req.url.endsWith('/chat/completions')) {
    return json(res, 404, { error: 'not found' });
  }
  let body = '';
  req.on('data', (c) => { body += c; });
  req.on('end', () => {
    let parsed;
    try { parsed = JSON.parse(body); } catch { errs++; return json(res, 400, { error: 'bad json' }); }
    inflight++; total++; peak = Math.max(peak, inflight);
    const t0 = Date.now();
    const inputTokens = Math.round(body.length / 4);
    const answer = ANSWERS[total % ANSWERS.length];
    const delay = DELAY_MIN + Math.random() * (DELAY_MAX - DELAY_MIN);
    const timer = setTimeout(() => {
      inflight--; lat.push(Date.now() - t0); if (lat.length > 5000) lat.shift();
      json(res, 200, {
        id: 'chatcmpl-mock-' + total, object: 'chat.completion', created: Math.floor(Date.now() / 1000),
        model: parsed.model || MODEL,
        choices: [{ index: 0, message: { role: 'assistant', content: answer }, finish_reason: 'stop' }],
        usage: { prompt_tokens: inputTokens, completion_tokens: Math.round(answer.length / 4), total_tokens: inputTokens + Math.round(answer.length / 4) },
      });
    }, delay);
    // res 'close' before end = client went away (req 'close' also fires after the body is read — not usable)
    res.on('close', () => { if (!res.writableEnded) { clearTimeout(timer); inflight--; errs++; } });
  });
});

server.keepAliveTimeout = 65000;
server.listen(PORT, '0.0.0.0', () => console.log(`mock-llm listening on :${PORT} delay=${DELAY_MIN}-${DELAY_MAX}ms`));
