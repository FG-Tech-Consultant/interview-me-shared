package com.interviewme.aichat.lc4j.model;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 053 L-003 — audit types ↔ LangChain4j messages. */
class LlmMessageMapperTest {

    private static final List<LlmChatMessage> HISTORY = List.of(
            new LlmChatMessage("user", "Hi, what does Candidate Alpha do?"),
            new LlmChatMessage("assistant", "Candidate Alpha builds acme-widgets."),
            new LlmChatMessage("user", "Since when?"));

    @Test
    void toChatRequest_keepsOrderRolesAndParameters() {
        LlmRequest request = new LlmRequest("You are the profile assistant.", HISTORY, 800, 0.3, "model-x",
                "PROFILE_CHAT", 10L, 1L);

        ChatRequest chat = LlmMessageMapper.toChatRequest(request);

        assertThat(chat.messages()).hasSize(4);
        assertThat(chat.messages().get(0)).isEqualTo(SystemMessage.from("You are the profile assistant."));
        assertThat(chat.messages().get(1)).isEqualTo(UserMessage.from("Hi, what does Candidate Alpha do?"));
        assertThat(chat.messages().get(2)).isEqualTo(AiMessage.from("Candidate Alpha builds acme-widgets."));
        assertThat(chat.messages().get(3)).isEqualTo(UserMessage.from("Since when?"));
        assertThat(chat.modelName()).isEqualTo("model-x");
        assertThat(chat.maxOutputTokens()).isEqualTo(800);
        assertThat(chat.temperature()).isEqualTo(0.3);
    }

    @Test
    void blankSystemPromptIsOmitted_andNoModelOverrideLeavesTheModelDefault() {
        ChatRequest chat = LlmMessageMapper.toChatRequest(new LlmRequest("  ", HISTORY, 100, 0.0));

        assertThat(chat.messages()).hasSize(3).first().isInstanceOf(UserMessage.class);
        assertThat(chat.modelName()).isNull();
    }

    @Test
    void roundTripBackToTheAuditRequest() {
        LlmRequest original = new LlmRequest("System {braces} {{x}} <x>", HISTORY, 800, 0.3, null,
                "PROFILE_CHAT", 10L, 1L);

        LlmRequest back = LlmMessageMapper.toLlmRequest(LlmMessageMapper.toChatRequest(original), "PROFILE_CHAT", 10L, 1L);

        assertThat(back).isEqualTo(original);
    }

    @Test
    void textsAreTheEstimateMaterial() {
        ChatRequest chat = LlmMessageMapper.toChatRequest(new LlmRequest("sys", HISTORY, 1, 0.0));

        assertThat(LlmMessageMapper.texts(chat)).containsExactly("sys", "Hi, what does Candidate Alpha do?",
                "Candidate Alpha builds acme-widgets.", "Since when?");
    }
}
