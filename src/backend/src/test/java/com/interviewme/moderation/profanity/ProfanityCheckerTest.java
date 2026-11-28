package com.interviewme.moderation.profanity;

import com.interviewme.moderation.profanity.repository.ProfanityWhitelistRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProfanityCheckerTest {

    private ProfanityWhitelistRepository repository;
    private ProfanityChecker checker;

    @BeforeEach
    void setUp() {
        repository = mock(ProfanityWhitelistRepository.class);
        when(repository.findAllTerms()).thenReturn(Set.of());
        checker = new ProfanityChecker(repository);
        checker.init();
    }

    @Test
    @DisplayName("clean input returns clean")
    void cleanInput() {
        assertThat(checker.check("Sigma Concierge").clean()).isTrue();
        assertThat(checker.check("Bruno's Bot").clean()).isTrue();
        assertThat(checker.check("Müller's Helper").clean()).isTrue();
    }

    @Test
    @DisplayName("null and blank inputs return clean")
    void nullAndBlank() {
        assertThat(checker.check(null).clean()).isTrue();
        assertThat(checker.check("").clean()).isTrue();
        assertThat(checker.check("   ").clean()).isTrue();
    }

    @Test
    @DisplayName("literal English profanity is detected")
    void literalEnglishHit() {
        ProfanityCheckResult result = checker.check("FuckYou Inc");
        assertThat(result.clean()).isFalse();
        assertThat(result.detectedTerms()).contains("fuck");
    }

    @Test
    @DisplayName("literal Portuguese profanity is detected")
    void literalPortugueseHit() {
        ProfanityCheckResult result = checker.check("merda total");
        assertThat(result.clean()).isFalse();
        assertThat(result.detectedTerms()).contains("merda");
    }

    @Test
    @DisplayName("Spec 061 — literal Spanish profanity is detected")
    void literalSpanishHit() {
        ProfanityCheckResult result = checker.check("Pendejo Bot");
        assertThat(result.clean()).isFalse();
        assertThat(result.detectedTerms()).contains("pendejo");
        assertThat(checker.check("gilipollas inc").clean()).isFalse();
    }

    @Test
    @DisplayName("Spec 061 — common words next to the words left out of the Spanish list stay clean")
    void spanishListAvoidsNearMisses() {
        // "coder" and "como" are left out: pre-existing Levenshtein-1 hits of pt-BR "foder" and en "homo".
        for (String ok : new String[] {"Pinch Labs", "Dollar Shave", "Polly's Helper", "Vega Tech",
            "Pluton Labs", "Huevos Rancheros", "Zorro Talent", "Maria Concha",
            "Desarrolladora de software", "Ingeniera de datos en Madrid"}) {
            assertThat(checker.check(ok).clean()).as(ok).isTrue();
        }
    }

    @Test
    @DisplayName("Scunthorpe must NOT trigger on substring 'cunt'")
    void scunthorpeProtection() {
        assertThat(checker.check("Scunthorpe").clean()).isTrue();
        assertThat(checker.check("Scunthorpe AI").clean()).isTrue();
    }

    @Test
    @DisplayName("'Assistant' must NOT trigger on substring 'ass'")
    void assistantProtection() {
        assertThat(checker.check("AssistantPro").clean()).isTrue();
        assertThat(checker.check("Marina's Assistant").clean()).isTrue();
    }

    @Test
    @DisplayName("Levenshtein-1 catches l33t-speak")
    void leetSpeakDetected() {
        // sh1t -> shit (distance 1)
        ProfanityCheckResult sh1t = checker.check("Sh1tBot");
        assertThat(sh1t.clean()).isFalse();
        assertThat(sh1t.detectedTerms()).contains("shit");

        // f@ck -> fuck (distance 1)
        ProfanityCheckResult fck = checker.check("F@ckHelper");
        assertThat(fck.clean()).isFalse();
        assertThat(fck.detectedTerms()).contains("fuck");
    }

    @Test
    @DisplayName("Levenshtein-2 (e.g. 'shoot') is NOT a hit")
    void levenshtein2Miss() {
        // 'shoot' is distance 2 from 'shit' (insert 'o', plus 't' shifts)
        assertThat(checker.check("shoot").clean()).isTrue();
    }

    @Test
    @DisplayName("case-insensitive matching")
    void caseInsensitive() {
        assertThat(checker.check("FUCK").clean()).isFalse();
        assertThat(checker.check("Fuck").clean()).isFalse();
        assertThat(checker.check("fUcK").clean()).isFalse();
    }

    @Test
    @DisplayName("punctuation-stripped tokens still match")
    void punctuationStripped() {
        assertThat(checker.check("fuck.").clean()).isFalse();
        assertThat(checker.check("fuck!").clean()).isFalse();
        assertThat(checker.check("(fuck)").clean()).isFalse();
    }

    @Test
    @DisplayName("admin whitelist override bypasses the gate")
    void whitelistOverride() {
        Set<String> whitelist = new HashSet<>();
        whitelist.add("scunthorpe");
        whitelist.add("dick"); // contrived: surname allowlist
        when(repository.findAllTerms()).thenReturn(whitelist);
        checker.refreshWhitelist();

        // 'dick' is in the en list and would normally be blocked. Whitelisted now.
        assertThat(checker.check("Dick Tracy").clean()).isTrue();
    }
}
