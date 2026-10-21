package com.interviewme.contract;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.contract.support.RouterFixtures;
import com.interviewme.contract.support.RouterFixtures.UsageRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 053 REQ-006 — usage tracking: exactly one {@code llm_usage_event} row per
 * successful LLM call, with token counts normalised the same way on every branch
 * (the claude-proxy bridge reports bogus prompt-token counts), the request kind and the
 * source.
 *
 * <p>impl/langfuse — deliberate deviation from main: the conversation coordinates and the
 * prompt hash (Spec 049/050) are no longer stamped on the row; they are attributes of the
 * Langfuse turn trace. The columns stay in the schema and are left NULL on every call.
 *
 * <p>The prompt below is 800 characters (400 system + 400 user), so the chars/4 estimate
 * every branch uses for an implausible provider figure is 200 prompt tokens.
 */
class UsageTrackingContractTest {

    private static final String SYSTEM = "s".repeat(400);
    private static final List<LlmChatMessage> HISTORY = List.of(new LlmChatMessage("user", "u".repeat(400)));

    private OpenAiStubServer stub;
    private RouterFixtures.Harness h;

    @BeforeEach
    void start() {
        stub = OpenAiStubServer.start();
        h = RouterFixtures.openAiCompatible(stub.baseUrl());
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    void oneRowPerCall_withCallerAttribution() {
        stub.enqueue(OpenAiStubServer.completion("first", 190, 25, 215))
            .enqueue(OpenAiStubServer.completion("second", 190, 30, 220));

        LlmCompletionResult r1 = h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);
        h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        assertThat(r1.response().content()).isEqualTo("first");
        assertThat(r1.source()).isEqualTo(LlmSource.PLATFORM_PROXY);
        assertThat(h.usage()).hasSize(2);
        UsageRecord row = h.usage().get(0);
        assertThat(row.tenantId()).isEqualTo(1L);
        assertThat(row.userId()).isEqualTo(10L);
        assertThat(row.requestKind()).isEqualTo("PROFILE_CHAT");
        assertThat(row.source()).isEqualTo("PLATFORM_PROXY");
        assertThat(row.provider()).isEqualTo(RouterFixtures.PROVIDER);
        assertThat(row.model()).isEqualTo(RouterFixtures.MODEL);
    }

    @Test
    void plausibleProviderTokensAreKeptVerbatim() {
        stub.enqueue(OpenAiStubServer.completion("ok", 190, 25, 215));

        LlmCompletionResult r = h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        assertTokens(h.usage().get(0), 190, 25, 215);
        assertThat(r.response().inputTokens()).isEqualTo(190);
        assertThat(r.response().outputTokens()).isEqualTo(25);
        assertThat(r.response().totalTokens()).isEqualTo(215);
    }

    @Test
    void bogusProxyPromptTokens_areReplacedByTheEstimate() {
        // The bridge reports 2 prompt tokens for an 800-char prompt.
        stub.enqueue(OpenAiStubServer.completion("ok", 2, 25, 27));

        h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        assertTokens(h.usage().get(0), 200, 25, 225);
    }

    @Test
    void cacheInflatedPromptTokens_areReplacedByTheEstimate() {
        stub.enqueue(OpenAiStubServer.completion("ok", 50_000, 4, 50_004));

        h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        assertTokens(h.usage().get(0), 200, 4, 204);
    }

    @Test
    void missingUsage_estimatesThePromptSide() {
        stub.enqueue(OpenAiStubServer.completion("ok", null, null, null));

        h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        assertTokens(h.usage().get(0), 200, 0, 200);
    }

    @Test
    void totalOnlyUsage_countsAsCompletion() {
        stub.enqueue(OpenAiStubServer.completion("ok", null, null, 42));

        h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        assertTokens(h.usage().get(0), 200, 42, 242);
    }

    @Test
    void chatTurn_conversationColumnsStayNull_coordinatesLiveOnTheTrace() {
        // impl/langfuse — main stamped chat session, turn index and prompt hash here
        // (LlmUsageContext). On this branch they are Langfuse trace attributes.
        stub.enqueue(OpenAiStubServer.completion("ok", 190, 25, 215));

        h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        UsageRecord row = h.usage().get(0);
        assertThat(row.chatSessionId()).isNull();
        assertThat(row.turnIndex()).isNull();
        assertThat(row.promptHash()).isNull();
        assertThat(row.requestKind()).isEqualTo("PROFILE_CHAT");
    }

    @Test
    void noTurnScope_leavesConversationColumnsNull() {
        stub.enqueue(OpenAiStubServer.completion("ok", 190, 25, 215));

        h.router().completeWithRequestAudited(1L, null, "SALARY_SUGGESTION", null, null, SYSTEM, HISTORY);

        UsageRecord row = h.usage().get(0);
        assertThat(row.promptHash()).isNull();
        assertThat(row.chatSessionId()).isNull();
        assertThat(row.turnIndex()).isNull();
        assertThat(row.userId()).isNull();
        assertThat(row.requestKind()).isEqualTo("SALARY_SUGGESTION");
    }

    @Test
    void missingRequestKind_isRecordedAsUnspecified() {
        stub.enqueue(OpenAiStubServer.completion("ok", 190, 25, 215));

        h.router().completeWithRequest(1L, SYSTEM, HISTORY);

        assertThat(h.usage().get(0).requestKind()).isEqualTo("UNSPECIFIED");
    }

    @Test
    void modelOverride_isTheRecordedModel() {
        stub.enqueue(OpenAiStubServer.completion("ok", 190, 25, 215));

        h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, "contract-model-b", SYSTEM, HISTORY);

        assertThat(h.usage().get(0).model()).isEqualTo("contract-model-b");
        assertThat(stub.requestBodies().get(0)).contains("\"contract-model-b\"");
    }

    @Test
    void nullTenant_writesNoRow() {
        stub.enqueue(OpenAiStubServer.completion("ok", 190, 25, 215));

        h.router().completeWithRequestAudited(null, null, "PROFILE_CHAT", null, null, SYSTEM, HISTORY);

        assertThat(h.usage()).isEmpty();
    }

    @Test
    void failedCall_writesNoRow() {
        stub.enqueue(OpenAiStubServer.error(500, "server_error", "boom"));

        assertThatThrownBy(() -> h.router().completeWithRequestAudited(1L, 10L, "PROFILE_CHAT", null, null, SYSTEM, HISTORY))
                .isInstanceOf(LlmUnavailableException.class);

        assertThat(h.usage()).isEmpty();
    }

    private static void assertTokens(UsageRecord row, int input, int output, int total) {
        assertThat(row.inputTokens()).as("input").isEqualTo(input);
        assertThat(row.outputTokens()).as("output").isEqualTo(output);
        assertThat(row.totalTokens()).as("total").isEqualTo(total);
    }
}
