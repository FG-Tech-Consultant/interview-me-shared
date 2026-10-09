package com.interviewme.springai.structured;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.springai.structured.StructuredCall;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;

/**
 * Spec 053 S-060 — the recruiter-side LinkedIn post draft (Spec 034) through a
 * {@link ChatClient}. The reply is free text, so there is no output converter: the caller
 * gets the text plus the tracked response (normalised tokens, shown to the user and billed)
 * and the {@code LlmSource} (platform or BYOK) it returns in its DTO.
 */
@Component
public class LinkedInPostChatCalls {

    public static final String REQUEST_KIND = "LINKEDIN_POST_DRAFT";

    private final AiProperties aiProperties;

    public LinkedInPostChatCalls(AiProperties aiProperties) {
        this.aiProperties = aiProperties;
    }

    /** @param client platform or BYOK client (the caller decides) */
    public StructuredCall.TextReply draft(ChatClient client, Long tenantId, Long userId, String systemPrompt,
                                          String userMessage) {
        return StructuredCall.text(client, aiProperties, tenantId, userId, REQUEST_KIND, systemPrompt, userMessage);
    }
}
