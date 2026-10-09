package com.interviewme.lc4j.structured;

import dev.langchain4j.model.output.structured.Description;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-060 (C18) — salary suggestion as a LangChain4j AiServices call returning a record.
 *
 * <p>Prompts are passed as template <em>variables</em> ({@code {{system}}}, {@code {{prompt}}}),
 * never as templates: LangChain4j renders a template once and would reject (or rewrite) any
 * literal {@code {{...}}} inside the text, while a variable value is inserted verbatim.
 * Bounds validation, the cache and the fallback stay in {@code SalarySuggestionService}.
 */
public interface SalaryAssistant {

    @SystemMessage("{{system}}")
    @UserMessage("{{prompt}}")
    Estimate suggest(@V("system") String systemPrompt, @V("prompt") String userPrompt);

    /** The model's estimate; {@code null} components mean "missing in the reply". */
    record Estimate(
            @Description("ISO 4217 currency code of the range, e.g. BRL") String currency,
            @Description("lower bound of the MONTHLY total compensation, integer") Integer min,
            @Description("upper bound of the MONTHLY total compensation, integer") Integer max,
            @Description("one sentence explaining the estimate") String reasoning) {
    }
}
