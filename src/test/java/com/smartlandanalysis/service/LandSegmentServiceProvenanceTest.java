package com.smartlandanalysis.service;

import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.RawGeoData;
import com.smartlandanalysis.geo.service.GeoDataService;
import com.smartlandanalysis.geo.strategy.AdaptiveGridSegmentation;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.smartlandanalysis.dto.LandSegmentResponseDTO;

class LandSegmentServiceProvenanceTest {

    @Test
    void mappingPersistsProvenanceMetadataIntoSegmentEntity() {
        GeoDataService geoDataService = new GeoDataService();
        ReflectionTestUtils.setField(geoDataService, "useRealApis", false);
        LandSegmentService service = new LandSegmentService(null, null, geoDataService, new AdaptiveGridSegmentation());
        ReflectionTestUtils.setField(service, "allowMockRecommendations", false);

        RawGeoData raw = geoDataService.generateMockData(new GeoCoordinate(12.97, 77.59));
        LandPlot plot = new LandPlot();
        plot.setArea(1.0);
        plot.setLatitude(12.97);
        plot.setLongitude(77.59);
        plot.setRegionType("CIRCULAR");

        LandSegment segment = (LandSegment) ReflectionTestUtils.invokeMethod(
                service,
                "mapGeoDataToSegment",
                raw,
                plot,
                0
        );

        assertNotNull(segment);
        assertNotNull(segment.getProvenanceMetadataJson());
        assertTrue(segment.getProvenanceMetadataJson().contains("surfaceAgreement"));
        assertTrue(segment.getProvenanceMetadataJson().contains("hazardAgreement"));
        assertEquals("MOCK", segment.getDataOrigin());

        LandSegmentResponseDTO dto = (LandSegmentResponseDTO) ReflectionTestUtils.invokeMethod(
                service,
                "mapToDTO",
                segment
        );

        assertNotNull(dto);
        assertEquals(segment.getProvenanceMetadataJson(), dto.getProvenanceMetadataJson());
    }

    @Test
    void unavailableSegmentPreservesExplicitFailureReasonInSegmentMapping() {
        GeoDataService geoDataService = new GeoDataService();
        ReflectionTestUtils.setField(geoDataService, "useRealApis", false);
        LandSegmentService service = new LandSegmentService(null, null, geoDataService, new AdaptiveGridSegmentation());
        ReflectionTestUtils.setField(service, "allowMockRecommendations", false);

        RawGeoData raw = (RawGeoData) ReflectionTestUtils.invokeMethod(
                geoDataService,
                "generateUnavailableData",
                new GeoCoordinate(12.97, 77.59),
                "live source unavailable"
        );
        LandPlot plot = new LandPlot();
        plot.setArea(1.0);
        plot.setLatitude(12.97);
        plot.setLongitude(77.59);
        plot.setRegionType("CIRCULAR");

        LandSegment segment = (LandSegment) ReflectionTestUtils.invokeMethod(
                service,
                "mapGeoDataToSegment",
                raw,
                plot,
                0
        );

        assertNotNull(segment);
        assertTrue(segment.isRecommendationBlocked());
        assertTrue(segment.getNonPlantableReason().contains("live geo-data sources were unavailable"));
        assertTrue(segment.getRecommendationBlockReason().contains("real-source"));
        assertTrue(segment.getProvenanceMetadataJson().contains("recommendationBlockReason"));

        LandSegmentResponseDTO dto = (LandSegmentResponseDTO) ReflectionTestUtils.invokeMethod(
                service,
                "mapToDTO",
                segment
        );

        assertNotNull(dto);
        assertTrue(dto.getNonPlantableReason().contains("live geo-data sources were unavailable"));
        assertTrue(dto.getRecommendationBlockReason().contains("real-source"));
        assertEquals(segment.getProvenanceMetadataJson(), dto.getProvenanceMetadataJson());
    }
}
