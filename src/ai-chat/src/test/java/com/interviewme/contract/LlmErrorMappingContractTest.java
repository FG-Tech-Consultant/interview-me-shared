package com.interviewme.contract;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.contract.support.RouterFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 053 REQ-006 — provider failure → error category → {@link LlmUnavailableException}.
 *
 * <p>Drives the router facade over a real HTTP client against {@link OpenAiStubServer}, so
 * each branch's client/exception stack is exercised. Pinned per failure kind:
 * <ul>
 *   <li>the caller always sees {@link LlmUnavailableException} with the generic, user-safe
 *       message (never the provider's body);</li>
 *   <li>exactly one terminal {@link LlmProviderFailureEvent} carries the category the
 *       admin alerting keys on;</li>
 *   <li>no usage row is written for a failed call.</li>
 * </ul>
 * A connection refused is the "timeout / unreachable" kind ({@link LlmErrorCategory#TIMEOUT}).
 */
class LlmErrorMappingContractTest {

    private static final String SAFE_MESSAGE = "AI service temporarily unavailable";

    private OpenAiStubServer stub;

    @AfterEach
    void stop() {
        if (stub != null) stub.close();
    }

    @Test
    void http429_isRateLimitQuota() {
        assertFailure(OpenAiStubServer.error(429, "rate_limit_error", "slow down"), LlmErrorCategory.RATE_LIMIT_QUOTA);
    }

    @Test
    void http401_isAuth() {
        assertFailure(OpenAiStubServer.error(401, "authentication_error", "not logged in"), LlmErrorCategory.AUTH);
    }

    @Test
    void http403_isAuth() {
        assertFailure(OpenAiStubServer.error(403, "permission_error", "forbidden"), LlmErrorCategory.AUTH);
    }

    @Test
    void http500_isServer() {
        assertFailure(OpenAiStubServer.error(500, "server_error", "boom"), LlmErrorCategory.SERVER);
    }

    @Test
    void http503_isServer() {
        assertFailure(OpenAiStubServer.error(503, "overloaded_error", "overloaded"), LlmErrorCategory.SERVER);
    }

    @Test
    void http404_isClient() {
        assertFailure(OpenAiStubServer.error(404, "not_found_error", "no such model"), LlmErrorCategory.CLIENT);
    }

    @Test
    void garbageBody_isUnknown() {
        assertFailure(OpenAiStubServer.garbage(), LlmErrorCategory.UNKNOWN);
    }

    @Test
    void connectionRefused_isTimeout() {
        RouterFixtures.Harness h = RouterFixtures.openAiCompatible(OpenAiStubServer.unreachableBaseUrl());

        assertThatThrownBy(() -> call(h))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage(SAFE_MESSAGE);

        assertThat(h.failureCategories()).containsExactly(LlmErrorCategory.TIMEOUT);
        assertThat(h.failures().get(0).terminal()).isTrue();
        assertThat(h.usage()).isEmpty();
    }

    @Test
    void providerBodyNeverReachesTheCaller() {
        stub = OpenAiStubServer.start().enqueue(OpenAiStubServer.error(500, "server_error", "internal-detail-xyz"));
        RouterFixtures.Harness h = RouterFixtures.openAiCompatible(stub.baseUrl());

        assertThatThrownBy(() -> call(h))
                .isInstanceOf(LlmUnavailableException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("internal-detail-xyz"));
    }

    @Test
    void aFailureDoesNotPoisonTheNextCall() {
        stub = OpenAiStubServer.start()
                .enqueue(OpenAiStubServer.error(500, "server_error", "boom"))
                .enqueue(OpenAiStubServer.completion("recovered", 10, 2, 12));
        RouterFixtures.Harness h = RouterFixtures.openAiCompatible(stub.baseUrl());

        assertThatThrownBy(() -> call(h)).isInstanceOf(LlmUnavailableException.class);
        String answer = call(h);

        assertThat(answer).isEqualTo("recovered");
        assertThat(h.failureCategories()).containsExactly(LlmErrorCategory.SERVER);
        assertThat(h.usage()).hasSize(1);
    }

    private void assertFailure(OpenAiStubServer.Reply reply, LlmErrorCategory expected) {
        stub = OpenAiStubServer.start().enqueue(reply);
        RouterFixtures.Harness h = RouterFixtures.openAiCompatible(stub.baseUrl());

        assertThatThrownBy(() -> call(h))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage(SAFE_MESSAGE);

        assertThat(h.failureCategories()).containsExactly(expected);
        LlmProviderFailureEvent event = h.failures().get(0);
        assertThat(event.terminal()).isTrue();
        assertThat(event.provider()).isEqualTo(RouterFixtures.PROVIDER);
        assertThat(h.usage()).isEmpty();
    }

    private static String call(RouterFixtures.Harness h) {
        return h.router().completeWithRequestAudited(1L, 10L, "CONTRACT", null, null,
                        "You are a contract test.", List.of(new LlmChatMessage("user", "Hello there")))
                .response().content();
    }
}
