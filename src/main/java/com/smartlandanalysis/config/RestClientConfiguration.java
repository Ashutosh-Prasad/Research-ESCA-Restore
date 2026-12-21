package com.smartlandanalysis.config;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * Rest Template Configuration
 * 
 * Provides RestTemplate bean for external API calls to ESA WorldCover, JRC Global Surface Water, etc.
 */
@Configuration
public class RestClientConfiguration {

    /**
     * RestTemplate bean for calling external APIs
     */
    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) {
        return builder
            .setConnectTimeout(java.time.Duration.ofSeconds(10))
            .setReadTimeout(java.time.Duration.ofSeconds(30))
            .build();
    }
}
