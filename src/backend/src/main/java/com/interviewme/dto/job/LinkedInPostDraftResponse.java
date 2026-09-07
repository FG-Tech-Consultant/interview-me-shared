package com.interviewme.dto.job;

/**
 * Wave 36 / Spec 034 — response body for the LinkedIn post draft generator.
 *
 * @param draft         The generated LinkedIn post text — copy-paste ready.
 * @param tokensUsed    Tokens billed by the upstream LLM (informational).
 * @param coinsDebited  Coins debited from the wallet for this generation.
 * @param walletBalanceAfter Wallet balance after the debit.
 * @param source        Which LLM source served the request (BYOK / platform).
 */
public record LinkedInPostDraftResponse(
    String draft,
    Integer tokensUsed,
    Integer coinsDebited,
    Long walletBalanceAfter,
    String source
) {}
