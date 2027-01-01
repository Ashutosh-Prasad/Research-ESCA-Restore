package com.smartlandanalysis.geo.hazard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartlandanalysis.geo.model.GeoCoordinate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Queries a WMS server using GetFeatureInfo at a single point.
 *
 * This is a best-effort integration for authoritative hazard layers published as WMS.
 * It avoids any synthetic data: it only reads third-party layer responses.
 */
public final class WmsHazardClient {

    private static final Logger log = LoggerFactory.getLogger(WmsHazardClient.class);

    private static final ObjectMapper objectMapper = new ObjectMapper();

    private final RestTemplate restTemplate;

    public WmsHazardClient(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public record WmsSignal(
            Boolean present,
            String source,
            String rawHint,
            String requestReference
    ) {}

    /**
     * Uses WMS 1.1.1 to avoid EPSG:4326 axis-order ambiguity in 1.3.0.
     *
     * Returns:
     * - present=true  if the response indicates any feature/value at that point
     * - present=false if response is valid but indicates no data
     * - present=null  on failure (network/format)
     */
    public WmsSignal queryPoint(
            String baseUrl,
            List<String> layers,
            GeoCoordinate coord,
            double queryBufferMetres,
            String sourceName) {

        if (baseUrl == null || baseUrl.isBlank() || layers == null || layers.isEmpty()) {
            return new WmsSignal(null, sourceName, "missing config", baseUrl);
        }

        try {
            double lat = coord.getLatitude();
            double lng = coord.getLongitude();

            // Approx metres → degrees conversion (adequate for tiny query windows).
            double dLat = queryBufferMetres / 110_540.0;
            double dLng = queryBufferMetres / (111_320.0 * Math.cos(Math.toRadians(lat)));

            double minLat = lat - dLat;
            double maxLat = lat + dLat;
            double minLng = lng - dLng;
            double maxLng = lng + dLng;

            String layerCsv = String.join(",", layers);

            String url = UriComponentsBuilder.fromHttpUrl(baseUrl)
                    .queryParam("service", "WMS")
                    .queryParam("request", "GetFeatureInfo")
                    .queryParam("version", "1.1.1")
                    .queryParam("srs", "EPSG:4326")
                    .queryParam("bbox", minLng + "," + minLat + "," + maxLng + "," + maxLat)
                    .queryParam("width", 101)
                    .queryParam("height", 101)
                    .queryParam("x", 50)
                    .queryParam("y", 50)
                    .queryParam("layers", layerCsv)
                    .queryParam("query_layers", layerCsv)
                    .queryParam("styles", "")
                    .queryParam("format", "image/png")
                    .queryParam("info_format", "application/json")
                    .toUriString();

            String body = restTemplate.getForObject(url, String.class);
            if (body == null || body.isBlank()) return new WmsSignal(Boolean.FALSE, sourceName, "empty body", url);

            // First try JSON.
            try {
                Map<?, ?> json = objectMapper.readValue(body, Map.class);

                // Common GeoJSON response:
                // { "type":"FeatureCollection", "features":[ ... ] }
                Object featuresObj = json.get("features");
                if (featuresObj instanceof List<?> features) {
                    boolean any = !features.isEmpty();
                    return new WmsSignal(any, sourceName, any ? "features" : "no features", url);
                }

                // Some servers return { "results": [...] }
                Object resultsObj = json.get("results");
                if (resultsObj instanceof List<?> results) {
                    boolean any = !results.isEmpty();
                    return new WmsSignal(any, sourceName, any ? "results" : "no results", url);
                }

                // Raster servers might return a property like "value".
                // If any numeric value is present, treat as data-present.
                for (Object v : json.values()) {
                    if (v instanceof Number n) {
                        return new WmsSignal(n.doubleValue() != 0.0, sourceName, "numeric", url);
                    }
                }

            } catch (Exception ignore) {
                // Not JSON; fall through to plain-text heuristics.
            }

            String lower = body.toLowerCase(Locale.ROOT);
            if (lower.contains("no features") || lower.contains("no feature") || lower.contains("empty")) {
                return new WmsSignal(Boolean.FALSE, sourceName, "no features text", url);
            }

            // If the server returns any non-trivial payload, assume "present" (best-effort).
            boolean present = lower.contains("feature") || body.trim().length() > 40;
            return new WmsSignal(present, sourceName, "text", url);

        } catch (Exception e) {
            log.debug("WMS GetFeatureInfo failed for {} using {}: {}", coord, sourceName, e.getMessage());
            return new WmsSignal(null, sourceName, "exception", null);
        }
    }
}

