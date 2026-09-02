package com.ledgerline.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI ledgerlineOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Ledgerline API")
                .description("Trade settlement and reconciliation service: double-entry ledger, "
                        + "T+1 settlement lifecycle, transactional outbox, and break reconciliation.")
                .version("v1")
                .contact(new Contact().name("Ledgerline")));
    }
}
