package com.interviewme.springai.structured;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.springai.structured.StructuredCall;
import com.interviewme.aichat.springai.structured.StructuredOutputs;
import com.interviewme.dto.job.AiJobDescriptionResponse;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;

import java.util.function.Function;

/**
 * Spec 053 S-060 (C18) — the AI job-description call as {@code ChatClient...call().entity(..)}.
 *
 * <p>The reply is not JSON: the {@code JOB_DESCRIPTION} prompt (tenant-overridable, Spec 033)
 * asks for {@code [DESCRIPTION]...[/DESCRIPTION]} style tags, and an untagged reply becomes
 * the description. Asking for a JSON schema here would contradict tenant prompts, so the
 * converter is main's tag parser ({@link StructuredOutputs#text}) and the prompt is sent
 * unchanged. This is a deliberate non-port of the record binding (see COMPARISON.md).
 */
@Component
public class JobPostingChatCalls {

    public static final String REQUEST_KIND = "JOB_POSTING_AI";

    private final AiProperties aiProperties;

    public JobPostingChatCalls(AiProperties aiProperties) {
        this.aiProperties = aiProperties;
    }

    /**
     * @param client    platform or BYOK client (the caller decides)
     * @param tagParser main's tag parser
     */
    public StructuredCall.Reply<AiJobDescriptionResponse> generate(ChatClient client, Long tenantId, Long userId, String systemPrompt,
                                             String userMessage, Function<String, AiJobDescriptionResponse> tagParser) {
        return StructuredCall.reply(client, aiProperties, null, tenantId, userId, REQUEST_KIND,
                systemPrompt, userMessage, StructuredOutputs.text(tagParser));
    }
}
