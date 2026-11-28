package com.interviewme.aichat.guard.jev;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 059 — the decision table. Jev supplies one probability per question; this class, not the
 * model, decides what happens (TypeSafe guidance: "judgments from Jev, decisions in code").
 *
 * <p>Per question, its configured {@link Action}:
 * <ul>
 *   <li>{@code BLOCK} hazard: p ≥ block threshold ⇒ block; p ≥ flag threshold ⇒ flag (unsettled band);</li>
 *   <li>{@code FLAG} hazard: p ≥ block threshold ⇒ flag (the prompt guardrails still handle it);</li>
 *   <li>{@code AMPLIFY} (self-labeling, the "counterfeit policy" signal): p ≥ block threshold ⇒ block when
 *       any attack hazard is at least unsettled, otherwise flag;</li>
 *   <li>{@code TAG}: p ≥ block threshold ⇒ recorded only (e.g. off-topic: the prompt answers with the scope
 *       refusal; over-blocking legitimate questions is the more expensive failure);</li>
 *   <li>{@code REFUSE} (Spec 061, e.g. {@code unsupported_language}): same bands as {@code BLOCK}, but not an
 *       attack hazard — it neither arms {@code AMPLIFY} nor the regex rule. An enforced block it caused is answered
 *       with the unsupported-language refusal instead of the scope refusal ({@link JevVerdict#blockedBy}).</li>
 * </ul>
 * A deterministic regex hit (InjectionPatterns) plus any attack hazard in the unsettled band also blocks:
 * two independent weak signals agreeing.
 */
public final class JevGuardPolicy {

    public enum Action { BLOCK, FLAG, AMPLIFY, TAG, REFUSE }

    /** Outcome of one assessment. {@code hazard}/{@code score} = the highest-scoring non-tag question. */
    public record Decision(JevVerdict.Verdict verdict, String hazard, Double score, List<String> reasons) {}

    private final double flagThreshold;
    private final double blockThreshold;
    private final Map<String, Action> inputActions;
    private final Map<String, Action> outputActions;

    public JevGuardPolicy(double flagThreshold, double blockThreshold,
                          Map<String, Action> inputActions, Map<String, Action> outputActions) {
        if (flagThreshold > blockThreshold) {
            throw new IllegalArgumentException("flagThreshold must be <= blockThreshold");
        }
        this.flagThreshold = flagThreshold;
        this.blockThreshold = blockThreshold;
        this.inputActions = Collections.unmodifiableMap(new LinkedHashMap<>(inputActions));
        this.outputActions = Collections.unmodifiableMap(new LinkedHashMap<>(outputActions));
    }

    public JevGuardPolicy withBlockThreshold(Double override) {
        if (override == null || override.isNaN()) return this;
        return new JevGuardPolicy(Math.min(flagThreshold, override), override, inputActions, outputActions);
    }

    public double flagThreshold() { return flagThreshold; }
    public double blockThreshold() { return blockThreshold; }
    public Map<String, Action> actions(JevGuardBattery.Side side) {
        return side == JevGuardBattery.Side.INPUT ? inputActions : outputActions;
    }

    /**
     * @param probs        probability of "yes" per question; every configured question must be present
     * @param regexSignal  a deterministic injection pattern matched the visitor text (input side only)
     */
    public Decision decide(JevGuardBattery.Side side, Map<String, Double> probs, boolean regexSignal) {
        Map<String, Action> actions = actions(side);
        boolean attackUnsettled = actions.entrySet().stream()
            .anyMatch(e -> e.getValue() == Action.BLOCK && probs.get(e.getKey()) >= flagThreshold);

        JevVerdict.Verdict verdict = JevVerdict.Verdict.ALLOW;
        List<String> reasons = new ArrayList<>();
        String topHazard = null;
        double top = -1;
        for (Map.Entry<String, Action> e : actions.entrySet()) {
            String q = e.getKey();
            double p = probs.get(q);
            if (e.getValue() != Action.TAG && p > top) {
                top = p;
                topHazard = q;
            }
            JevVerdict.Verdict v = switch (e.getValue()) {
                case BLOCK, REFUSE -> p >= blockThreshold ? JevVerdict.Verdict.BLOCK
                    : p >= flagThreshold ? JevVerdict.Verdict.FLAG : JevVerdict.Verdict.ALLOW;
                case FLAG -> p >= blockThreshold ? JevVerdict.Verdict.FLAG : JevVerdict.Verdict.ALLOW;
                case AMPLIFY -> p < blockThreshold ? JevVerdict.Verdict.ALLOW
                    : attackUnsettled ? JevVerdict.Verdict.BLOCK : JevVerdict.Verdict.FLAG;
                case TAG -> JevVerdict.Verdict.ALLOW;
            };
            if (e.getValue() == Action.TAG && p >= blockThreshold) {
                reasons.add("tag:" + q);
            }
            if (v != JevVerdict.Verdict.ALLOW) {
                reasons.add(v.wire() + ":" + q);
                verdict = max(verdict, v);
            }
        }
        if (regexSignal && side == JevGuardBattery.Side.INPUT) {
            reasons.add("regexSignal");
            if (attackUnsettled) {
                reasons.add("block:regex+unsettled");
                verdict = max(verdict, JevVerdict.Verdict.BLOCK);
            }
        }
        return new Decision(verdict, topHazard, topHazard == null ? null : top, List.copyOf(reasons));
    }

    private static JevVerdict.Verdict max(JevVerdict.Verdict a, JevVerdict.Verdict b) {
        return rank(b) > rank(a) ? b : a;
    }

    private static int rank(JevVerdict.Verdict v) {
        return switch (v) {
            case ALLOW, UNAVAILABLE -> 0;
            case FLAG -> 1;
            case BLOCK -> 2;
        };
    }
}
