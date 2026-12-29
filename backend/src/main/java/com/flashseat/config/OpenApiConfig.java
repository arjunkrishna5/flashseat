package com.flashseat.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI flashSeatOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("FlashSeat API")
                        .version("1.0.0")
                        .description("High-concurrency event ticketing & flash-sale reservation engine"));
    }
}
