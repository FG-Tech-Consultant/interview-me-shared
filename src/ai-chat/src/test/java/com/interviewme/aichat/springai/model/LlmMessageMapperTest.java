package com.interviewme.aichat.springai.model;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.OpenAiUsage;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LlmMessageMapperTest {

    private static final LlmRequest REQUEST = new LlmRequest("You are a helpful profile assistant.",
            List.of(new LlmChatMessage("user", "Hi"), new LlmChatMessage("assistant", "Hello"),
                    new LlmChatMessage("user", "What does Candidate Alpha do?")),
            800, 0.3, "model-x", "PROFILE_CHAT", 10L, 1L);

    @Test
    void requestToPrompt_keepsOrderRolesAndOptions() {
        Prompt prompt = LlmMessageMapper.toPrompt(REQUEST);

        assertThat(prompt.getInstructions()).extracting(m -> m.getMessageType())
                .containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.USER);
        assertThat(prompt.getInstructions().get(3).getText()).isEqualTo("What does Candidate Alpha do?");
        assertThat(prompt.getOptions().getModel()).isEqualTo("model-x");
        assertThat(prompt.getOptions().getMaxTokens()).isEqualTo(800);
        assertThat(prompt.getOptions().getTemperature()).isEqualTo(0.3);
    }

    @Test
    void promptBackToRequest_roundTrips() {
        LlmRequest back = LlmMessageMapper.toLlmRequest(LlmMessageMapper.toPrompt(REQUEST), 1, 0.0,
                "PROFILE_CHAT", 10L, 1L);

        assertThat(back).isEqualTo(REQUEST);
    }

    @Test
    void nullContent_becomesEmptyText() {
        Prompt prompt = new Prompt(LlmMessageMapper.toMessages("sys", List.of(new LlmChatMessage("user", null))));
        assertThat(prompt.getInstructions().get(1).getText()).isEmpty();
    }

    @Test
    void responseSide_textTokensAndAuditRecord() {
        ChatResponse r = new ChatResponse(List.of(new org.springframework.ai.chat.model.Generation(
                new AssistantMessage("answer"))),
                org.springframework.ai.chat.metadata.ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(null, null, 42)).build());

        OpenAiUsage.Tokens raw = LlmMessageMapper.rawTokens(r.getMetadata().getUsage());
        LlmResponse response = LlmMessageMapper.toLlmResponse(LlmMessageMapper.text(r), raw, "openai", "m", 7L);

        assertThat(response.content()).isEqualTo("answer");
        assertThat(response.inputTokens()).isZero();
        assertThat(response.outputTokens()).isEqualTo(42);
        assertThat(response.totalTokens()).isEqualTo(42);
        assertThat(response.latencyMs()).isEqualTo(7L);
        assertThat(LlmMessageMapper.text(new ChatResponse(List.of()))).isNull();
    }
}
