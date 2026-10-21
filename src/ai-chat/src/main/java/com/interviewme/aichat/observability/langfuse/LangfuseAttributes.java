package com.interviewme.aichat.observability.langfuse;

/**
 * OTel attribute names Langfuse maps onto its data model
 * (https://langfuse.com/integrations/native/opentelemetry, property mapping, v4).
 * Kept in one place so the comparison doc can point at exactly what we emit.
 */
final class LangfuseAttributes {

    private LangfuseAttributes() {
    }

    // Trace level
    static final String TRACE_NAME = "langfuse.trace.name";
    static final String SESSION_ID = "langfuse.session.id";
    static final String USER_ID = "langfuse.user.id";
    static final String TRACE_TAGS = "langfuse.trace.tags";
    static final String TRACE_METADATA = "langfuse.trace.metadata.";
    static final String ENVIRONMENT = "langfuse.environment";
    static final String RELEASE = "langfuse.release";

    // Observation level
    static final String OBS_TYPE = "langfuse.observation.type";
    static final String OBS_LEVEL = "langfuse.observation.level";
    static final String OBS_STATUS = "langfuse.observation.status_message";
    static final String OBS_INPUT = "langfuse.observation.input";
    static final String OBS_OUTPUT = "langfuse.observation.output";
    static final String OBS_METADATA = "langfuse.observation.metadata.";

    // Generation only
    static final String MODEL = "langfuse.observation.model.name";
    static final String MODEL_PARAMETERS = "langfuse.observation.model.parameters";
    static final String USAGE = "langfuse.observation.usage_details";
    static final String COST = "langfuse.observation.cost_details";

    // OTel GenAI semconv, emitted alongside so any OTel backend reads the same spans
    static final String GEN_AI_SYSTEM = "gen_ai.system";
    static final String GEN_AI_OPERATION = "gen_ai.operation.name";
    static final String GEN_AI_REQUEST_MODEL = "gen_ai.request.model";
    static final String GEN_AI_INPUT_TOKENS = "gen_ai.usage.input_tokens";
    static final String GEN_AI_OUTPUT_TOKENS = "gen_ai.usage.output_tokens";
}
