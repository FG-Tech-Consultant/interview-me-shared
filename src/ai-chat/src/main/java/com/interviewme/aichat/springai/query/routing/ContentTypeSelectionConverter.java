package com.interviewme.aichat.springai.query.routing;

import com.interviewme.aichat.model.ContentType;
import org.springframework.ai.converter.StructuredOutputConverter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Spec 053 S-024 (C10) — parses the routing reply ({@code "1"}, {@code "1, 3"}) into a
 * {@link ContentTypeSelection}, with LangChain4j {@code LanguageModelQueryRouter.parse}'s rule:
 * split on commas, trim, parse each as a 1-based option number. A non-number throws (the
 * caller then routes to all types); an out-of-range number is ignored.
 *
 * <p>{@link #getFormat()} is empty on purpose: the routing prompt already states the answer
 * format, and a non-empty format would make {@code ChatClient.entity(..)} append JSON
 * instructions to the user message, so the wire text would no longer match the LangChain4j
 * branch.
 */
public class ContentTypeSelectionConverter implements StructuredOutputConverter<ContentTypeSelection> {

    private final List<ContentType> options;

    public ContentTypeSelectionConverter(List<ContentType> options) {
        this.options = List.copyOf(options);
    }

    @Override
    public ContentTypeSelection convert(String source) {
        Set<ContentType> picked = new LinkedHashSet<>();
        for (String part : source.split(",")) {
            int id = Integer.parseInt(part.trim());
            if (id >= 1 && id <= options.size()) {
                picked.add(options.get(id - 1));
            }
        }
        return new ContentTypeSelection(new ArrayList<>(picked));
    }

    @Override
    public String getFormat() {
        return "";
    }
}
