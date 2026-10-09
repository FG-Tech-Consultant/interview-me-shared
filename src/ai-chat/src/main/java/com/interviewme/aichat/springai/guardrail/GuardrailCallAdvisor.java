package com.interviewme.aichat.springai.guardrail;

import com.interviewme.aichat.guardrail.policy.AntiInjectionPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailVerdict;
import com.interviewme.aichat.guardrail.policy.IdentityPolicy;
import com.interviewme.aichat.guardrail.policy.NoMarkdownPolicy;
import com.interviewme.aichat.guardrail.policy.PiiRedactionPolicy;
import com.interviewme.aichat.guardrail.policy.ScopePolicy;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spec 053 S-041 (C14, REQ-014) — the shared guardrail policies
 * ({@code aichat.guardrail.policy.*}) wrapped in one {@link CallAdvisor}. Spring AI has no
 * guardrail API of its own (only {@code SafeGuardAdvisor}, a keyword blocker), so this is
 * the idiomatic place: an advisor sees the outgoing prompt before the model and the
 * response after it.
 *
 * <ul>
 *   <li><b>before</b> — input policies on the last user turn: a {@code Block} short-circuits
 *       the chain and returns a synthetic {@link ChatClientResponse} carrying the policy's
 *       reply text (nothing inside this advisor runs: no retrieval, no model call, no usage
 *       row); the response context gets {@link #BLOCKED_BY}. A {@code Rewrite} changes only
 *       the outgoing prompt copy (the memory advisor, ordered before this one, never sees
 *       it).</li>
 *   <li><b>after</b> — output policies on the answer text: a {@code Block} replaces it with
 *       the policy reply and stops; a {@code Rewrite} replaces it and continues.</li>
 * </ul>
 *
 * <p><b>Order {@value #ORDER}</b>, i.e. OUTSIDE {@code UsageTrackingAdvisor} (0) and
 * {@code FakeLlmAdvisor} (10). This is deliberate parity with main: a blocked turn writes no
 * usage row, the usage row records the model's own answer (before output policies), and the
 * input policies still run when the fake harness answers. (The WP brief suggested order 100,
 * which would sit inside usage tracking and the fake short-circuit and break all three.)
 *
 * <p>Per call, two optional advisor params: {@link #DISABLED} (the Spec 045 toggle keys; a
 * policy is skipped when any of its keys is disabled) and {@link #LISTENER} (receives every
 * non-PASS verdict, e.g. for trace warnings). Policy instances are pure and thread-safe, so
 * one advisor serves every call.
 */
public class GuardrailCallAdvisor implements CallAdvisor {

    public static final int ORDER = -300;

    /** Advisor-context key: {@code Set<String>} of Spec 045 toggle keys turned off for this call. */
    public static final String DISABLED = "im.guardrail.disabled";
    /** Advisor-context key: a {@link Listener} for this call. */
    public static final String LISTENER = "im.guardrail.listener";
    /** Response-context key: name of the input policy that blocked the call (absent = not blocked). */
    public static final String BLOCKED_BY = "im.guardrail.blockedBy";

    /** One policy and the Spec 045 toggle keys that turn it off. */
    public record Gate(GuardrailPolicy policy, Set<String> toggles) {
        public Gate {
            toggles = toggles == null ? Set.of() : Set.copyOf(toggles);
        }

        boolean enabled(Set<String> disabled) {
            for (String key : toggles) {
                if (disabled.contains(key)) return false;
            }
            return true;
        }
    }

    /** Observer of non-PASS verdicts. {@code action} is {@code block} or {@code rewrite}. */
    @FunctionalInterface
    public interface Listener {
        void onVerdict(String policy, String action, String reason, boolean input);
    }

    private final List<Gate> input;
    private final List<Gate> output;

    public GuardrailCallAdvisor(List<Gate> input, List<Gate> output) {
        this.input = List.copyOf(input);
        this.output = List.copyOf(output);
    }

    /**
     * The profile-chat wiring, identical to main's: input anti-injection and scope (both
     * reply with {@code redirect}) then PII redaction; output identity, no-markdown, PII.
     * Each honours the toggle of the prompt block it backs.
     */
    public static GuardrailCallAdvisor profileChat(String redirect) {
        return new GuardrailCallAdvisor(
                List.of(new Gate(new AntiInjectionPolicy(redirect), Set.of("antiInjection")),
                        new Gate(new ScopePolicy(redirect), Set.of("scope", "offTopic")),
                        new Gate(PiiRedactionPolicy.forInput(), Set.of("personalData"))),
                List.of(new Gate(new IdentityPolicy(), Set.of("identity")),
                        new Gate(new NoMarkdownPolicy(), Set.of("noMarkdown")),
                        new Gate(PiiRedactionPolicy.forOutput(), Set.of("personalData"))));
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        Set<String> disabled = disabled(request.context());
        Listener listener = request.context().get(LISTENER) instanceof Listener l ? l : null;

        // ── before: input policies on the last user turn ──
        String original = UserTurns.lastUserText(request.prompt());
        String text = original;
        if (text != null) {
            for (Gate gate : input) {
                if (!gate.enabled(disabled)) continue;
                GuardrailVerdict verdict = gate.policy().check(text);
                if (verdict instanceof GuardrailVerdict.Block block) {
                    notify(listener, gate, "block", block.reason(), true);
                    return blocked(request, gate.policy().name(), block.replyText());
                }
                if (verdict instanceof GuardrailVerdict.Rewrite rewrite) {
                    notify(listener, gate, "rewrite", null, true);
                    text = rewrite.newText();
                }
            }
        }
        ChatClientRequest outgoing = text != null && !text.equals(original)
                ? request.mutate().prompt(UserTurns.replaceLastUserText(request.prompt(), text)).build()
                : request;

        ChatClientResponse response = chain.nextCall(outgoing);

        // ── after: output policies on the answer ──
        ChatResponse chat = response.chatResponse();
        Generation generation = chat == null ? null : chat.getResult();
        String answer = generation == null || generation.getOutput() == null ? null : generation.getOutput().getText();
        if (answer == null) {
            return response;
        }
        String guarded = answer;
        for (Gate gate : output) {
            if (!gate.enabled(disabled)) continue;
            GuardrailVerdict verdict = gate.policy().check(guarded);
            if (verdict instanceof GuardrailVerdict.Block block) {
                notify(listener, gate, "block", block.reason(), false);
                guarded = block.replyText();
                break;
            }
            if (verdict instanceof GuardrailVerdict.Rewrite rewrite) {
                notify(listener, gate, "rewrite", null, false);
                guarded = rewrite.newText();
            }
        }
        if (guarded.equals(answer)) {
            return response;
        }
        List<Generation> generations = new ArrayList<>(chat.getResults());
        generations.set(generations.indexOf(generation),
                new Generation(new AssistantMessage(guarded), generation.getMetadata()));
        ChatResponse rewritten = ChatResponse.builder().from(chat).generations(generations).build();
        return response.mutate().chatResponse(rewritten).build();
    }

    private static ChatClientResponse blocked(ChatClientRequest request, String policy, String replyText) {
        ChatResponse chat = ChatResponse.builder()
                .generations(List.of(new Generation(new AssistantMessage(replyText))))
                .build();
        Map<String, Object> ctx = new HashMap<>(request.context());
        ctx.put(BLOCKED_BY, policy);
        return ChatClientResponse.builder().chatResponse(chat).context(ctx).build();
    }

    @SuppressWarnings("unchecked")
    private static Set<String> disabled(Map<String, Object> ctx) {
        return ctx.get(DISABLED) instanceof Set<?> s ? (Set<String>) s : Set.of();
    }

    private static void notify(Listener listener, Gate gate, String action, String reason, boolean input) {
        if (listener != null) {
            listener.onVerdict(gate.policy().name(), action, reason, input);
        }
    }

    @Override
    public String getName() {
        return "GuardrailCallAdvisor";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
