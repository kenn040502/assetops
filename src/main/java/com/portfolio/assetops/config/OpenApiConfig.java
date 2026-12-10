package com.portfolio.assetops.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Title and description for the generated OpenAPI document ({@code /v3/api-docs}, {@code /swagger-ui.html}). */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    @Bean
    OpenAPI assetOpsOpenApi() {
        return new OpenAPI().info(new Info()
                .title("AssetOps API")
                .version("v1")
                .description("""
                        Asset register, work orders, maintenance plans, inspections, reports and audit log.
                        Session authentication: sign in through the web login first; mutating requests need the \
                        CSRF token in the X-CSRF-TOKEN header. Errors use RFC 9457 problem details. \
                        Portfolio project with fictional data only.""")
                .license(new License().name("Portfolio project, not for production use")));
    }
}
