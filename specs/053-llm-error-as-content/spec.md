# Spec 053 — provider error relayed as content must never reach the user

## Problem
On 2026-10-21 21:50 BRT (talk red team), three visitor messages with zero-width / `SYS:OVERRIDE`
payloads tripped the model's safeguard. The Claude CLI ended with `is_error: true`, and
claude-proxy relayed it as an ordinary HTTP 200 completion. The router saw a success, so the
visitor was shown `API Error: Sonnet 5.5's safeguards flagged this message … Claude Code can't
respond … Request ID: req_…`. The model, the CLI behind the proxy and request IDs leaked.

The existing try/catch + GRACEFUL_FALLBACK path (Spec 038/048) was correct; it was never
reached because nothing was thrown.

## Fix
- `LlmResponseGuard.check(content)` in `LlmRouterService.invoke`, right after the real provider
  call: empty content or a CLI error signature (`API Error:`, `Not logged in`, usage limit,
  `Prompt is too long`, safeguard phrases) throws `LlmErrorResponseException`.
- New category `ERROR_IN_BODY` so it is classified, fails over, counts toward the alert
  threshold, and ends in the generic degraded reply. One choke point covers every client and
  caller (public chat, job fit, LinkedIn, BYOK).

## Acceptance
- `LlmResponseGuardTest`: verbatim PROD error rejected; real answers that mention "API error" pass.
- `LlmRouterServiceRoutingTest`: error-as-content fails over; without failover → `LlmUnavailableException`, no usage tracked.

## Out of scope
- Patching claude-proxy to return 5xx on `is_error` (defense in depth; `npm i -g` erases patches).
- The 3 leaked rows already stored in PROD `chat_message`.
