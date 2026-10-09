package com.interviewme.aichat.springai.structured;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.converter.StructuredOutputConverter;
import org.springframework.core.ParameterizedTypeReference;

import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Spec 053 S-060 (C18) — factories for the structured-output converters the non-chat callers
 * pass to {@code ChatClient...call().entity(..)}.
 *
 * <ul>
 *   <li>{@link #json(Class, UnaryOperator, BiFunction, Function, boolean)} /
 *       {@link #json(ParameterizedTypeReference, UnaryOperator, BiFunction, Function, boolean)}:
 *       JSON replies bound to a record by {@link BeanOutputConverter}, main's parser as the
 *       fallback ({@link LenientOutputConverter});</li>
 *   <li>{@link #text(Function)}: replies that are not JSON (the job-posting tag format, free
 *       text). The converter is the caller's parser; no format instructions are added.</li>
 * </ul>
 */
public final class StructuredOutputs {

    /**
     * The mapper behind every bean converter here: unknown properties are ignored (as Spring
     * AI's default), but scalars are not coerced (a number is not a string, a string is not a
     * number). A reply main would have coerced through {@code JsonNode.asInt/asText} therefore
     * goes to main's parser, which keeps the exact main result.
     */
    public static final ObjectMapper STRICT_MAPPER = strictMapper();

    private StructuredOutputs() {
    }

    public static <R, T> LenientOutputConverter<R, T> json(Class<R> type, UnaryOperator<String> cleaner,
                                                          BiFunction<R, String, T> mapper,
                                                          Function<String, T> fallback,
                                                          boolean formatInPrompt) {
        return new LenientOutputConverter<>(new BeanOutputConverter<>(type, STRICT_MAPPER, text -> text),
                cleaner, mapper, fallback, formatInPrompt);
    }

    public static <R, T> LenientOutputConverter<R, T> json(ParameterizedTypeReference<R> type,
                                                          UnaryOperator<String> cleaner,
                                                          BiFunction<R, String, T> mapper,
                                                          Function<String, T> fallback,
                                                          boolean formatInPrompt) {
        return new LenientOutputConverter<>(new BeanOutputConverter<>(type, STRICT_MAPPER, text -> text),
                cleaner, mapper, fallback, formatInPrompt);
    }

    /** A converter for non-JSON replies: {@code parser} is the whole conversion, and the prompt is left as is. */
    public static <T> StructuredOutputConverter<T> text(Function<String, T> parser) {
        return new StructuredOutputConverter<>() {
            @Override
            public T convert(String source) {
                return parser.apply(source);
            }

            @Override
            public String getFormat() {
                return "";
            }
        };
    }

    private static ObjectMapper strictMapper() {
        JsonMapper mapper = JsonMapper.builder()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(DeserializationFeature.ACCEPT_FLOAT_AS_INT, false)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .build();
        mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        return mapper;
    }
}
