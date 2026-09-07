package com.interviewme.security;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Set;

public record OAuth2Principal(
    Long tenantId,
    Long userId,
    String clientId,
    Set<String> scopes
) {
    public static OAuth2Principal from(Jwt jwt) {
        String scope = jwt.getClaimAsString("scope");
        Set<String> scopes = scope == null || scope.isBlank()
            ? Set.of()
            : Set.of(scope.split(" "));
        return new OAuth2Principal(
            // Nimbus JSON deserializes integer claims as Integer when they fit
            // in 32 bits and as Long otherwise. Direct cast (Long) crashes
            // with ClassCastException for small tenantIds — surface 500 to
            // the client. Resolve via Number to absorb either type.
            asLong(jwt.getClaim("tenant_id")),
            asLong(jwt.getClaim("user_id")),
            jwt.getClaimAsString("client_id"),
            scopes
        );
    }

    private static Long asLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
