package com.interviewme.aichat.observability;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PseudonymizerTest {

    private static final String KEY = "test-key-test-key-test-key-test-key-0001";

    @Test
    void stable_keyed_namespaced_andNeverContainsTheRawId() {
        Pseudonymizer p = new Pseudonymizer(KEY);
        String token = "0f4b3c2a-1111-2222-3333-444455556666";

        String a = p.of("chat_session", token);
        assertThat(a).startsWith("cs-").hasSize(3 + 16).doesNotContain("0f4b3c2a");
        assertThat(p.of("chat_session", token)).isEqualTo(a);                 // stable → forget-me can recompute
        assertThat(p.of("visitor", 42L)).startsWith("v-").isNotEqualTo(p.of("user", 42L)); // namespaced
        assertThat(new Pseudonymizer(KEY.replace('1', '2')).of("chat_session", token)).isNotEqualTo(a); // keyed
    }

    @Test
    void nullOrBlankIdHasNoPseudonym() {
        Pseudonymizer p = new Pseudonymizer(KEY);
        assertThat(p.of("visitor", null)).isNull();
        assertThat(p.of("visitor", " ")).isNull();
    }

    @Test
    void refusesAWeakOrMissingKey() {
        assertThatThrownBy(() -> new Pseudonymizer(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Pseudonymizer("short")).isInstanceOf(IllegalArgumentException.class);
    }
}
