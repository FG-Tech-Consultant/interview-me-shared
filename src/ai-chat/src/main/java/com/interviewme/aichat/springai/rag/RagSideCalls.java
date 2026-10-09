package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Spec 053 S-023..S-025 — the RAG pipeline's LLM side-calls (re-rank, HyDE, compression,
 * query routing) through the routed {@link ChatClient} from
 * {@link LlmRouterService#chatClient(String, String)}: gated, fail-over-able, fakeable and
 * usage-tracked like every other call.
 *
 * <p>The wire request is the one main's {@code completeWithRequest(tenantId, [provider,]
 * system, [user])} sent: system message, one user message, the {@code ai.chat} max-tokens and
 * temperature, tenant attribution and request kind {@code UNSPECIFIED}.
 */
@Component
public class RagSideCalls {

    private final LlmRouterService router;
    private final AiProperties aiProperties;

    public RagSideCalls(LlmRouterService router, AiProperties aiProperties) {
        this.router = router;
        this.aiProperties = aiProperties;
    }

    /**
     * One system + user call. {@code provider == null} is the routed default path; a provider
     * pins it (no failover), as main's provider override did. Returns the content (may be null).
     */
    @Nullable
    public String call(@Nullable Long tenantId, @Nullable String provider, String system, String user) {
        LlmRequest request = new LlmRequest(system, List.of(new LlmChatMessage("user", user)),
                aiProperties.getChat().getMaxTokens(), aiProperties.getChat().getTemperature(), null,
                LlmAdvisorContext.DEFAULT_REQUEST_KIND, null, tenantId);
        return router.chatClient(provider, null)
                .prompt(LlmMessageMapper.toPrompt(request))
                .advisors(a -> a.params(LlmAdvisorContext.params(tenantId, null, null, null)))
                .call()
                .content();
    }

    /**
     * A routed {@link ChatClient.Builder} pre-set with the same options and the tenant
     * attribution, for stock Spring AI components that build their own client
     * ({@code MultiQueryExpander}).
     */
    public ChatClient.Builder attributedBuilder(@Nullable Long tenantId) {
        return router.chatClientBuilder()
                .defaultOptions(ChatOptions.builder()
                        .maxTokens(aiProperties.getChat().getMaxTokens())
                        .temperature(aiProperties.getChat().getTemperature())
                        .build())
                .defaultAdvisors(a -> a.params(LlmAdvisorContext.params(tenantId, null, null, null)));
    }

    /** A routed client pinned to {@code provider} (null = routed default). */
    public ChatClient client(@Nullable String provider) {
        return router.chatClient(provider, null);
    }
}
