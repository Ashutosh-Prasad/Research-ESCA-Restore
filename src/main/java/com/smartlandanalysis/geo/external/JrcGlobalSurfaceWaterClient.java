package com.smartlandanalysis.geo.external;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * JRC Global Surface Water Client (fail-closed, zero mock fallbacks).
 *
 * Queries an authoritative JRC Global Surface Water verification endpoint (either
 * a JSON pixel endpoint returning {@code waterOccurrence} or Planetary Computer STAC /search).
 * Fails closed ({@code available = false}) whenever disabled, unreachable, or missing occurrence data.
 */
@Component
public class JrcGlobalSurfaceWaterClient {

    private static final Logger logger = LoggerFactory.getLogger(JrcGlobalSurfaceWaterClient.class);

    @Value("${verification.jrc-water.enabled:false}")
    private boolean jrcWaterEnabled;

    @Value("${verification.jrc-water.endpoint:https://planetarycomputer.microsoft.com/api/stac/v1/search}")
    private String jrcEndpoint;

    @Value("${verification.jrc-water.timeout:10000}")
    private int timeout;

    private final RestTemplate restTemplate;

    @Autowired
    public JrcGlobalSurfaceWaterClient(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /**
     * Query JRC Global Surface Water endpoint for historical water occurrence at coordinates.
     * Fails closed ({@code available = false}) on any missing configuration or remote failure.
     */
    public JrcWaterResult queryWaterHazard(double latitude, double longitude) {
        JrcWaterResult result = new JrcWaterResult();
        result.latitude = latitude;
        result.longitude = longitude;
        result.queryTime = System.currentTimeMillis();

        if (!jrcWaterEnabled) {
            result.available = false;
            result.reason = "JRC Water queries disabled (enable with verification.jrc-water.enabled=true)";
            return result;
        }

        try {
            if (isStacSearchEndpoint(jrcEndpoint)) {
                return queryPlanetaryComputerStac(latitude, longitude, result);
            }
            return queryJsonPixelEndpoint(latitude, longitude, result);
        } catch (RestClientException e) {
            logger.warn("JRC Water query failed for ({}, {}): {}", latitude, longitude, e.getMessage());
            result.available = false;
            result.reason = "JRC API query failed: " + e.getMessage();
        } catch (Exception e) {
            logger.warn("Unexpected error querying JRC Water at ({}, {}): {}", latitude, longitude, e.getMessage());
            result.available = false;
            result.reason = "Unexpected error: " + e.getClass().getSimpleName();
        }
        return result;
    }

    private JrcWaterResult queryJsonPixelEndpoint(
            double latitude, double longitude, JrcWaterResult result) {
        String requestUrl = UriComponentsBuilder.fromHttpUrl(jrcEndpoint)
                .queryParam("lat", latitude)
                .queryParam("lng", longitude)
                .toUriString();
        result.requestUrl = requestUrl;

        ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                requestUrl,
                HttpMethod.GET,
                HttpEntity.EMPTY,
                new ParameterizedTypeReference<>() {}
        );
        Map<String, Object> body = response.getBody();
        if (body == null) {
            result.available = false;
            result.reason = "Empty response from JRC Water endpoint";
            return result;
        }

        Object occObj = body.get("waterOccurrence") != null
                ? body.get("waterOccurrence")
                : body.get("occurrence");
        if (!(occObj instanceof Number occNum)) {
            result.available = false;
            result.reason = "JRC response omitted numeric waterOccurrence";
            return result;
        }

        result.waterOccurrence = Math.max(0, Math.min(100, (int) Math.round(occNum.doubleValue())));
        result.hazardClassification = classifyWaterHazard(result.waterOccurrence);
        result.available = true;
        result.reliability = body.get("reliability") instanceof Number rel ? rel.doubleValue() : 0.90;
        result.reason = "Retrieved from live JRC Global Surface Water verification endpoint";
        return result;
    }

    private JrcWaterResult queryPlanetaryComputerStac(
            double latitude, double longitude, JrcWaterResult result) {
        result.requestUrl = jrcEndpoint;
        Map<String, Object> payload = Map.of(
                "collections", List.of("jrc-gsw"),
                "intersects", Map.of("type", "Point", "coordinates", List.of(longitude, latitude)),
                "limit", 1
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                jrcEndpoint,
                HttpMethod.POST,
                new HttpEntity<>(payload, headers),
                new ParameterizedTypeReference<>() {}
        );
        Map<String, Object> body = response.getBody();
        Object featuresObj = body != null ? body.get("features") : null;
        if (!(featuresObj instanceof List<?> features) || features.isEmpty()) {
            result.available = false;
            result.reason = "No JRC GSW STAC scene covers coordinate (" + latitude + ", " + longitude + ")";
            return result;
        }
        Object first = features.get(0);
        if (first instanceof Map<?, ?> item && item.get("properties") instanceof Map<?, ?> props
                && props.get("waterOccurrence") instanceof Number occNum) {
            result.waterOccurrence = Math.max(0, Math.min(100, (int) Math.round(occNum.doubleValue())));
            result.hazardClassification = classifyWaterHazard(result.waterOccurrence);
            result.available = true;
            result.reliability = 0.90;
            result.reason = "Retrieved from JRC GSW STAC/pixel endpoint";
            return result;
        }
        result.available = false;
        result.reason = "JRC GSW STAC tile metadata verified, but raw COG pixel decoding requires raster verification endpoint or ESCA service";
        return result;
    }

    private boolean isStacSearchEndpoint(String endpoint) {
        return endpoint != null && endpoint.toLowerCase(Locale.ROOT).contains("/stac/v1/search");
    }

    private int classifyWaterHazard(int occurrencePercent) {
        if (occurrencePercent >= 80) {
            return 1;
        } else if (occurrencePercent >= 30) {
            return 2;
        } else if (occurrencePercent > 0) {
            return 3;
        }
        return 0;
    }

    public String getHazardStatus(int occurrencePercent) {
        if (occurrencePercent >= 80) {
            return "flood";
        } else if (occurrencePercent >= 30) {
            return "flood";
        } else if (occurrencePercent > 0) {
            return "minor-flood";
        }
        return "none";
    }

    public static class JrcWaterResult {
        public double latitude;
        public double longitude;
        public int waterOccurrence;
        public int hazardClassification;
        public boolean available;
        public String reason;
        public String requestUrl;
        public double reliability;
        public long queryTime;

        @Override
        public String toString() {
            return String.format(
                    "JrcWaterResult{lat=%.4f, lon=%.4f, occurrence=%d%%, hazard=%d, available=%s, reliability=%.2f}",
                    latitude, longitude, waterOccurrence, hazardClassification, available, reliability
            );
        }
    }
}
