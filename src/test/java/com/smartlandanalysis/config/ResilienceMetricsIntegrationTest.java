package com.smartlandanalysis.config;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "geo.use-real-apis=false")
public class ResilienceMetricsIntegrationTest {

    @Autowired
    private ApplicationContext ctx;

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    void beansAndMetricsRegistered() {
        assertThat(ctx.containsBean("geoCircuitBreaker")).isTrue();
        assertThat(ctx.containsBean("geoRetry")).isTrue();
        assertThat(ctx.containsBean("openMeteoCircuitBreaker")).isTrue();
        assertThat(ctx.containsBean("soilGridsCircuitBreaker")).isTrue();

        // Check that resilience4j gauges were registered for geo-default
        assertThat(meterRegistry.find("resilience4j_circuitbreaker_state").tags("name", "geo-default").gauge()).isNotNull();
        assertThat(meterRegistry.find("resilience4j_retry_attempts_success").tags("name", "geo-default").gauge()).isNotNull();
    }
}
