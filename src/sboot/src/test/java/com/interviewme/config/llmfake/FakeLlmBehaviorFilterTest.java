package com.interviewme.config.llmfake;

import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 037 — verifies that {@link FakeLlmBehaviorFilter} correctly parses
 * {@code X-Test-Llm-Behavior} + {@code X-Test-Llm-Slow-Ms}, populates the
 * {@link FakeLlmHolder}, and ALWAYS clears it in a {@code finally} block
 * (R2 — thread-local leak across requests).
 */
class FakeLlmBehaviorFilterTest {

    private final FakeLlmBehaviorFilter filter = new FakeLlmBehaviorFilter();

    @AfterEach
    void clear() {
        FakeLlmHolder.clear();
    }

    @Test
    void noHeader_doesNotPopulateHolder() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilterInternal(req, res, captureHolderDuringChain(observed -> {
            assertThat(observed).isNull();
        }));

        assertThat(FakeLlmHolder.current()).isNull();
    }

    @Test
    void knownBehaviorHeader_populatesHolder_thenClearsAfterChain() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Test-Llm-Behavior", "unavailable");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<FakeLlmHolder.Selection> duringChain = new AtomicReference<>();
        filter.doFilterInternal(req, res, captureHolderDuringChain(duringChain::set));

        assertThat(duringChain.get()).isNotNull();
        assertThat(duringChain.get().behavior()).isEqualTo(FakeLlmBehavior.UNAVAILABLE);
        // R2: finally block must clear the thread-local AFTER chain returns.
        assertThat(FakeLlmHolder.current()).isNull();
    }

    @Test
    void slowBehavior_withCustomSlowMsHeader_carriesValue() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Test-Llm-Behavior", "slow");
        req.addHeader("X-Test-Llm-Slow-Ms", "750");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<FakeLlmHolder.Selection> duringChain = new AtomicReference<>();
        filter.doFilterInternal(req, res, captureHolderDuringChain(duringChain::set));

        assertThat(duringChain.get().behavior()).isEqualTo(FakeLlmBehavior.SLOW);
        assertThat(duringChain.get().slowMs()).isEqualTo(750L);
    }

    @Test
    void slowMsHeader_outOfRange_isClampedToMax() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Test-Llm-Behavior", "slow");
        req.addHeader("X-Test-Llm-Slow-Ms", "999999");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<FakeLlmHolder.Selection> duringChain = new AtomicReference<>();
        filter.doFilterInternal(req, res, captureHolderDuringChain(duringChain::set));

        assertThat(duringChain.get().slowMs()).isEqualTo(30_000L);
    }

    @Test
    void unknownBehaviorHeader_fallsBackToOk() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Test-Llm-Behavior", "explode");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<FakeLlmHolder.Selection> duringChain = new AtomicReference<>();
        filter.doFilterInternal(req, res, captureHolderDuringChain(duringChain::set));

        // Unknown values DO populate the holder (parser returns OK), so the
        // decorator hook still synthesizes — preserving deterministic behavior
        // even on bad headers (AC-11). Filter ALSO emits a WARN log.
        assertThat(duringChain.get().behavior()).isEqualTo(FakeLlmBehavior.OK);
    }

    @Test
    void chainThrows_holderStillCleared() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Test-Llm-Behavior", "garbage");
        MockHttpServletResponse res = new MockHttpServletResponse();

        FilterChain throwingChain = (request, response) -> {
            throw new ServletException("downstream blew up");
        };

        assertThatThrownBy(() -> filter.doFilterInternal(req, res, throwingChain))
            .isInstanceOf(ServletException.class);

        // R2: finally block fires even on exception path.
        assertThat(FakeLlmHolder.current()).isNull();
    }

    private FilterChain captureHolderDuringChain(java.util.function.Consumer<FakeLlmHolder.Selection> sink) {
        return (req, res) -> sink.accept(FakeLlmHolder.current());
    }
}
