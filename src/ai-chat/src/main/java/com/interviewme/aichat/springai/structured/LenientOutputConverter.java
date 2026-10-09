package com.interviewme.aichat.springai.structured;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.converter.StructuredOutputConverter;

import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Spec 053 S-060 (C18) — a Spring AI {@link StructuredOutputConverter} with main's parser as
 * the safety net.
 *
 * <p>The primary path is the framework's typed conversion: a {@link BeanOutputConverter} binds
 * the reply to a record {@code R}, and {@code mapper} turns the record (plus the raw reply,
 * for callers whose defaults use it) into the caller's domain type {@code T}. When the reply
 * does not bind (prose around the JSON, wrong types, tags instead of JSON) or the mapper
 * declines by returning {@code null}, {@code fallback} runs: the caller's parser from main,
 * unchanged. The framework never decides a fallback on its own, so for every raw reply the
 * result is the one main would produce (REQ-009).
 *
 * <p>Parity details:
 * <ul>
 *   <li>{@code cleaner} is the caller's own pre-processing from main (fence strip etc.), so
 *       the primary path parses exactly the string main parsed;</li>
 *   <li>the binding uses {@link StructuredOutputs#STRICT_MAPPER} (no scalar coercion), so a
 *       wrongly typed field goes to main's parser instead of being coerced differently;</li>
 *   <li>replies that are not JSON-shaped after cleaning skip the bean converter entirely
 *       (it would log every miss at ERROR, raw text included).</li>
 * </ul>
 *
 * <p>{@link #getFormat()} returns the bean converter's JSON-schema instructions when
 * {@code formatInPrompt} is set; {@code ChatClient.entity(..)} then appends them to the user
 * message. The proxy ignores {@code response_format}, so the prompt is the only channel.
 * Callers whose prompt already fixes a different format (tenant-overridable templates,
 * tagged replies) pass {@code false}.
 */
@Slf4j
public final class LenientOutputConverter<R, T> implements StructuredOutputConverter<T> {

    private final BeanOutputConverter<R> primary;
    private final UnaryOperator<String> cleaner;
    private final BiFunction<R, String, T> mapper;
    private final Function<String, T> fallback;
    private final boolean formatInPrompt;

    LenientOutputConverter(BeanOutputConverter<R> primary, UnaryOperator<String> cleaner,
                           BiFunction<R, String, T> mapper, Function<String, T> fallback,
                           boolean formatInPrompt) {
        this.primary = primary;
        this.cleaner = cleaner;
        this.mapper = mapper;
        this.fallback = fallback;
        this.formatInPrompt = formatInPrompt;
    }

    @Override
    public T convert(String text) {
        T typed = tryPrimary(text);
        return typed != null ? typed : fallback.apply(text);
    }

    /** The typed result, or {@code null} when the framework path does not apply to this reply. */
    public T tryPrimary(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = cleaner.apply(text);
        if (cleaned == null) {
            return null;
        }
        String candidate = cleaned.strip();
        if (candidate.isEmpty() || (candidate.charAt(0) != '{' && candidate.charAt(0) != '[')) {
            return null;
        }
        try {
            R record = primary.convert(candidate);
            return record == null ? null : mapper.apply(record, text);
        } catch (RuntimeException e) {
            log.debug("structured_output primary_miss type={} -> main parser", e.getClass().getSimpleName());
            return null;
        }
    }

    @Override
    public String getFormat() {
        return formatInPrompt ? primary.getFormat() : "";
    }
}
