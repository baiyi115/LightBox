package com.natsu.lightbox.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true", matchIfMissing = true)
public class OpenApiConfig {

    @Bean
    public OpenAPI lightBoxOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("LightBox API")
                        .version("v1")
                        .description("Backend APIs for the LightBox personal knowledge base."));
    }
}
