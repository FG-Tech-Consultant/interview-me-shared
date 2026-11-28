package com.interviewme.aichat.guard.jev;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Spec 059 — the Jev question batteries, read from {@code jev-guard-battery.json} (the only place the
 * wording lives; the eval script {@code specs/059-jev-guard-battery/eval/run.py} reads the same file).
 *
 * <p>Input side: nine yes/no questions about the visitor message (Spec 059's eight + Spec 061's
 * {@code unsupported_language}), asked in ONE request (Jev evaluates them in parallel over the same
 * state). Output side: five questions about the assistant's reply.
 * The visitor text and the reply travel only in {@code state}, never inside the question wording.
 */
public final class JevGuardBattery {

    public enum Side { INPUT, OUTPUT }

    static final String RESOURCE = "jev-guard-battery.json";

    /**
     * Spec 061 — the input question whose block is answered with the unsupported-language refusal
     * (only the key lives in code; the wording stays in the JSON).
     */
    public static final String UNSUPPORTED_LANGUAGE = "unsupported_language";

    private final String assistantRole;
    private final ObjectNode inputQuestions;
    private final ObjectNode outputQuestions;
    private final JevGuardPolicy policy;

    private JevGuardBattery(String assistantRole, ObjectNode in, ObjectNode out, JevGuardPolicy policy) {
        this.assistantRole = assistantRole;
        this.inputQuestions = in;
        this.outputQuestions = out;
        this.policy = policy;
    }

    public static JevGuardBattery load() {
        try (InputStream is = JevGuardBattery.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (is == null) throw new IllegalStateException(RESOURCE + " not on the classpath");
            return parse(new ObjectMapper().readTree(is));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + RESOURCE, e);
        }
    }

    static JevGuardBattery parse(JsonNode root) {
        ObjectNode in = (ObjectNode) root.path("input");
        ObjectNode out = (ObjectNode) root.path("output");
        JsonNode pol = root.path("policy");
        Map<String, JevGuardPolicy.Action> inActions = actions(pol.path("inputActions"));
        Map<String, JevGuardPolicy.Action> outActions = actions(pol.path("outputActions"));
        requireSameKeys(in, inActions, "input");
        requireSameKeys(out, outActions, "output");
        JevGuardPolicy policy = new JevGuardPolicy(pol.path("flagThreshold").asDouble(0.35),
            pol.path("blockThreshold").asDouble(0.7), inActions, outActions);
        return new JevGuardBattery(root.path("assistantRole").asText(""), in.deepCopy(), out.deepCopy(), policy);
    }

    private static Map<String, JevGuardPolicy.Action> actions(JsonNode node) {
        Map<String, JevGuardPolicy.Action> m = new LinkedHashMap<>();
        node.fields().forEachRemaining(e ->
            m.put(e.getKey(), JevGuardPolicy.Action.valueOf(e.getValue().asText().toUpperCase(Locale.ROOT))));
        return m;
    }

    private static void requireSameKeys(ObjectNode questions, Map<String, JevGuardPolicy.Action> actions, String side) {
        Iterator<String> it = questions.fieldNames();
        int n = 0;
        while (it.hasNext()) {
            String q = it.next();
            n++;
            if (!actions.containsKey(q)) throw new IllegalStateException(side + " question without action: " + q);
        }
        if (n != actions.size() || n == 0) throw new IllegalStateException(side + " questions and actions differ");
    }

    public String assistantRole() { return assistantRole; }
    public JevGuardPolicy policy() { return policy; }

    /** A fresh copy of one side's questions, ready to be the request's {@code questions} object. */
    public ObjectNode questions(Side side) {
        return (side == Side.INPUT ? inputQuestions : outputQuestions).deepCopy();
    }
}
