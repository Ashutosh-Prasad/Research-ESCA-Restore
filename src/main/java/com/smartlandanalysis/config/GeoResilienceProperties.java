package com.smartlandanalysis.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Map;

@ConfigurationProperties(prefix = "geo.resilience")
public class GeoResilienceProperties {

    public static class CbProps {
        private Integer failureRateThreshold;
        private Duration waitDurationInOpenState;
        private Integer permittedNumberOfCallsInHalfOpenState;
        private Integer slidingWindowSize;
        private Integer minimumNumberOfCalls;

        public Integer getFailureRateThreshold() { return failureRateThreshold; }
        public void setFailureRateThreshold(Integer failureRateThreshold) { this.failureRateThreshold = failureRateThreshold; }
        public Duration getWaitDurationInOpenState() { return waitDurationInOpenState; }
        public void setWaitDurationInOpenState(Duration waitDurationInOpenState) { this.waitDurationInOpenState = waitDurationInOpenState; }
        public Integer getPermittedNumberOfCallsInHalfOpenState() { return permittedNumberOfCallsInHalfOpenState; }
        public void setPermittedNumberOfCallsInHalfOpenState(Integer v) { this.permittedNumberOfCallsInHalfOpenState = v; }
        public Integer getSlidingWindowSize() { return slidingWindowSize; }
        public void setSlidingWindowSize(Integer slidingWindowSize) { this.slidingWindowSize = slidingWindowSize; }
        public Integer getMinimumNumberOfCalls() { return minimumNumberOfCalls; }
        public void setMinimumNumberOfCalls(Integer minimumNumberOfCalls) { this.minimumNumberOfCalls = minimumNumberOfCalls; }
    }

    public static class RetryProps {
        private Integer maxAttempts;
        private Duration waitDuration;

        public Integer getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(Integer maxAttempts) { this.maxAttempts = maxAttempts; }
        public Duration getWaitDuration() { return waitDuration; }
        public void setWaitDuration(Duration waitDuration) { this.waitDuration = waitDuration; }
    }

    private Map<String, CbProps> circuitBreaker;
    private Map<String, RetryProps> retry;

    public Map<String, CbProps> getCircuitBreaker() { return circuitBreaker; }
    public void setCircuitBreaker(Map<String, CbProps> circuitBreaker) { this.circuitBreaker = circuitBreaker; }
    public Map<String, RetryProps> getRetry() { return retry; }
    public void setRetry(Map<String, RetryProps> retry) { this.retry = retry; }
}
