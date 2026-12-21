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
 * ESA WorldCover Client (fail-closed, zero mock fallbacks).
 *
 * Queries an external ESA WorldCover verification endpoint (either a configured
 * JSON raster pixel service returning {@code landCoverClass} / {@code esaWorldCoverCode}
 * or Planetary Computer STAC /search for scene verification). Returns {@code available = false}
 * whenever disabled, unreachable, or pixel classification is unavailable.
 */
@Component
public class EsaWorldCoverClient {

    private static final Logger logger = LoggerFactory.getLogger(EsaWorldCoverClient.class);

    @Value("${verification.esa-worldcover.enabled:false}")
    private boolean esaWorldCoverEnabled;

    @Value("${verification.esa-worldcover.endpoint:https://planetarycomputer.microsoft.com/api/stac/v1/search}")
    private String esaEndpoint;

    @Value("${verification.esa-worldcover.api-key:}")
    private String esaApiKey;

    @Value("${verification.esa-worldcover.timeout:10000}")
    private int timeout;

    private final RestTemplate restTemplate;

    @Autowired
    public EsaWorldCoverClient(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /**
     * Query external ESA WorldCover service for land cover class at given coordinates.
     * Fails closed ({@code available = false}) unless an authoritative HTTP response returns a decoded class.
     */
    public EsaWorldCoverResult querySurfaceClass(double latitude, double longitude) {
        EsaWorldCoverResult result = new EsaWorldCoverResult();
        result.latitude = latitude;
        result.longitude = longitude;
        result.queryTime = System.currentTimeMillis();

        if (!esaWorldCoverEnabled) {
            result.available = false;
            result.reason = "ESA WorldCover queries disabled (enable with verification.esa-worldcover.enabled=true)";
            return result;
        }

        try {
            if (isStacSearchEndpoint(esaEndpoint)) {
                return queryPlanetaryComputerStac(latitude, longitude, result);
            }
            return queryJsonPixelEndpoint(latitude, longitude, result);
        } catch (RestClientException e) {
            logger.warn("ESA WorldCover query failed for ({}, {}): {}", latitude, longitude, e.getMessage());
            result.available = false;
            result.reason = "ESA API query failed: " + e.getMessage();
        } catch (Exception e) {
            logger.warn("Unexpected error querying ESA WorldCover at ({}, {}): {}", latitude, longitude, e.getMessage());
            result.available = false;
            result.reason = "Unexpected error: " + e.getClass().getSimpleName();
        }
        return result;
    }

    private EsaWorldCoverResult queryJsonPixelEndpoint(
            double latitude, double longitude, EsaWorldCoverResult result) {
        String requestUrl = UriComponentsBuilder.fromHttpUrl(esaEndpoint)
                .queryParam("lat", latitude)
                .queryParam("lng", longitude)
                .toUriString();
        result.requestUrl = requestUrl;

        HttpHeaders headers = new HttpHeaders();
        if (esaApiKey != null && !esaApiKey.isBlank()) {
            headers.setBearerAuth(esaApiKey.trim());
        }
        ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                requestUrl,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<>() {}
        );
        Map<String, Object> body = response.getBody();
        if (body == null) {
            result.available = false;
            result.reason = "Empty response from ESA WorldCover endpoint";
            return result;
        }

        Object codeObj = body.get("landCoverClass") != null
                ? body.get("landCoverClass")
                : body.get("esaWorldCoverCode");
        if (!(codeObj instanceof Number codeNum)) {
            result.available = false;
            result.reason = "ESA response omitted numeric landCoverClass";
            return result;
        }

        result.landCoverClass = codeNum.intValue();
        result.classification = body.get("classification") instanceof String cls && !cls.isBlank()
                ? cls.toLowerCase(Locale.ROOT)
                : classifyEsaCode(result.landCoverClass);
        result.available = true;
        result.reliability = body.get("reliability") instanceof Number rel ? rel.doubleValue() : 0.85;
        result.reason = "Retrieved from live ESA WorldCover pixel verification endpoint";
        return result;
    }

    private EsaWorldCoverResult queryPlanetaryComputerStac(
            double latitude, double longitude, EsaWorldCoverResult result) {
        result.requestUrl = esaEndpoint;
        Map<String, Object> payload = Map.of(
                "collections", List.of("esa-worldcover"),
                "intersects", Map.of("type", "Point", "coordinates", List.of(longitude, latitude)),
                "limit", 1
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                esaEndpoint,
                HttpMethod.POST,
                new HttpEntity<>(payload, headers),
                new ParameterizedTypeReference<>() {}
        );
        Map<String, Object> body = response.getBody();
        Object featuresObj = body != null ? body.get("features") : null;
        if (!(featuresObj instanceof List<?> features) || features.isEmpty()) {
            result.available = false;
            result.reason = "No ESA WorldCover STAC scene covers coordinate (" + latitude + ", " + longitude + ")";
            return result;
        }
        Object first = features.get(0);
        if (first instanceof Map<?, ?> item && item.get("properties") instanceof Map<?, ?> props
                && props.get("landCoverClass") instanceof Number codeNum) {
            result.landCoverClass = codeNum.intValue();
            result.classification = classifyEsaCode(result.landCoverClass);
            result.available = true;
            result.reliability = 0.85;
            result.reason = "Retrieved from ESA WorldCover STAC/pixel endpoint";
            return result;
        }
        // Raw STAC item returned COG href without decoded class: stay fail-closed (never fabricate class codes)
        result.available = false;
        result.reason = "ESA WorldCover STAC tile metadata verified, but raw COG pixel decoding requires raster verification endpoint or ESCA service";
        return result;
    }

    private boolean isStacSearchEndpoint(String endpoint) {
        return endpoint != null && endpoint.toLowerCase(Locale.ROOT).contains("/stac/v1/search");
    }

    /**
     * Converts ESA WorldCover class code (10-100) to normalized surface string.
     */
    public String classifyEsaCode(int esaCode) {
        return switch (esaCode) {
            case 10 -> "forest";
            case 20 -> "shrubland";
            case 30 -> "herbaceous";
            case 40 -> "cropland";
            case 50 -> "built-up";
            case 60 -> "barren";
            case 70 -> "moss_lichen";
            case 80 -> "water";
            case 90 -> "herbaceous_wetland";
            case 95 -> "mangroves";
            case 100 -> "moss_lichen_permanent";
            default -> "unknown";
        };
    }

    public static class EsaWorldCoverResult {
        public double latitude;
        public double longitude;
        public int landCoverClass;
        public String classification;
        public boolean available;
        public String reason;
        public String requestUrl;
        public double reliability;
        public long queryTime;

        @Override
        public String toString() {
            return String.format(
                    "EsaWorldCoverResult{lat=%.4f, lon=%.4f, class=%d, classification=%s, available=%s, reliability=%.2f}",
                    latitude, longitude, landCoverClass, classification, available, reliability
            );
        }
    }
}
