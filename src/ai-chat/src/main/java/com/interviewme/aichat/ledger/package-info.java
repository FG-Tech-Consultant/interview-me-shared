/**
 * Spec 056 — export of {@code llm_usage_event} rows to the AI usage ledger through the fhg-kit
 * {@code LedgerExporter}. The whole package is inert unless
 * {@code interviewme.features.ai-ledger-export.enabled=true}: no bean, no schedule, no read.
 *
 * <p>Nothing here ever reads {@code prompt_hash}, {@code chat_session_id} or any chat text: the row type
 * ({@link com.interviewme.aichat.ledger.LlmUsageExportRow}) has no field for them.
 */
package com.interviewme.aichat.ledger;
