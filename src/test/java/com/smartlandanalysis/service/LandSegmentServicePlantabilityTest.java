package com.smartlandanalysis.service;

import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.service.GeoDataService;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.plantation.service.PlantationService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class LandSegmentServicePlantabilityTest {

    @Test
    void hardNonPlantableSurfacesAreForcedBelowPlantableThreshold() throws Exception {
        LandSegmentService service = new LandSegmentService(null, null, null, null);

        Method method = LandSegmentService.class.getDeclaredMethod(
                "calculatePlantableAreaFraction", String.class, Double.class, Double.class);
        method.setAccessible(true);

        assertEquals(0.0, ((Double) method.invoke(service, "CONCRETE", 0.95, 0.85)).doubleValue(), 1e-9);
        assertEquals(0.0, ((Double) method.invoke(service, "WATER", 0.10, 0.90)).doubleValue(), 1e-9);
        assertEquals(0.0, ((Double) method.invoke(service, "ROAD", 0.90, 0.75)).doubleValue(), 1e-9);
        assertEquals(0.0, ((Double) method.invoke(service, "BUILDING", 0.95, 0.70)).doubleValue(), 1e-9);
        assertEquals(0.0, ((Double) method.invoke(service, "URBAN", 0.75, 0.75)).doubleValue(), 1e-9);
    }

    @Test
    void plantableSurfaceStillUsesProbabilityWhenNoHardRestrictionExists() throws Exception {
        LandSegmentService service = new LandSegmentService(null, null, null, null);

        Method method = LandSegmentService.class.getDeclaredMethod(
                "calculatePlantableAreaFraction", String.class, Double.class, Double.class);
        method.setAccessible(true);

        assertEquals(0.82, ((Double) method.invoke(service, "PLANTABLE", 0.20, 0.82)).doubleValue(), 1e-9);
    }

    @Test
    void mockDataCannotBecomeAPlantingRecommendationByDefault() throws Exception {
        LandSegmentService service = new LandSegmentService(null, null, null, null);
        Method mapper = LandSegmentService.class.getDeclaredMethod(
                "mapGeoDataToSegment", com.smartlandanalysis.geo.model.RawGeoData.class, LandPlot.class, int.class);
        mapper.setAccessible(true);

        LandSegment segment = (LandSegment) mapper.invoke(service,
                new GeoDataService().generateMockData(new GeoCoordinate(12.9716, 77.5946)),
                new LandPlot(), 0);

        assertEquals("MOCK", segment.getDataOrigin());
        assertEquals("UNKNOWN", segment.getSurfaceType());
        assertEquals(0.0, segment.getPlantableAreaFraction(), 1e-9);
        assertEquals("[]", segment.getNodePointsJson());
    }

    @Test
    void partialLiveDataWithoutSurfaceEvidenceCannotBecomeAPlantingRecommendation() throws Exception {
        LandSegmentService service = new LandSegmentService(null, null, null, null);
        Method mapper = LandSegmentService.class.getDeclaredMethod(
                "mapGeoDataToSegment", com.smartlandanalysis.geo.model.RawGeoData.class, LandPlot.class, int.class);
        mapper.setAccessible(true);

        var mock = new GeoDataService().generateMockData(new GeoCoordinate(12.9716, 77.5946));
        var partial = new com.smartlandanalysis.geo.model.RawGeoData(
                mock.getCoordinate(), mock.getElevationMetres(), mock.getSlopeDegrees(), mock.getSoilType(),
                mock.getSoilOrganicCarbon(), mock.getAnnualRainfallMm(), mock.getMeanTemperatureCelsius(),
                mock.getNdviProxy(), mock.getLandUseType(), mock.isTerrainHazard(), mock.getDataConfidence(),
                mock.getTerrainHazardReason(), "PLANTABLE", 0.1, 0.9, null,
                null, null, null, null, null, null, null, false, "PARTIAL");
        LandSegment segment = (LandSegment) mapper.invoke(service, partial, new LandPlot(), 0);

        assertEquals("PARTIAL", segment.getDataOrigin());
        assertEquals("UNKNOWN", segment.getSurfaceType());
        assertEquals(0.0, segment.getPlantableAreaFraction(), 1e-9);
        assertEquals("[]", segment.getNodePointsJson());
    }

    @Test
    void publicationSafeScoringGateRejectsNonRealSegments() throws Exception {
        PlantationService service = new PlantationService(
                null, null, null, null, null, null, null, null, null, null, null
        );

        Method method = PlantationService.class.getDeclaredMethod("scoreSegment", LandSegment.class, PlantProfile.class);
        method.setAccessible(true);

        LandSegment segment = new LandSegment();
        segment.setDataOrigin("PARTIAL");
        segment.setSurfaceType("PLANTABLE");
        segment.setPlantableAreaFraction(0.6);
        segment.setDataConfidence(0.6);

        PlantProfile plant = new PlantProfile();
        plant.setName("Coconut");

        Object bundle = method.invoke(service, segment, plant);
        assertNotNull(bundle);

        Method hybridMethod = bundle.getClass().getDeclaredMethod("hybridScore");
        hybridMethod.setAccessible(true);
        Object hybridScore = hybridMethod.invoke(bundle);
        assertEquals(0.0, ((Double) hybridScore).doubleValue(), 1e-9);
    }

    @Test
    void unverifiedSegmentsDoNotGeneratePlantingNodes() throws Exception {
        LandSegmentService service = new LandSegmentService(null, null, null, null);
        Method mapper = LandSegmentService.class.getDeclaredMethod(
                "mapGeoDataToSegment", com.smartlandanalysis.geo.model.RawGeoData.class, LandPlot.class, int.class);
        mapper.setAccessible(true);

        var mock = new GeoDataService().generateMockData(new GeoCoordinate(12.9716, 77.5946));
        var partial = new com.smartlandanalysis.geo.model.RawGeoData(
                mock.getCoordinate(), mock.getElevationMetres(), mock.getSlopeDegrees(), mock.getSoilType(),
                mock.getSoilOrganicCarbon(), mock.getAnnualRainfallMm(), mock.getMeanTemperatureCelsius(),
                mock.getNdviProxy(), mock.getLandUseType(), mock.isTerrainHazard(), mock.getDataConfidence(),
                mock.getTerrainHazardReason(), "PLANTABLE", 0.75, 0.9, null,
                null, null, null, null, null, null, null, false, "PARTIAL");

        LandSegment segment = (LandSegment) mapper.invoke(service, partial, new LandPlot(), 0);

        assertEquals("PARTIAL", segment.getDataOrigin());
        assertEquals("UNKNOWN", segment.getSurfaceType());
        assertEquals("[]", segment.getNodePointsJson());
    }

    @Test
    void mlScoringRequiresExplicitRealOutcomeValidationFlag() throws Exception {
        var gate = new com.smartlandanalysis.plantation.service.PublicationValidationService();
        PlantationService service = new PlantationService(
                null, null, null, null, null, null, null, null, null, null, gate
        );

        Method method = PlantationService.class.getDeclaredMethod("isMlScoringAllowed");
        method.setAccessible(true);

        var mlEnabled = com.smartlandanalysis.plantation.service.PublicationValidationService.class
                .getDeclaredField("suitabilityMlEnabled");
        mlEnabled.setAccessible(true);
        var approval = com.smartlandanalysis.plantation.service.PublicationValidationService.class
                .getDeclaredField("realOutcomeValidationApproved");
        approval.setAccessible(true);
        var validated = com.smartlandanalysis.plantation.service.PublicationValidationService.class
                .getDeclaredField("realOutcomeDatasetValidated");
        validated.setAccessible(true);

        assertEquals(false, method.invoke(service));

        mlEnabled.setBoolean(gate, true);
        approval.setBoolean(gate, false);
        validated.setBoolean(gate, false);
        assertEquals(false, method.invoke(service));

        approval.setBoolean(gate, true);
        validated.setBoolean(gate, false);
        assertEquals(false, method.invoke(service));

        validated.setBoolean(gate, true);
        assertEquals(true, method.invoke(service));
    }
}
