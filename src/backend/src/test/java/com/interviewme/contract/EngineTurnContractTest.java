package com.interviewme.contract;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.model.ChatMessageStatus;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.contract.support.EngineFixtures;
import com.interviewme.service.chat.ProfileChatOutcome;
import com.interviewme.service.chat.ProfileChatTurn;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 REQ-006 — one profile-chat turn through the branch's {@code ProfileChatEngine}:
 * what reaches the chat model (system prompt, history window, sandwich reminder, request
 * kind and attribution) and the empty-context fallback.
 */
class EngineTurnContractTest {

    static final long SESSION = 31L;
    static final String CONTEXT = "--- SKILL ---\nCandidate Alpha builds Kafka streaming pipelines.\n\n";
    static final String EMPTY_FALLBACK = "No additional profile documents matched this question. "
            + "Answer using the CANDIDATE PROFILE section above (headline, summary, location, languages). "
            + "If the answer is not there either, say in persona that this detail is not in the candidate's "
            + "public profile and invite a question about their experience, skills, or projects.";

    @Test
    void sendsTheAssembledPromptWithTheHistoryWindowAndTheReminder() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        store.seed(1L, SESSION, ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED);
        store.seed(1L, SESSION, ChatMessageRole.ASSISTANT, "a1", ChatMessageStatus.DELIVERED);
        store.seed(1L, SESSION, ChatMessageRole.USER, "q2", ChatMessageStatus.DELIVERED);
        store.seed(1L, SESSION, ChatMessageRole.ASSISTANT, "degraded", ChatMessageStatus.FAILED);
        store.seed(1L, SESSION, ChatMessageRole.USER, "What does Candidate Alpha build?", ChatMessageStatus.DELIVERED);
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT, "answer");

        ProfileChatOutcome outcome = h.engine().answer(turn("What does Candidate Alpha build?", false, null), new RagTrace(), null);

        assertThat(outcome.degraded()).isFalse();
        assertThat(outcome.completion().response().content()).isEqualTo("answer");
        assertThat(outcome.retrievedContext()).isEqualTo(CONTEXT);

        EngineFixtures.LlmCall call = h.llmCalls().get(0);
        String reminder = ContractInstructions.at("/guardrails/user_turn_reminder");
        assertThat(call.tenantId()).isEqualTo(1L);
        assertThat(call.userId()).isEqualTo(21L);
        assertThat(call.requestKind()).isEqualTo("PROFILE_CHAT");
        assertThat(call.systemPrompt()).isEqualTo(
                h.assembler().systemPrompt(ContractInstructions.ALPHA, CONTEXT, Set.of(), null));
        assertThat(call.messages()).containsExactly(
                new LlmChatMessage("user", "q1"),
                new LlmChatMessage("assistant", "a1"),
                new LlmChatMessage("user", "q2"),
                new LlmChatMessage("user", "What does Candidate Alpha build?\n\n[" + reminder + "]"));
        assertThat(outcome.systemPrompt()).isEqualTo(call.systemPrompt());
        assertThat(outcome.history()).isEqualTo(call.messages());
        assertThat(h.retrievalQueries()).containsExactly("What does Candidate Alpha build?");
        // The store is untouched by the reminder.
        assertThat(store.all().get(4).getContent()).isEqualTo("What does Candidate Alpha build?");
    }

    @Test
    void freshContextSendsOnlyTheQuestion() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        store.seed(1L, SESSION, ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED);
        store.seed(1L, SESSION, ChatMessageRole.ASSISTANT, "a1", ChatMessageStatus.DELIVERED);
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT, "answer");

        h.engine().answer(turn("Which streaming tools?", true, null), new RagTrace(), null);

        assertThat(h.llmCalls().get(0).messages()).extracting(LlmChatMessage::role).containsExactly("user");
        assertThat(h.llmCalls().get(0).lastUserMessage()).startsWith("Which streaming tools?\n\n[");
    }

    @Test
    void emptyRetrievalIsReplacedByTheProfileFallbackInstruction() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        store.seed(1L, SESSION, ChatMessageRole.USER, "Where is Candidate Alpha based?", ChatMessageStatus.DELIVERED);
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(),
                "No specific information available.", "answer");

        ProfileChatOutcome outcome = h.engine().answer(turn("Where is Candidate Alpha based?", false, null), new RagTrace(), null);

        assertThat(outcome.retrievedContext()).isEqualTo(EMPTY_FALLBACK);
        assertThat(h.llmCalls().get(0).systemPrompt()).isEqualTo(
                h.assembler().systemPrompt(ContractInstructions.ALPHA, EMPTY_FALLBACK, Set.of(), null));
    }

    @Test
    void compressionSentinelIsAlsoReplaced() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(),
                "  No relevant information found.  ", "answer");

        ProfileChatOutcome outcome = h.engine().answer(turn("Where is Candidate Alpha based?", true, null), new RagTrace(), null);

        assertThat(outcome.retrievedContext()).isEqualTo(EMPTY_FALLBACK);
    }

    @Test
    void explicitStrategyAndTestModeTogglesReachTheModel() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT, "answer");
        ProfileChatTurn turn = new ProfileChatTurn(1L, 21L, ContractInstructions.ALPHA, SESSION,
                "What does Candidate Alpha build?", RagStrategy.HYBRID, RagOptions.defaults(), true,
                Set.of("noMarkdown"), "Answer in one sentence.");

        h.engine().answer(turn, new RagTrace(), null);

        EngineFixtures.LlmCall call = h.llmCalls().get(0);
        assertThat(call.systemPrompt()).isEqualTo(h.assembler().systemPrompt(ContractInstructions.ALPHA, CONTEXT,
                Set.of("noMarkdown"), "Answer in one sentence."));
        assertThat(h.retrievalQueries()).containsExactly("What does Candidate Alpha build?");
    }

    @Test
    void llmOutageIsReturnedAsADegradedOutcomeNotThrown() {
        InMemoryChatMessages store = new InMemoryChatMessages();
        EngineFixtures.Harness h = EngineFixtures.engine(ContractInstructions.raw(), store.repository(), CONTEXT,
                EngineFixtures.LLM_DOWN);

        ProfileChatOutcome outcome = h.engine().answer(turn("What does Candidate Alpha build?", true, null), new RagTrace(), null);

        assertThat(outcome.degraded()).isTrue();
        assertThat(outcome.completion()).isNull();
        assertThat(outcome.retrievedContext()).isEqualTo(CONTEXT);
    }

    private static ProfileChatTurn turn(String question, boolean fresh, RagStrategy strategy) {
        return new ProfileChatTurn(1L, 21L, ContractInstructions.ALPHA, SESSION, question, strategy,
                RagOptions.defaults(), fresh, Set.of(), null);
    }
}
