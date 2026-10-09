package com.interviewme.aichat.springai.guardrail;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 S-041 — the "last user turn" of an outgoing {@link Prompt}: the message the
 * guardrails check and rewrite, and the one the turn reminder is appended to. Same rule as
 * main (the last message with role {@code user}). Prompts are immutable; a replacement
 * returns a copy with the same options.
 */
public final class UserTurns {

    private UserTurns() {
    }

    /** Text of the last {@link UserMessage}, or null when the prompt has none. */
    public static String lastUserText(Prompt prompt) {
        List<Message> messages = prompt.getInstructions();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage user) {
                return user.getText();
            }
        }
        return null;
    }

    /** A copy of {@code prompt} whose last {@link UserMessage} has {@code text}; unchanged when there is none. */
    public static Prompt replaceLastUserText(Prompt prompt, String text) {
        List<Message> messages = new ArrayList<>(prompt.getInstructions());
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage user) {
                messages.set(i, user.mutate().text(text).build());
                return prompt.mutate().messages(messages).build();
            }
        }
        return prompt;
    }
}
