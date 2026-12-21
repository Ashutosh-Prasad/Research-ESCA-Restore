package com.smartlandanalysis.geo.service;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.RawGeoData;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeoDataServiceRealValidationTest {

    @Test
    void openMeteoUrlUsesSupportedPastDaysRange() {
        GeoDataService service = new GeoDataService();
        String url = service.buildOpenMeteoUrl(new GeoCoordinate(12.9716, 77.5946));

        assertNotNull(url);
        assertTrue(url.contains("past_days=93"));
    }

    @Test
    void realCoordinateRunProducesPersistableProvenanceEvidence() {
        GeoDataService service = new GeoDataService();
        ReflectionTestUtils.setField(service, "useRealApis", true);
        ReflectionTestUtils.setField(service, "surfaceMlEnabled", false);
        ReflectionTestUtils.setField(service, "externalHazardEnabled", false);
        ReflectionTestUtils.setField(service, "externalHazardOverrideEnabled", false);
        ReflectionTestUtils.setField(service, "hazardWmsEnabled", false);

        GeoCoordinate coordinate = new GeoCoordinate(12.9716, 77.5946);
        RawGeoData data = service.fetchData(coordinate);

        assertNotNull(data);
        assertNotNull(data.getProvenanceMetadataJson());
        assertTrue(Set.of("REAL", "PARTIAL", "MOCK").contains(data.getDataOrigin()));
        assertTrue(data.getProvenanceMetadataJson().contains("surfaceValidationSource"));
        assertTrue(data.getProvenanceMetadataJson().contains("surfaceAgreement"));
        assertTrue(data.getProvenanceMetadataJson().contains("hazardAgreement"));
        assertTrue(data.getProvenanceMetadataJson().contains("terrainValidationSource"));
        assertTrue(data.getProvenanceMetadataJson().contains("hazardVerificationSource"));

        System.out.printf(
                "live_validation|coord=%s|origin=%s|confidence=%.2f|surfaceAgreement=%s|hazardAgreement=%s%n",
                coordinate,
                data.getDataOrigin(),
                data.getDataConfidence(),
                data.getProvenanceMetadataJson().contains("surfaceAgreement")
                        ? "present"
                        : "missing",
                data.getProvenanceMetadataJson().contains("hazardAgreement")
                        ? "present"
                        : "missing"
        );
    }
}
