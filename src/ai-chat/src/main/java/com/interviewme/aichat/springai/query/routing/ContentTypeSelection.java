package com.interviewme.aichat.springai.query.routing;

import com.interviewme.aichat.model.ContentType;

import java.util.List;

/**
 * Spec 053 S-024 (C10) — the structured result of the routing call: the content types the
 * model picked, in the order it named them. Empty = no usable pick (route to all).
 */
public record ContentTypeSelection(List<ContentType> types) {

    public ContentTypeSelection {
        types = types == null ? List.of() : List.copyOf(types);
    }
}
