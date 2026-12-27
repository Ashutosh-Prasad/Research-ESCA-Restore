package com.smartlandanalysis.config;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Map;

@Configuration
@EnableConfigurationProperties(GeoResilienceProperties.class)
public class ResilienceConfig {

    @Autowired
    private GeoResilienceProperties props;

    private CircuitBreaker circuit(String name, GeoResilienceProperties.CbProps p) {
        Integer failureRate = p != null && p.getFailureRateThreshold() != null ? p.getFailureRateThreshold() : 50;
        Duration wait = p != null && p.getWaitDurationInOpenState() != null ? p.getWaitDurationInOpenState() : Duration.ofSeconds(30);
        Integer permitted = p != null && p.getPermittedNumberOfCallsInHalfOpenState() != null ? p.getPermittedNumberOfCallsInHalfOpenState() : 2;
        Integer sliding = p != null && p.getSlidingWindowSize() != null ? p.getSlidingWindowSize() : 10;
        Integer minCalls = p != null && p.getMinimumNumberOfCalls() != null ? p.getMinimumNumberOfCalls() : 2;

        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.custom()
                .failureRateThreshold(failureRate)
                .waitDurationInOpenState(wait)
                .permittedNumberOfCallsInHalfOpenState(permitted)
                .slidingWindowSize(sliding)
                .minimumNumberOfCalls(minCalls)
                .build();
        return CircuitBreaker.of(name, cbCfg);
    }

    private Retry retry(String name, GeoResilienceProperties.RetryProps p) {
        Integer attempts = p != null && p.getMaxAttempts() != null ? p.getMaxAttempts() : 3;
        Duration wait = p != null && p.getWaitDuration() != null ? p.getWaitDuration() : Duration.ofMillis(200);
        RetryConfig rc = RetryConfig.custom().maxAttempts(attempts).waitDuration(wait).build();
        return Retry.of(name, rc);
    }

    @Bean
    public CircuitBreaker geoCircuitBreaker() {
        GeoResilienceProperties.CbProps p = getCbProps("default");
        return circuit("geo-default", p);
    }

    @Bean
    public Retry geoRetry() {
        GeoResilienceProperties.RetryProps p = getRetryProps("default");
        return retry("geo-default", p);
    }

    @Bean
    public CircuitBreaker openMeteoCircuitBreaker() {
        GeoResilienceProperties.CbProps p = getCbProps("openmeteo");
        return circuit("openmeteo", p);
    }

    @Bean
    public Retry openMeteoRetry() {
        GeoResilienceProperties.RetryProps p = getRetryProps("openmeteo");
        return retry("openmeteo", p);
    }

    @Bean
    public CircuitBreaker soilGridsCircuitBreaker() {
        GeoResilienceProperties.CbProps p = getCbProps("soilgrids");
        return circuit("soilgrids", p);
    }

    @Bean
    public Retry soilGridsRetry() {
        GeoResilienceProperties.RetryProps p = getRetryProps("soilgrids");
        return retry("soilgrids", p);
    }

    @Bean
    public CircuitBreaker overpassCircuitBreaker() {
        GeoResilienceProperties.CbProps p = getCbProps("overpass");
        return circuit("overpass", p);
    }

    @Bean
    public Retry overpassRetry() {
        GeoResilienceProperties.RetryProps p = getRetryProps("overpass");
        return retry("overpass", p);
    }

    @Bean
    public CircuitBreaker nasaCircuitBreaker() {
        GeoResilienceProperties.CbProps p = getCbProps("nasa");
        return circuit("nasa", p);
    }

    @Bean
    public Retry nasaRetry() {
        GeoResilienceProperties.RetryProps p = getRetryProps("nasa");
        return retry("nasa", p);
    }

    private GeoResilienceProperties.CbProps getCbProps(String key) {
        Map<String, GeoResilienceProperties.CbProps> map = props.getCircuitBreaker();
        if (map == null) return null;
        return map.get(key);
    }

    private GeoResilienceProperties.RetryProps getRetryProps(String key) {
        Map<String, GeoResilienceProperties.RetryProps> map = props.getRetry();
        if (map == null) return null;
        return map.get(key);
    }
}
