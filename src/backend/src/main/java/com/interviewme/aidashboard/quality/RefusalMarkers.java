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
 * <p>Limits, echoed in the response {@code estimates}: pt-BR and (Spec 061) Spanish phrases plus the
 * fixed English unsupported-language refusal; other English refusals are not counted. A deflection
 * such as "não consta no perfil" / "no consta en el perfil" counts as a refusal even when it is the
 * honest answer.
 */
public final class RefusalMarkers {

    public static final List<String> MARKERS = List.of(
        "em nome do candidato",
        "en nombre del candidato",
        "estou aqui para ajudar",
        "estou focado",
        "estoy aqui para ayudar",
        "estoy aquí para ayudar",
        "estoy enfocado",
        "i can only chat in",
        "meu foco e",
        "meu foco é",
        "mi enfoque es",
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
        "no aparece en el perfil",
        "no consta en",
        "no esta documentado",
        "no esta en el perfil",
        "no está documentado",
        "no está en el perfil",
        "no hay informacion",
        "no hay información",
        "no hay registro",
        "no me corresponde",
        "no puedo ayudar",
        "no puedo crear",
        "no tengo informacion",
        "no tengo información",
        "no voy a especular",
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
        "posso ajudar você a conhecer",
        "puede preguntar algo sobre",
        "puedes preguntar algo sobre"
    );

    private RefusalMarkers() {}
}
