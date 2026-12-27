package com.smartlandanalysis.geo.service;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class Resilience4jCircuitBreakerTest {

    @Test
    public void circuitBreakerOpensAfterRepeatedFailures() {
        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.custom()
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(1))
            .permittedNumberOfCallsInHalfOpenState(1)
            .slidingWindowSize(4)
            .minimumNumberOfCalls(2)
            .build();

        CircuitBreaker cb = CircuitBreaker.of("test-cb", cbCfg);

        // Simulate 4 calls where 3 fail -> 75% failure rate -> above 50% threshold
        for (int i = 0; i < 3; i++) {
            try {
                CircuitBreaker.decorateRunnable(cb, () -> { throw new RuntimeException("fail"); }).run();
            } catch (Exception ignored) {}
        }

        assertEquals(CircuitBreaker.State.OPEN, cb.getState());
    }
}
