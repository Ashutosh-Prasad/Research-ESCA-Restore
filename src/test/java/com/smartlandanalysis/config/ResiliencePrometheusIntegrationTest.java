package com.smartlandanalysis.config;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"geo.use-real-apis=false"})
public class ResiliencePrometheusIntegrationTest {

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    void meterRegistryContainsResilienceMetrics() {
        assertThat(meterRegistry.find("resilience4j_circuitbreaker_state").meter()).isNotNull();
        assertThat(meterRegistry.find("resilience4j_retry_attempts_success").meter()).isNotNull();
        // ensure a geo-default tag exists on any resilience metric
        assertThat(meterRegistry.getMeters().stream().anyMatch(m -> m.getId().getTags().stream().anyMatch(t -> "name".equals(t.getKey()) && "geo-default".equals(t.getValue())))).isTrue();
    }
}
