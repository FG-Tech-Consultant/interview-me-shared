package com.interviewme.aichat.observability;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** impl/langfuse — client-side masking before export. All inputs are synthetic. */
class ContentMaskerTest {

    private final ContentMasker masked = new ContentMasker(ContentMasker.Mode.MASKED, 10_000);

    @Test
    void masksStructuredIdentifiers() {
        String in = "Sou Visitor A, email alpha@example.test, cel (11) 98765-4321, "
            + "CPF 123.456.789-09, CNPJ 12.345.678/0001-95, cartao 4111 1111 1111 1111, "
            + "perfil https://www.linkedin.com/in/candidate-alpha-123";

        String out = masked.apply(in);

        assertThat(out)
            .doesNotContain("alpha@example.test", "98765-4321", "123.456.789-09",
                "12.345.678/0001-95", "4111 1111", "candidate-alpha-123")
            .contains("<email>", "<phone>", "<cpf>", "<cnpj>", "<card>", "<linkedin-url>");
    }

    @Test
    void leavesOrdinaryTextAndNumbersAlone() {
        String in = "Ele trabalhou de 2019 a 2023 com Java 21 e Spring Boot 3.5 em 3 times.";
        assertThat(masked.apply(in)).isEqualTo(in);
    }

    @Test
    void noneCapturesNothing_fullCapturesVerbatim() {
        assertThat(new ContentMasker(ContentMasker.Mode.NONE, 1000).apply("alpha@example.test")).isNull();
        assertThat(new ContentMasker(ContentMasker.Mode.FULL, 1000).apply("alpha@example.test"))
            .isEqualTo("alpha@example.test");
    }

    @Test
    void truncatesLongContent() {
        String out = new ContentMasker(ContentMasker.Mode.MASKED, 300).apply("x".repeat(1000));
        assertThat(out).startsWith("x".repeat(300)).contains("[truncated 700 chars]");
    }
}
