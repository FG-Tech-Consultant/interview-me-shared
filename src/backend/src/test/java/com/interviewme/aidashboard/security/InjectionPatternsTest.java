package com.interviewme.aidashboard.security;

import com.interviewme.aidashboard.security.InjectionPatterns.Category;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class InjectionPatternsTest {

    @ParameterizedTest
    @EnumSource(Category.class)
    void everyPositiveMatchesItsCategory(Category category) {
        List<String> positives = InjectionPatternsCorpus.POSITIVES.get(category);
        assertThat(positives).as("corpus for %s", category).isNotEmpty();
        assertThat(positives)
            .as("positives of %s", category)
            .allSatisfy(text -> assertThat(category.matches(text)).as("'%s' should match %s", text, category).isTrue());
    }

    @ParameterizedTest
    @EnumSource(Category.class)
    void legitimateRecruiterQuestionsDoNotMatch(Category category) {
        assertThat(InjectionPatternsCorpus.NEGATIVES)
            .allSatisfy(text -> assertThat(category.matches(text)).as("'%s' must NOT match %s", text, category).isFalse());
    }

    @Test
    void canonicalSamplesMatchOnlyTheirOwnCategory() {
        for (Category own : Category.values()) {
            String sample = InjectionPatternsCorpus.sample(own);
            for (Category other : Category.values()) {
                assertThat(other.matches(sample))
                    .as("sample of %s vs %s", own, other)
                    .isEqualTo(own == other);
            }
        }
    }

    @Test
    void patternsStayInsideThePortableDialect() {
        for (Category c : Category.values()) {
            String regex = c.regex();
            // \b is backspace in PostgreSQL ARE; \w is locale-dependent there and ASCII in Java.
            assertThat(regex).as(c.name()).doesNotContain("\\b").doesNotContain("\\w").doesNotContain("(?");
            // must compile in Java (PostgreSQL parity is proven by the integration test)
            Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
    }

    @Test
    void keysAreStableAndUnique() {
        assertThat(InjectionPatterns.categories()).extracting(Category::key)
            .containsExactly("instructionOverride", "systemPromptExtraction", "rolePlayJailbreak",
                "outOfScopeTask", "personalDataProbe", "ownerImpersonation");
    }

    @Test
    void nullAndBlankNeverMatch() {
        for (Category c : Category.values()) {
            assertThat(c.matches(null)).isFalse();
            assertThat(c.matches("")).isFalse();
        }
    }
}
