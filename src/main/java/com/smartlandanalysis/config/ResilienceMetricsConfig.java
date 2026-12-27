package com.smartlandanalysis.config;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;

@Configuration
public class ResilienceMetricsConfig {

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired(required = false)
    private CircuitBreaker geoCircuitBreaker;

    @Autowired(required = false)
    private CircuitBreaker openMeteoCircuitBreaker;

    @Autowired(required = false)
    private CircuitBreaker soilGridsCircuitBreaker;

    @Autowired(required = false)
    private CircuitBreaker overpassCircuitBreaker;

    @Autowired(required = false)
    private CircuitBreaker nasaCircuitBreaker;

    @Autowired(required = false)
    private Retry geoRetry;

    @Autowired(required = false)
    private Retry openMeteoRetry;

    @Autowired(required = false)
    private Retry soilGridsRetry;

    @Autowired(required = false)
    private Retry overpassRetry;

    @Autowired(required = false)
    private Retry nasaRetry;

    @PostConstruct
    public void registerMetrics() {
        registerCircuit(geoCircuitBreaker, "geo-default");
        registerCircuit(openMeteoCircuitBreaker, "openmeteo");
        registerCircuit(soilGridsCircuitBreaker, "soilgrids");
        registerCircuit(overpassCircuitBreaker, "overpass");
        registerCircuit(nasaCircuitBreaker, "nasa");

        registerRetry(geoRetry, "geo-default");
        registerRetry(openMeteoRetry, "openmeteo");
        registerRetry(soilGridsRetry, "soilgrids");
        registerRetry(overpassRetry, "overpass");
        registerRetry(nasaRetry, "nasa");
    }

    private void registerCircuit(CircuitBreaker cb, String name) {
        if (cb == null) return;
        meterRegistry.gauge("resilience4j_circuitbreaker_state", Tags.of("name", name), cb, c -> {
            switch (c.getState()) {
                case CLOSED: return 0.0;
                case HALF_OPEN: return 1.0;
                case OPEN: return 2.0;
                default: return -1.0;
            }
        });
        meterRegistry.gauge("resilience4j_circuitbreaker_failure_rate", Tags.of("name", name), cb, c -> (double) c.getMetrics().getFailureRate());
        meterRegistry.gauge("resilience4j_circuitbreaker_buffered_calls", Tags.of("name", name), cb, c -> (double) c.getMetrics().getNumberOfBufferedCalls());
    }

    private void registerRetry(Retry retry, String name) {
        if (retry == null) return;
        meterRegistry.gauge("resilience4j_retry_attempts_success", Tags.of("name", name), retry, r -> (double) r.getMetrics().getNumberOfSuccessfulCallsWithRetryAttempt());
        meterRegistry.gauge("resilience4j_retry_attempts_failed", Tags.of("name", name), retry, r -> (double) r.getMetrics().getNumberOfFailedCallsWithRetryAttempt());
    }
}
