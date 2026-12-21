package com.smartlandanalysis.geo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartlandanalysis.geo.model.GeoCoordinate;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeoDataServiceCoordinateValidationTest {

    private static final Logger LOG = LoggerFactory.getLogger(GeoDataServiceCoordinateValidationTest.class);

    @Test
    void stubbedRealSourceCoordinateReturnsPersistableOriginAndProvenance() {
        GeoDataServiceTestClient client = new GeoDataServiceTestClient();
        GeoDataService service = client.createService();
        ReflectionTestUtils.setField(service, "heuristicHazardHardExclusionEnabled", true);

        GeoCoordinate coord = new GeoCoordinate(12.9716, 77.5946);
        var data = service.fetchData(coord);

        assertNotNull(data);
        assertTrue(Set.of("REAL", "PARTIAL").contains(data.getDataOrigin()));
        assertEquals("FARMLAND", data.getLandUseType());
        assertNotNull(data.getSurfaceType());
        assertTrue(Set.of("UNKNOWN", "PLANTABLE", "ROAD", "BUILDING", "URBAN", "WATER")
                .contains(data.getSurfaceType()));
        assertFalse(data.isTerrainHazard());
        assertTrue(data.isCrossValidationFlag(), "Expected cross-validation disagreement flag for the mocked climate sources");
        assertNotNull(data.getProvenanceMetadataJson());
        assertTrue(data.getProvenanceMetadataJson().contains("surfaceValidationSource"));
        assertTrue(data.getProvenanceMetadataJson().contains("surfaceAgreement"));
        assertNotNull(data.getNasaAnnualRainfallMm());
        assertNotNull(data.getNasaMeanTemperatureCelsius());
    }

    @Test
    void knownCoordinatesProduceExpectedSurfaceHazardStates() {
        GeoDataServiceTestClient client = new GeoDataServiceTestClient();
        GeoDataService service = client.createService();

        var fixtures = Arrays.asList(
                new CoordinateExpectation(12.9716, 77.5946, "FARMLAND", "PLANTABLE", false),
                new CoordinateExpectation(12.9352, 77.6245, "URBAN", "ROAD", false),
                new CoordinateExpectation(12.9940, 77.5963, "WATER", "WATER", false),
                new CoordinateExpectation(12.9600, 77.6000, "URBAN", "BUILDING", false),
                new CoordinateExpectation(12.9650, 77.6100, "URBAN", "CONCRETE", false),
                new CoordinateExpectation(12.9800, 77.6200, "URBAN", "URBAN", false),
                new CoordinateExpectation(12.9610, 77.6050, "FARMLAND", "WATER", false),
                new CoordinateExpectation(12.9700, 77.6050, "FARMLAND", "PLANTABLE", false)
        );

        for (CoordinateExpectation expected : fixtures) {
            GeoCoordinate coord = new GeoCoordinate(expected.lat, expected.lng);
            var data = service.fetchData(coord);

            System.out.println("DEBUG fixture coord=" + coord + " expectedSurface=" + expected.surfaceType
                    + " actualSurface=" + (data != null ? data.getSurfaceType() : "null")
                    + " landUse=" + (data != null ? data.getLandUseType() : "null")
                    + " origin=" + (data != null ? data.getDataOrigin() : "null"));

            assertNotNull(data, "Data missing for coordinate " + expected.lat + "," + expected.lng);
            assertTrue(Set.of("REAL", "PARTIAL").contains(data.getDataOrigin()));
            assertEquals(expected.landUseType, data.getLandUseType(), "land use mismatch");
            assertEquals(expected.surfaceType, data.getSurfaceType(), "surface mismatch");
            assertEquals(expected.hazardExpected, data.isTerrainHazard(), "hazard mismatch");
            assertNotNull(data.getProvenanceMetadataJson(), "missing provenance");
            assertTrue(data.getProvenanceMetadataJson().contains("surfaceValidationSource"));
            assertTrue(data.getProvenanceMetadataJson().contains("surfaceValidationSourceSecondary"));
            assertTrue(data.getProvenanceMetadataJson().contains("surfaceAgreement"));
            assertTrue(data.getProvenanceMetadataJson().contains("hazardAgreement"));
            assertTrue(data.getProvenanceMetadataJson().contains("terrainValidationSource"));
            assertTrue(data.getProvenanceMetadataJson().contains("hazardVerificationSource"));
        }
    }

    @Test
    void secondarySurfaceSourceAddsAgreementMetadata() throws Exception {
        GeoDataServiceTestClient client = new GeoDataServiceTestClient();
        GeoDataService service = client.createService();
        ReflectionTestUtils.setField(service, "secondarySurfaceEnabled", true);
        ReflectionTestUtils.setField(service, "secondarySurfaceUrlTemplate", "https://example.test/secondary-surface?lat={lat}&lng={lng}");

        var data = service.fetchData(new GeoCoordinate(12.9716, 77.5946));
        assertNotNull(data.getProvenanceMetadataJson());
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);

        assertTrue(metadata.containsKey("secondarySurfaceValidationSource"));
        assertTrue(metadata.containsKey("secondarySurfaceAgreement"));
        assertTrue(((List<?>) metadata.get("evidenceSources")).stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "secondary-surface".equals(source.get("kind"));
        }));
    }

    @Test
    void floodAndLandslideCoordinatesFlagHazardOnlyWhenHeuristicHardExclusionIsEnabled() {
        GeoDataServiceTestClient client = new GeoDataServiceTestClient();

        GeoDataService defaultService = client.createService();
        ReflectionTestUtils.setField(defaultService, "heuristicHazardHardExclusionEnabled", false);

        var defaultFlood = defaultService.fetchData(new GeoCoordinate(12.9610, 77.6050));
        var defaultLandslide = defaultService.fetchData(new GeoCoordinate(12.9700, 77.6050));

        assertFalse(defaultFlood.isTerrainHazard(), "Flood should remain unflagged without explicit heuristic hard exclusion");
        assertFalse(defaultLandslide.isTerrainHazard(), "Landslide should remain unflagged without explicit heuristic hard exclusion");

        GeoDataService strictService = client.createService();
        ReflectionTestUtils.setField(strictService, "heuristicHazardHardExclusionEnabled", true);

        var strictFlood = strictService.fetchData(new GeoCoordinate(12.9610, 77.6050));
        var strictLandslide = strictService.fetchData(new GeoCoordinate(12.9700, 77.6050));

        assertTrue(strictFlood.isTerrainHazard(), "Flood-prone coordinate should become hazardous when heuristic exclusion is enabled");
        assertTrue(strictLandslide.isTerrainHazard(), "Landslide-prone coordinate should become hazardous when heuristic exclusion is enabled");
        assertTrue(strictFlood.getProvenanceMetadataJson().contains("hazardVerificationSource"));
        assertTrue(strictLandslide.getProvenanceMetadataJson().contains("hazardVerificationSource"));
    }

    private static final class CoordinateExpectation {
        final double lat;
        final double lng;
        final String landUseType;
        final String surfaceType;
        final boolean hazardExpected;

        CoordinateExpectation(double lat, double lng, String landUseType, String surfaceType, boolean hazardExpected) {
            this.lat = lat;
            this.lng = lng;
            this.landUseType = landUseType;
            this.surfaceType = surfaceType;
            this.hazardExpected = hazardExpected;
        }
    }

    private static final class GeoDataServiceTestClient {
        GeoDataService createService() {
            RestTemplate restTemplate = new RestTemplate() {
                @SuppressWarnings("unchecked")
                @Override
                public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
                    return handleGetForObject(url, responseType);
                }

                @SuppressWarnings("unchecked")
                @Override
                public <T> T getForObject(java.net.URI uri, Class<T> responseType) {
                    return handleGetForObject(uri.toString(), responseType);
                }

                @SuppressWarnings("unchecked")
                private <T> T handleGetForObject(String url, Class<T> responseType) {
                    String decodedUrl = URLDecoder.decode(url, StandardCharsets.UTF_8);
                    KnownCoordinate knownCoordinate = identifyKnownCoordinate(decodedUrl);

                    if (decodedUrl.contains("overpass-api.de/api/interpreter")) {
                        LOG.info("DEBUG Overpass query -> {}", decodedUrl);
                        LOG.info("DEBUG queryType landUse={} surface={} waterNearbyQuery={} kind={}",
                                isLandUseQuery(decodedUrl),
                                isSurfaceFeatureQuery(decodedUrl),
                                isWaterNearbyQuery(decodedUrl),
                                knownCoordinate);
                    }

                    if (decodedUrl.contains("api.open-meteo.com/v1/forecast")) {
                        return (T) createOpenMeteoResponse(knownCoordinate);
                    }
                    if (decodedUrl.contains("api.open-elevation.com/api/v1/lookup")) {
                        return (T) createOpenElevationResponse(knownCoordinate);
                    }
                    if (decodedUrl.contains("rest.isric.org/soilgrids/v2.0/properties/query")) {
                        return (T) Map.of(
                                "properties", Map.of(
                                        "layers", List.of(
                                                Map.of(
                                                        "depths", List.of(
                                                                Map.of("values", Map.of("mean", 200))
                                                        )
                                                )
                                        )
                                )
                        );
                    }
                    if (decodedUrl.contains("overpass-api.de/api/interpreter")) {
                        return (T) createOverpassResponse(decodedUrl, knownCoordinate);
                    }
                    if (decodedUrl.contains("power.larc.nasa.gov/api/temporal/climatology/point")) {
                        return (T) Map.of(
                                "properties", Map.of(
                                        "parameter", Map.of(
                                                "T2M", Map.of("ANN", 26.0),
                                                "PRECTOTCORR", Map.of("ANN", 2.1)
                                        )
                                )
                        );
                    }
                    if (decodedUrl.contains("example.test/secondary-surface")) {
                        return (T) Map.of(
                                "surfaceType", "farmland",
                                "confidence", 0.82
                        );
                    }
                    return null;
                }

                private Map<String, Object> createOverpassResponse(String decodedUrl, KnownCoordinate knownCoordinate) {
                    System.out.println("DEBUG createOverpassResponse: " + decodedUrl);
                    if (isLandUseQuery(decodedUrl)) {
                        System.out.println("DEBUG creating landuse element for kind=" + knownCoordinate);
                        return Map.of("elements", List.of(createLandUseElement(knownCoordinate)));
                    }
                    if (isSurfaceFeatureQuery(decodedUrl)) {
                        System.out.println("DEBUG creating surface element for kind=" + knownCoordinate);
                        return Map.of("elements", List.of(createSurfaceElement(knownCoordinate)));
                    }
                    if (isWaterNearbyQuery(decodedUrl)) {
                        System.out.println("DEBUG creating water nearby element for kind=" + knownCoordinate);
                        return createWaterNearbyResponse(knownCoordinate);
                    }
                    return Map.of("elements", List.of());
                }

                private Object createOpenMeteoResponse(KnownCoordinate knownCoordinate) {
                    if (knownCoordinate == KnownCoordinate.FLOOD) {
                        return Map.of(
                                "daily", Map.of(
                                        "precipitation_sum", List.of(450.0, 450.0, 450.0, 450.0, 450.0),
                                        "temperature_2m_mean", List.of(26.0, 26.0, 26.0, 26.0, 26.0)
                                )
                        );
                    }
                    if (knownCoordinate == KnownCoordinate.LANDSLIDE) {
                        return Map.of(
                                "daily", Map.of(
                                        "precipitation_sum", List.of(180.0, 180.0, 180.0, 180.0, 180.0),
                                        "temperature_2m_mean", List.of(26.0, 26.0, 26.0, 26.0, 26.0)
                                )
                        );
                    }
                    return Map.of(
                            "daily", Map.of(
                                    "precipitation_sum", List.of(8.0, 9.0, 10.0, 9.5, 10.2),
                                    "temperature_2m_mean", List.of(26.0, 26.5, 26.2, 26.8, 26.1)
                            )
                    );
                }

                private Object createOpenElevationResponse(KnownCoordinate knownCoordinate) {
                    if (knownCoordinate == KnownCoordinate.FLOOD) {
                        return Map.of(
                                "results", List.of(
                                        Map.of("elevation", 5.0),
                                        Map.of("elevation", 5.1),
                                        Map.of("elevation", 4.9),
                                        Map.of("elevation", 4.95),
                                        Map.of("elevation", 5.05)
                                )
                        );
                    }
                    if (knownCoordinate == KnownCoordinate.LANDSLIDE) {
                        return Map.of(
                                "results", List.of(
                                        Map.of("elevation", 100.0),
                                        Map.of("elevation", 160.0),
                                        Map.of("elevation", 40.0),
                                        Map.of("elevation", 100.0),
                                        Map.of("elevation", 100.0)
                                )
                        );
                    }
                    return Map.of(
                            "results", List.of(
                                    Map.of("elevation", 102.0),
                                    Map.of("elevation", 103.5),
                                    Map.of("elevation", 100.8),
                                    Map.of("elevation", 101.2),
                                    Map.of("elevation", 101.0)
                            )
                    );
                }

                private boolean isLandUseQuery(String decodedUrl) {
                    return decodedUrl.contains("[landuse]") || decodedUrl.contains("[natural];");
                }

                private boolean isSurfaceFeatureQuery(String decodedUrl) {
                    return decodedUrl.contains("[building]")
                            || decodedUrl.contains("highway")
                            || decodedUrl.contains("[surface~")
                            || decodedUrl.contains("amenity=parking")
                            || decodedUrl.contains("landuse~");
                }

                private boolean isWaterNearbyQuery(String decodedUrl) {
                    return decodedUrl.contains("out ids");
                }

                private KnownCoordinate identifyKnownCoordinate(String decodedUrl) {
                    if (isCoordinate(decodedUrl, 12.9716, 77.5946, 0.0007)) return KnownCoordinate.FARMLAND;
                    if (isCoordinate(decodedUrl, 12.9352, 77.6245, 0.0007)) return KnownCoordinate.ROAD;
                    if (isCoordinate(decodedUrl, 12.9940, 77.5963, 0.0007)) return KnownCoordinate.WATER;
                    if (isCoordinate(decodedUrl, 12.9600, 77.6000, 0.0007)) return KnownCoordinate.BUILDING;
                    if (isCoordinate(decodedUrl, 12.9650, 77.6100, 0.0007)) return KnownCoordinate.CONCRETE;
                    if (isCoordinate(decodedUrl, 12.9800, 77.6200, 0.0007)) return KnownCoordinate.URBAN;
                    if (isCoordinate(decodedUrl, 12.9610, 77.6050, 0.0007)) return KnownCoordinate.FLOOD;
                    if (isCoordinate(decodedUrl, 12.9700, 77.6050, 0.0007)) return KnownCoordinate.LANDSLIDE;
                    return KnownCoordinate.FARMLAND;
                }

                private boolean isCoordinate(String decodedUrl, double targetLat, double targetLng, double tolerance) {
                    java.util.regex.Pattern aroundPattern = java.util.regex.Pattern.compile("around:\\s*\\d+,([\\d.-]+),([\\d.-]+)");
                    java.util.regex.Matcher aroundMatcher = aroundPattern.matcher(decodedUrl);
                    while (aroundMatcher.find()) {
                        if (coordinateMatches(aroundMatcher.group(1), aroundMatcher.group(2), targetLat, targetLng, tolerance)) {
                            return true;
                        }
                    }

                    java.util.regex.Pattern latPattern = java.util.regex.Pattern.compile("latitude=([\\d.-]+)");
                    java.util.regex.Pattern lngPattern = java.util.regex.Pattern.compile("longitude=([\\d.-]+)");
                    java.util.regex.Matcher latMatcher = latPattern.matcher(decodedUrl);
                    java.util.regex.Matcher lngMatcher = lngPattern.matcher(decodedUrl);
                    if (latMatcher.find() && lngMatcher.find()) {
                        if (coordinateMatches(latMatcher.group(1), lngMatcher.group(1), targetLat, targetLng, tolerance)) {
                            return true;
                        }
                    }

                    java.util.regex.Pattern locationsPattern = java.util.regex.Pattern.compile("locations=([\\d.-]+),([\\d.-]+)");
                    java.util.regex.Matcher locationsMatcher = locationsPattern.matcher(decodedUrl);
                    while (locationsMatcher.find()) {
                        if (coordinateMatches(locationsMatcher.group(1), locationsMatcher.group(2), targetLat, targetLng, tolerance)) {
                            return true;
                        }
                    }
                    return false;
                }

                private boolean coordinateMatches(String latText, String lngText, double targetLat, double targetLng, double tolerance) {
                    try {
                        double lat = Double.parseDouble(latText);
                        double lng = Double.parseDouble(lngText);
                        return Math.abs(lat - targetLat) < tolerance && Math.abs(lng - targetLng) < tolerance;
                    } catch (NumberFormatException ignored) {
                        return false;
                    }
                }

                private Map<String, Object> createLandUseElement(KnownCoordinate knownCoordinate) {
                    return switch (knownCoordinate) {
                        case ROAD, BUILDING, URBAN -> Map.of("tags", Map.of("landuse", "residential"));
                        case CONCRETE -> Map.of("tags", Map.of("landuse", "commercial"));
                        case WATER -> Map.of("tags", Map.of("natural", "water"));
                        default -> Map.of("tags", Map.of("landuse", "farmland"));
                    };
                }

                private Map<String, Object> createSurfaceElement(KnownCoordinate knownCoordinate) {
                    return switch (knownCoordinate) {
                        case ROAD -> Map.of("tags", Map.of("highway", "secondary"));
                        case BUILDING -> Map.of("tags", Map.of("building", "yes"));
                        case CONCRETE -> Map.of("tags", Map.of("surface", "paved"));
                        case WATER -> Map.of("tags", Map.of("natural", "water"));
                        case URBAN -> Map.of("tags", Map.of("landuse", "residential"));
                        default -> Map.of("tags", Map.of());
                    };
                }

                private Map<String, Object> createWaterNearbyResponse(KnownCoordinate knownCoordinate) {
                    if (knownCoordinate == KnownCoordinate.WATER || knownCoordinate == KnownCoordinate.FLOOD) {
                        return Map.of("elements", List.of(Map.of("tags", Map.of("natural", "water"))));
                    }
                    return Map.of("elements", List.of());
                }
            };
            GeoDataService service = new GeoDataService(restTemplate);
            ReflectionTestUtils.setField(service, "useRealApis", true);
            ReflectionTestUtils.setField(service, "surfaceMlEnabled", false);
            ReflectionTestUtils.setField(service, "hazardWmsEnabled", false);
            ReflectionTestUtils.setField(service, "externalHazardEnabled", false);
            return service;
        }

        private enum KnownCoordinate {
            FARMLAND,
            ROAD,
            WATER,
            BUILDING,
            CONCRETE,
            URBAN,
            FLOOD,
            LANDSLIDE
        }
    }
}
