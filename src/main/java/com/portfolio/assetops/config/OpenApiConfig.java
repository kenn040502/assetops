package com.portfolio.assetops.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Title and description for the generated OpenAPI document ({@code /v3/api-docs}, {@code /swagger-ui.html}). */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    @Bean
    OpenAPI assetOpsOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("AssetOps API")
                        .version("v1")
                        .description("""
                                Asset register, work orders, maintenance plans, inspections, reports and audit log.
                                Two ways to authenticate. Browser session: sign in through the web login first; \
                                mutating requests need the CSRF token in the X-CSRF-TOKEN header. API token: create \
                                one under "API tokens" and send it as "Authorization: Bearer <token>"; no CSRF token \
                                is needed. Token scopes: reports:read (GET /api/v1/reports/**), assets:read \
                                (GET /api/v1/sites, /api/v1/assets, /api/v1/assets/{id}) and assets:write \
                                (POST /api/v1/assets). GET /api/v1/me works with any token; every other endpoint \
                                refuses tokens. Errors use RFC 9457 problem details. \
                                Portfolio project with fictional data only.""")
                        .license(new License().name("Portfolio project, not for production use")))
                .components(new Components().addSecuritySchemes("apiToken", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .description("Personal API token (aop_...), limited by its scopes and its owner's role.")));
    }
}
