package com.interviewme.contract;

import com.interviewme.aichat.dto.ChatResponse;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.model.ChatMessageStatus;
import com.interviewme.contract.support.EngineFixtures;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Spec 053 REQ-006 / Spec 038 GRACEFUL_FALLBACK — when the branch's engine cannot reach
 * the LLM, the public chat answers with a degraded {@link ChatResponse} (never a 5xx),
 * refunds the coin it spent, stores the degraded reply as a FAILED assistant message, and
 * that FAILED message never reaches the model on the next turn.
 */
class ChatDegradedContractTest {

    static final String DEGRADED = "I'm temporarily unable to respond right now — please try again in a moment.";
    static final String CONTEXT = "--- SKILL ---\nCandidate Alpha builds Kafka streaming pipelines.\n\n";

    @Test
    void llmDown_returnsDegradedResponseAndRefundsTheCoin() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT,
                EngineFixtures.LLM_DOWN);
        ContractChat chat = new ContractChat(h.engine(), h.assembler(), store);

        ChatResponse response = chat.send("What does Candidate Alpha build?", null);

        assertThat(response.source()).isEqualTo(ChatResponse.Source.DEGRADED_CHAT);
        assertThat(response.message()).isEqualTo(DEGRADED);
        assertThat(response.sessionToken()).isNotNull();
        verify(chat.wallet(), times(1)).refund(ContractChat.TENANT_ID, ContractChat.COIN_TX_ID);

        List<ChatMessage> stored = store.all();
        assertThat(stored).extracting(ChatMessage::getRole, ChatMessage::getStatus, ChatMessage::getContent)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(ChatMessageRole.USER, ChatMessageStatus.DELIVERED,
                                "What does Candidate Alpha build?"),
                        org.assertj.core.groups.Tuple.tuple(ChatMessageRole.ASSISTANT, ChatMessageStatus.FAILED, DEGRADED));
        assertThat(response.messageId()).isEqualTo(stored.get(1).getId());
        assertThat(h.llmCalls()).hasSize(1);
    }

    @Test
    void llmDown_onTheFreeTier_refundsNothing() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT,
                EngineFixtures.LLM_DOWN);
        ContractChat chat = new ContractChat(h.engine(), h.assembler(), store).freeTier();

        ChatResponse response = chat.send("What does Candidate Alpha build?", null);

        assertThat(response.source()).isEqualTo(ChatResponse.Source.DEGRADED_CHAT);
        verify(chat.wallet(), never()).refund(anyLong(), anyLong());
    }

    @Test
    void llmUp_answersAndKeepsTheCoin() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT,
                "Candidate Alpha builds Kafka streaming pipelines.");
        ContractChat chat = new ContractChat(h.engine(), h.assembler(), store);

        ChatResponse response = chat.send("What does Candidate Alpha build?", null);

        assertThat(response.source()).isEqualTo(ChatResponse.Source.LLM);
        assertThat(response.message()).isEqualTo("Candidate Alpha builds Kafka streaming pipelines.");
        verify(chat.wallet(), never()).refund(anyLong(), anyLong());
        ChatMessage answer = store.all().get(1);
        assertThat(answer.getStatus()).isEqualTo(ChatMessageStatus.DELIVERED);
        assertThat(answer.getLlmProvider()).isEqualTo(EngineFixtures.PROVIDER);
        assertThat(answer.getLlmModel()).isEqualTo(EngineFixtures.MODEL);
        assertThat(answer.getTokensUsed()).isEqualTo(150);
    }

    @Test
    void theFailedReplyIsNeverSentOnTheNextTurn() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT,
                EngineFixtures.LLM_DOWN, "Kafka, mostly.");
        ContractChat chat = new ContractChat(h.engine(), h.assembler(), store);

        ChatResponse first = chat.send("What does Candidate Alpha build?", null);
        ChatResponse second = chat.send("Which streaming tools?", first.sessionToken());

        assertThat(second.source()).isEqualTo(ChatResponse.Source.LLM);
        EngineFixtures.LlmCall call = h.llmCalls().get(1);
        assertThat(call.messages()).extracting(m -> m.role()).containsExactly("user", "user");
        assertThat(call.messages().get(0).content()).isEqualTo("What does Candidate Alpha build?");
        assertThat(call.messages()).noneMatch(m -> m.content().contains(DEGRADED));
    }
}
