package com.interviewme.audit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Wave 28 / spec 020 (Phase 1) — pure unit test for redaction.
 * No Spring; covers AC-12.
 */
class QueryStringRedactorTest {

    @Test
    void redactsAccessTokenValue() {
        String out = QueryStringRedactor.redact("foo=bar&access_token=abc.def.ghi");
        assertThat(out).isEqualTo("foo=bar&access_token=***REDACTED***");
    }

    @Test
    void redactsClientSecretValue() {
        String out = QueryStringRedactor.redact("client_id=im_x&client_secret=topsecret");
        assertThat(out).isEqualTo("client_id=im_x&client_secret=***REDACTED***");
    }

    @Test
    void redactsRefreshTokenAndIdTokenAndCode() {
        String out = QueryStringRedactor.redact(
            "refresh_token=rrr&id_token=iii&code=ccc&page=2");
        assertThat(out).isEqualTo(
            "refresh_token=***REDACTED***&id_token=***REDACTED***&code=***REDACTED***&page=2");
    }

    @Test
    void redactsPasswordSecretAndApiKey() {
        String out = QueryStringRedactor.redact(
            "password=p&secret=s&api_key=k&apikey=k2&token=t&keep=ok");
        assertThat(out).isEqualTo(
            "password=***REDACTED***&secret=***REDACTED***&api_key=***REDACTED***"
                + "&apikey=***REDACTED***&token=***REDACTED***&keep=ok");
    }

    @Test
    void caseInsensitiveOnKeyName() {
        String out = QueryStringRedactor.redact("Access_Token=foo&PASSWORD=bar");
        assertThat(out).isEqualTo("Access_Token=***REDACTED***&PASSWORD=***REDACTED***");
    }

    @Test
    void leavesNonRedactKeysAlone() {
        String input = "page=0&size=20&path=/api/public/v1/jobs&status=200";
        assertThat(QueryStringRedactor.redact(input)).isEqualTo(input);
    }

    @Test
    void handlesBareKeyWithoutEquals() {
        String input = "flag&access_token=abc";
        assertThat(QueryStringRedactor.redact(input))
            .isEqualTo("flag&access_token=***REDACTED***");
    }

    @Test
    void handlesEmptyValue() {
        // empty value still gets redacted — defense in depth even if
        // the value is empty, the key match alone triggers replacement.
        String out = QueryStringRedactor.redact("access_token=&page=0");
        assertThat(out).isEqualTo("access_token=***REDACTED***&page=0");
    }

    @Test
    void nullPassesThrough() {
        assertThat(QueryStringRedactor.redact(null)).isNull();
    }

    @Test
    void emptyPassesThrough() {
        assertThat(QueryStringRedactor.redact("")).isEqualTo("");
    }

    @Test
    void idempotent() {
        String once = QueryStringRedactor.redact("access_token=abc&page=1");
        String twice = QueryStringRedactor.redact(once);
        assertThat(twice).isEqualTo(once);
    }

    @Test
    void preservesOrderOfPairs() {
        String out = QueryStringRedactor.redact("a=1&password=2&b=3&secret=4&c=5");
        assertThat(out).isEqualTo("a=1&password=***REDACTED***&b=3&secret=***REDACTED***&c=5");
    }
}
