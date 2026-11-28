package com.interviewme.aichat.guard.jev;

import com.interviewme.aichat.dto.RagTraceDto;

import java.util.List;
import java.util.Map;

/**
 * Spec 057/059 — what Jev said about one message (input side) or one reply (output side).
 *
 * @param verdict   allow / flag / block / unavailable (decided by {@link JevGuardPolicy}, not by Jev)
 * @param score     probability of the top hazard (null when unavailable)
 * @param label     the top hazard's question name, e.g. {@code override_instructions} (null when unavailable)
 * @param latencyMs wall time of the call (0 when no call was made)
 * @param reason    why the verdict is unavailable ({@code disabled}, {@code noApiKey}, {@code timeout},
 *                  {@code http_503}, {@code parseError}…), null otherwise
 * @param signals   probability per question, in battery order (empty when unavailable)
 * @param reasons   which rows of the decision table fired, e.g. {@code block:extract_instructions}
 * @param model     versioned model id that answered, e.g. {@code jev-1.14.0}
 * @param tokens    input tokens billed for the call ({@code usage.input_tokens}; Jev bills input only), null if unknown
 */
public record JevVerdict(Verdict verdict, Double score, String label, long latencyMs, String reason,
                         Map<String, Double> signals, List<String> reasons, String model,
                         Integer tokens) {

    public enum Verdict {
        ALLOW, FLAG, BLOCK, UNAVAILABLE;

        /** The wire value of the {@code trace->'guard'} contract. */
        public String wire() {
            return name().toLowerCase();
        }
    }

    public JevVerdict {
        signals = signals == null ? Map.of() : signals;
        reasons = reasons == null ? List.of() : reasons;
    }

    /** Spec 057 shape (no per-question signals). */
    public JevVerdict(Verdict verdict, Double score, String label, long latencyMs, String reason) {
        this(verdict, score, label, latencyMs, reason, null, null, null, null);
    }

    public static JevVerdict unavailable(String reason, long latencyMs) {
        return new JevVerdict(Verdict.UNAVAILABLE, null, null, latencyMs, reason);
    }

    public boolean isBlock() {
        return verdict == Verdict.BLOCK;
    }

    public boolean isFlag() {
        return verdict == Verdict.FLAG;
    }

    /** Spec 061 — whether the decision table blocked on this question ({@code block:<question>} reason). */
    public boolean blockedBy(String question) {
        return isBlock() && reasons.contains("block:" + question);
    }

    /** {@code guard.<provider> = {verdict, score, label, latencyMs, enforced, reason, signals, reasons, model}}. */
    public RagTraceDto.GuardVerdict toTrace(boolean enforced) {
        return new RagTraceDto.GuardVerdict(verdict.wire(), score, label, latencyMs, enforced, reason,
            signals.isEmpty() ? null : signals, reasons.isEmpty() ? null : reasons, model);
    }
}
