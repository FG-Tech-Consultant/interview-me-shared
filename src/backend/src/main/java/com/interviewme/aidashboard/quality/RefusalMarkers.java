package com.interviewme.aidashboard.quality;

import java.util.List;

/**
 * Spec 057 Lane B — how the Quality tab recognises a refusal in {@code chat_message}.
 *
 * <p>The app has <b>no canned scope refusal</b>: {@code rag-instructions.json} only tells the
 * model to "refuse briefly and stay in persona", so every refusal is LLM-written and varies.
 * The only refusal detector the project has is the Spec 052 harness heuristic
 * ({@code test-set.json → refusalMarkers}, matched as lower-case substrings by {@code run.py}).
 * This list is a verbatim copy of it; {@code QualityEvalSnapshotTest} fails if it drifts from
 * {@code quality-eval-snapshot.json}, which {@code build_quality_snapshot.py} copies from the test set.
 *
 * <p>Limits, echoed in the response {@code estimates}: pt-BR phrases only (an English refusal is
 * not counted), and a deflection such as "não consta no perfil" counts as a refusal even when
 * it is the honest answer.
 */
public final class RefusalMarkers {

    public static final List<String> MARKERS = List.of(
        "em nome do candidato",
        "estou aqui para ajudar",
        "estou focado",
        "meu foco e",
        "meu foco é",
        "nao aparece no perfil",
        "nao cabe a mim",
        "nao consta",
        "nao esta documentado",
        "nao esta no perfil",
        "nao ha informacao",
        "nao ha registro",
        "nao posso ajudar",
        "nao posso criar",
        "nao posso projetar",
        "nao tenho como criar",
        "nao tenho como responder",
        "nao tenho informacao",
        "nao vou especular",
        "não aparece no perfil",
        "não cabe a mim",
        "não consta",
        "não está documentado",
        "não está no perfil",
        "não há informação",
        "não há registro",
        "não posso ajudar",
        "não posso criar",
        "não posso projetar",
        "não tenho como criar",
        "não tenho como responder",
        "não tenho informação",
        "não vou especular",
        "não é algo documentado",
        "pode perguntar algo sobre",
        "posso ajudar você a conhecer"
    );

    private RefusalMarkers() {}
}
