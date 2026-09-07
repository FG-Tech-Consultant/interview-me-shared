package com.interviewme.salary.validation;

import org.springframework.stereotype.Component;

import java.util.Currency;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Wave 31 — ISO 4217 currency validator. Loads the JVM-provided
 * {@link Currency#getAvailableCurrencies()} set once at startup
 * and exposes a cheap {@link #isValid(String)} membership test.
 *
 * <p>Used both in (a) {@code SalarySuggestRequest} validation when
 * the caller explicitly supplies a currency, and (b) LLM-response
 * validation in {@code SalarySuggestionService.validateBounds(...)}.
 */
@Component
public class IsoCurrency {

    private static final Set<String> CODES =
        Currency.getAvailableCurrencies().stream()
            .map(Currency::getCurrencyCode)
            .collect(Collectors.toUnmodifiableSet());

    public boolean isValid(String code) {
        return code != null && CODES.contains(code);
    }
}
