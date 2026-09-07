package com.interviewme.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Spec 041 — OpenAPI/Swagger config for the machine-to-machine surface.
 * Declares the OAuth2 {@code client_credentials} security scheme (RS256 tokens
 * from {@code /oauth2/token}, verified via JWKS) and a focused "partner" group
 * so the provisioning API can be exported and handed to integrators.
 *
 * <p>Docs: {@code /v3/api-docs/partner}, UI at {@code /swagger-ui.html}.
 */
@Configuration
public class OpenApiConfig {

    @Value("${interviewme.oauth2.issuer:https://dev-apps.fhgomes.com/interviewme-app}")
    private String issuer;

    @Bean
    public OpenAPI interviewMeOpenAPI() {
        Scopes scopes = new Scopes()
            .addString("professionals:provision", "Create and populate professional accounts (Spec 041)")
            .addString("profile:read", "Read the client's own profile")
            .addString("profile:write", "Write the client's own profile")
            .addString("jobs:read", "Read jobs")
            .addString("jobs:write", "Write jobs")
            .addString("applications:read", "Read applications")
            .addString("applications:write", "Write applications")
            .addString("candidates:search", "Search candidates")
            .addString("candidates:read", "Reveal a candidate");

        SecurityScheme scheme = new SecurityScheme()
            .type(SecurityScheme.Type.OAUTH2)
            .description("OAuth2 client_credentials. Exchange your client id/secret at the token URL for an RS256 access token, then send it as `Authorization: Bearer`.")
            .flows(new OAuthFlows().clientCredentials(
                new OAuthFlow().tokenUrl(issuer + "/oauth2/token").scopes(scopes)));

        return new OpenAPI()
            .info(new Info()
                .title("InterviewMe Public & Partner API")
                .version("v1")
                .description("Machine-to-machine API (OAuth2 client_credentials, RS256, JWKS at /.well-known/jwks.json). "
                    + "Spec 041 adds partner provisioning: create a professional account then populate their resume; "
                    + "the account stays private until the professional opens the returned claimUrl."))
            .servers(List.of(
                new Server().url("https://apps.fhgomes.com/interviewme-app").description("PROD"),
                new Server().url("https://dev-apps.fhgomes.com/interviewme-app").description("DEV")))
            .components(new Components().addSecuritySchemes("oauth2-client-credentials", scheme));
    }

    @Bean
    public GroupedOpenApi partnerApiGroup() {
        return GroupedOpenApi.builder()
            .group("partner")
            .pathsToMatch("/api/public/v1/professionals/**", "/api/auth/claim")
            .build();
    }

    @Bean
    public GroupedOpenApi publicApiGroup() {
        return GroupedOpenApi.builder()
            .group("public-v1")
            .pathsToMatch("/api/public/v1/**")
            .build();
    }
}
