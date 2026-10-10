package com.interviewme.aichat.springai.guardrail;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.Map;

/**
 * Spec 053 S-041 (C14) — the "sandwich" turn reminder as a {@link CallAdvisor}: appends
 * {@code "\n\n[<reminder>]"} to the LAST user message of the OUTGOING prompt only.
 *
 * <p>This is the only guardrail piece in the chain, and it is prompt text: guardrails are
 * enforced by the model (spec 053 1.1.0), never by an advisor that blocks or rewrites.
 *
 * <p>Ordered after {@code MessageChatMemoryAdvisor} (and after the retrieval step), so the memory advisor has already captured the visitor's text before the
 * reminder exists, and the retrieval query never contains it. Together with the read-only
 * {@code ChatMessageMemoryRepository} this is what keeps the reminder out of storage: on
 * Spring AI a prompt change made by an advisor never reaches the memory unless the memory
 * advisor runs after it.
 *
 * <p>Per call, the reminder text comes from the advisor param {@link #REMINDER}; absent or
 * blank means no reminder (instructions not loaded, or the Spec 045 {@code scope} /
 * {@code offTopic} toggle is off).
 */
public class TurnReminderAdvisor implements CallAdvisor {

    /** Advisor-context key: the reminder text for this call (a {@code String}). */
    public static final String REMINDER = "im.turnReminder";

    /** After the memory advisor and the retrieval step ({@code -200}); before usage tracking (0). */
    public static final int ORDER = -100;

    /** The exact sandwich format main used: {@code content + "\n\n[" + reminder + "]"}. */
    public static String remind(String content, String reminder) {
        return content + "\n\n[" + reminder + "]";
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        String reminder = reminder(request.context());
        if (reminder == null) {
            return chain.nextCall(request);
        }
        Prompt prompt = request.prompt();
        String last = UserTurns.lastUserText(prompt);
        if (last == null) {
            return chain.nextCall(request);
        }
        Prompt reinforced = UserTurns.replaceLastUserText(prompt, remind(last, reminder));
        return chain.nextCall(request.mutate().prompt(reinforced).build());
    }

    private static String reminder(Map<String, Object> ctx) {
        return ctx.get(REMINDER) instanceof String s && !s.isBlank() ? s : null;
    }

    @Override
    public String getName() {
        return "TurnReminderAdvisor";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
