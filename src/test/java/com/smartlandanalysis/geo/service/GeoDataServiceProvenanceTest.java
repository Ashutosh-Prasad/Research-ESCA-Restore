package com.smartlandanalysis.geo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.RawGeoData;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeoDataServiceProvenanceTest {

    @Test
    void generateMockDataIncludesProvenanceMetadata() {
        GeoDataService service = new GeoDataService();

        RawGeoData data = service.generateMockData(new GeoCoordinate(12.9716, 77.5946));

        assertNotNull(data.getProvenanceMetadataJson());
        assertTrue(data.getProvenanceMetadataJson().contains("surfaceValidationSource"));
        assertTrue(data.getProvenanceMetadataJson().contains("surfaceValidationSourceSecondary"));
        assertTrue(data.getProvenanceMetadataJson().contains("hazardValidationSource"));
        assertTrue(data.getProvenanceMetadataJson().contains("sourceVersion"));
        assertTrue(data.getProvenanceMetadataJson().contains("timestampUtc"));
        assertTrue(data.getProvenanceMetadataJson().contains("surfaceAgreement"));
        assertTrue(data.getProvenanceMetadataJson().contains("hazardAgreement"));
    }

    @Test
    void unavailableDataIncludesRecommendationBlockReasonInProvenance() throws Exception {
        GeoDataService service = new GeoDataService();

        RawGeoData data = service.generateUnavailableData(new GeoCoordinate(12.9716, 77.5946), "live source unavailable");
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);

        assertTrue(metadata.containsKey("recommendationBlockReason"));
        assertTrue(String.valueOf(metadata.get("recommendationBlockReason")).contains("real-source"));
    }

    @Test
    void generateMockDataIncludesStructuredEvidenceLedger() throws Exception {
        GeoDataService service = new GeoDataService();

        RawGeoData data = service.generateMockData(new GeoCoordinate(12.9716, 77.5946));
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);

        assertTrue(metadata.containsKey("evidenceSources"));
        List<?> evidenceSources = (List<?>) metadata.get("evidenceSources");
        assertNotNull(evidenceSources);
        assertTrue(evidenceSources.size() >= 3);
        assertTrue(evidenceSources.stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "surface".equals(source.get("kind"))
                    && source.containsKey("provider")
                    && source.containsKey("status");
        }));
        assertTrue(evidenceSources.stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "terrain".equals(source.get("kind"))
                    && source.containsKey("provider")
                    && source.containsKey("status");
        }));
        assertTrue(evidenceSources.stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "hazard".equals(source.get("kind"))
                    && source.containsKey("provider")
                    && source.containsKey("status");
        }));
    }

    @Test
    void generateMockDataIncludesRichEvidenceLedgerMetadata() throws Exception {
        GeoDataService service = new GeoDataService();

        RawGeoData data = service.generateMockData(new GeoCoordinate(12.9716, 77.5946));
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);
        List<?> evidenceSources = (List<?>) metadata.get("evidenceSources");

        assertNotNull(evidenceSources);
        assertTrue(evidenceSources.stream().allMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return source.containsKey("retrievedAtUtc")
                    && source.containsKey("version")
                    && source.containsKey("normalizedResult")
                    && source.containsKey("requestReference");
        }));
    }

    @Test
    void secondarySurfaceAgreementMetadataIsNormalized() throws Exception {
        RestTemplate restTemplate = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
                if (url.contains("example.test/secondary-surface")) {
                    return (T) Map.of(
                            "surfaceType", "farmland",
                            "confidence", 0.82
                    );
                }
                return null;
            }
        };
        GeoDataService service = new GeoDataService(restTemplate);
        ReflectionTestUtils.setField(service, "useRealApis", true);
        ReflectionTestUtils.setField(service, "secondarySurfaceEnabled", true);
        ReflectionTestUtils.setField(service, "secondarySurfaceUrlTemplate", "https://example.test/secondary-surface?lat={lat}&lng={lng}");

        RawGeoData data = service.fetchData(new GeoCoordinate(12.9716, 77.5946));
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);

        assertEquals("secondary-surface-available", metadata.get("secondarySurfaceAgreement"));
        assertEquals("SECONDARY_SURFACE", metadata.get("secondarySurfaceValidationSource"));
    }

    @Test
    void externalSurfaceSourceAddsProvenanceMetadata() throws Exception {
        RestTemplate restTemplate = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
                if (url.contains("example.test/external-surface")) {
                    return (T) Map.of(
                            "surfaceType", "farmland",
                            "classification", "cropland"
                    );
                }
                return null;
            }
        };
        GeoDataService service = new GeoDataService(restTemplate);
        ReflectionTestUtils.setField(service, "useRealApis", true);
        ReflectionTestUtils.setField(service, "externalSurfaceEnabled", true);
        ReflectionTestUtils.setField(service, "externalSurfaceUrlTemplate", "https://example.test/external-surface?lat={lat}&lng={lng}");

        RawGeoData data = service.fetchData(new GeoCoordinate(12.9716, 77.5946));
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);

        assertEquals("EXTERNAL_SURFACE", metadata.get("externalSurfaceValidationSource"));
        assertTrue(((List<?>) metadata.get("evidenceSources")).stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "external-surface".equals(source.get("kind"));
        }));
    }

    @Test
    void externalSurfaceSourceAcceptsCommonLandCoverAliasesWithoutSurfaceTypeField() throws Exception {
        RestTemplate restTemplate = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
                if (url.contains("example.test/external-surface-alias")) {
                    return (T) Map.of(
                            "classification", "cropland",
                            "landCover", "farmland"
                    );
                }
                return null;
            }
        };
        GeoDataService service = new GeoDataService(restTemplate);
        ReflectionTestUtils.setField(service, "useRealApis", true);
        ReflectionTestUtils.setField(service, "externalSurfaceEnabled", true);
        ReflectionTestUtils.setField(service, "externalSurfaceUrlTemplate", "https://example.test/external-surface-alias?lat={lat}&lng={lng}");

        RawGeoData data = service.fetchData(new GeoCoordinate(12.9716, 77.5946));
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);

        assertEquals("EXTERNAL_SURFACE", metadata.get("externalSurfaceValidationSource"));
        assertEquals("external-surface-available", metadata.get("externalSurfaceAgreement"));
        assertTrue(((List<?>) metadata.get("evidenceSources")).stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "external-surface".equals(source.get("kind"))
                    && "external-surface-available".equals(source.get("agreement"));
        }));
    }

    @Test
    void provenanceMetadataPreservesExplicitSurfaceAgreement() throws Exception {
        GeoDataService service = new GeoDataService();
        String metadataJson = (String) ReflectionTestUtils.invokeMethod(
                service,
                "buildProvenanceMetadataJson",
                true,
                true,
                null,
                false,
                null,
                "loam",
                "farmland",
                null,
                null,
                null,
                null,
                "surface-evidence-agrees"
        );

        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(metadataJson, Map.class);

        assertEquals("surface-evidence-agrees", metadata.get("surfaceAgreement"));
    }

    @Test
    void provenanceMetadataUsesSupplementalAgreementWhenSurfaceSignalsArePresent() throws Exception {
        GeoDataService service = new GeoDataService();
        String metadataJson = (String) ReflectionTestUtils.invokeMethod(
                service,
                "buildProvenanceMetadataJson",
                true,
                true,
                null,
                false,
                null,
                "loam",
                "farmland",
                "SECONDARY_SURFACE",
                "secondary-surface-available",
                "EXTERNAL_SURFACE",
                "external-surface-available"
        );

        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(metadataJson, Map.class);

        assertEquals("surface-evidence-agrees", metadata.get("surfaceAgreement"));
    }

    @Test
    void provenanceMetadataUsesIndependentSignalAgreementWhenPrimarySurfaceEvidenceIsUnavailable() throws Exception {
        GeoDataService service = new GeoDataService();
        String metadataJson = (String) ReflectionTestUtils.invokeMethod(
                service,
                "buildProvenanceMetadataJson",
                false,
                true,
                null,
                false,
                null,
                "loam",
                "farmland",
                "SECONDARY_SURFACE",
                "secondary-surface-available",
                "EXTERNAL_SURFACE",
                "external-surface-available"
        );

        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(metadataJson, Map.class);

        assertEquals("independent-surface-signal-available", metadata.get("surfaceAgreement"));
    }

    @Test
    void provenanceMetadataSupportedSourceCatalogIncludesDynamicExternalEvidenceProviders() throws Exception {
        GeoDataService service = new GeoDataService();
        String metadataJson = (String) ReflectionTestUtils.invokeMethod(
                service,
                "buildProvenanceMetadataJson",
                true,
                true,
                null,
                true,
                "WMS_HAZARD",
                "loam",
                "farmland",
                "SECONDARY_SURFACE",
                "secondary-surface-available",
                "EXTERNAL_SURFACE",
                "external-surface-available",
                "surface-evidence-agrees",
                "recommendation blocked: verified real-source evidence is required before a recommendation is shown"
        );

        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(metadataJson, Map.class);
        List<?> supportedSources = (List<?>) metadata.get("supportedSources");

        assertNotNull(supportedSources);
        assertTrue(supportedSources.contains("SECONDARY_SURFACE"));
        assertTrue(supportedSources.contains("EXTERNAL_SURFACE"));
        assertTrue(supportedSources.contains("WMS_HAZARD"));
    }

    @Test
    void evidenceLedgerPreservesRequestReferenceForSecondaryAndExternalSources() throws Exception {
        RestTemplate restTemplate = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
                if (url.contains("example.test/secondary-surface")) {
                    return (T) Map.of("surfaceType", "farmland");
                }
                if (url.contains("example.test/external-surface")) {
                    return (T) Map.of("surfaceType", "farmland");
                }
                return null;
            }
        };
        GeoDataService service = new GeoDataService(restTemplate);
        ReflectionTestUtils.setField(service, "useRealApis", true);
        ReflectionTestUtils.setField(service, "secondarySurfaceEnabled", true);
        ReflectionTestUtils.setField(service, "secondarySurfaceUrlTemplate", "https://example.test/secondary-surface?lat={lat}&lng={lng}");
        ReflectionTestUtils.setField(service, "externalSurfaceEnabled", true);
        ReflectionTestUtils.setField(service, "externalSurfaceUrlTemplate", "https://example.test/external-surface?lat={lat}&lng={lng}");

        RawGeoData data = service.fetchData(new GeoCoordinate(12.9716, 77.5946));
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(data.getProvenanceMetadataJson(), Map.class);
        List<?> evidenceSources = (List<?>) metadata.get("evidenceSources");

        assertNotNull(evidenceSources);
        assertTrue(evidenceSources.stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "secondary-surface".equals(source.get("kind"))
                    && source.get("requestReference") != null
                    && String.valueOf(source.get("requestReference")).contains("example.test/secondary-surface");
        }));
        assertTrue(evidenceSources.stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "external-surface".equals(source.get("kind"))
                    && source.get("requestReference") != null
                    && String.valueOf(source.get("requestReference")).contains("example.test/external-surface");
        }));
    }

    @Test
    void hazardEvidenceLedgerUsesAConcreteRequestReference() throws Exception {
        GeoDataService service = new GeoDataService();
        String metadataJson = (String) ReflectionTestUtils.invokeMethod(
                service,
                "buildProvenanceMetadataJson",
                true,
                true,
                new GeoDataService.ExternalHazardSignal(
                        true,
                        false,
                        "WMS_HAZARD",
                        "https://example.test/hazard?lat=12.97&lng=77.59"
                ),
                true,
                "WMS_HAZARD",
                "loam",
                "farmland",
                null,
                null,
                null,
                null,
                "surface-evidence-agrees",
                "recommendation blocked: verified real-source evidence is required before a recommendation is shown"
        );

        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> metadata = mapper.readValue(metadataJson, Map.class);
        List<?> evidenceSources = (List<?>) metadata.get("evidenceSources");

        assertNotNull(evidenceSources);
        assertTrue(evidenceSources.stream().anyMatch(entry -> {
            Map<?, ?> source = (Map<?, ?>) entry;
            return "hazard".equals(source.get("kind"))
                    && source.get("requestReference") != null
                    && String.valueOf(source.get("requestReference")).contains("https://example.test/hazard");
        }));
    }
}
