package com.interviewme.salary.service;

import com.interviewme.salary.dto.SalarySuggestRequest;

import java.util.Locale;

/**
 * Wave 31 — prompt template constants for salary suggestion. Versioned
 * so a future prompt revision can ship with a Caffeine
 * {@code invalidateAll()} hook keyed off {@link #PROMPT_VERSION}.
 */
public final class SalaryPrompts {

    /** Bump on prompt change to invalidate the salary cache at startup. */
    public static final String PROMPT_VERSION = "v1";

    public static final String SYSTEM_PROMPT = """
        You are a compensation-data assistant. Estimate a fair MONTHLY total
        compensation range for the role described.

        Return ONLY a JSON object on a single line, with this exact shape:
        {"currency":"<ISO 4217 code>","min":<integer>,"max":<integer>,"reasoning":"<one sentence>"}.

        Do not invent specifics. Do not include benefits or equity. Round to
        nearest 500. Do not include any text outside the JSON.
        """;

    private SalaryPrompts() {}

    /** Builds the user message for the salary suggestion call. */
    public static String userTemplate(SalarySuggestRequest req) {
        StringBuilder sb = new StringBuilder();
        sb.append("Role family: ").append(req.roleFamily()).append('\n');
        sb.append("Seniority: ").append(req.seniority()).append('\n');
        sb.append("Work model: ").append(req.workModel()).append('\n');
        sb.append("Location: ").append(req.countryIso2());
        if (req.admin1Code() != null && !req.admin1Code().isBlank()) {
            sb.append(" / ").append(req.admin1Code());
        }
        sb.append('\n');
        if (req.currency() != null && !req.currency().isBlank()) {
            sb.append("Requested currency: ").append(req.currency().toUpperCase(Locale.ROOT)).append('\n');
        } else {
            sb.append("Use the local currency for the country.\n");
        }
        return sb.toString();
    }
}
