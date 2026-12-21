package com.smartlandanalysis.geo.service;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeoDataServiceHazardTest {

    @Test
    void offlineDataIsExplicitlyMarkedAsMock() {
        var data = new GeoDataService().generateMockData(
                new com.smartlandanalysis.geo.model.GeoCoordinate(12.9716, 77.5946));

        org.junit.jupiter.api.Assertions.assertEquals("MOCK", data.getDataOrigin());
    }

    @Test
    void unavailableLiveEvidenceIsPartialRatherThanSeededMockData() {
        var data = new GeoDataService().generateUnavailableData(
                new com.smartlandanalysis.geo.model.GeoCoordinate(12.9716, 77.5946),
                "test provider outage");

        org.junit.jupiter.api.Assertions.assertEquals("PARTIAL", data.getDataOrigin());
        org.junit.jupiter.api.Assertions.assertEquals("UNKNOWN", data.getSurfaceType());
        org.junit.jupiter.api.Assertions.assertEquals(0.0, data.getPlantableProbability());
    }

    @Test
    void elevationAloneDoesNotCreateFloodOrLandslideHazard() throws Exception {
        List<String> highFlatDry = hazardReasons(0.0, 1_500.0, 800.0, "FARMLAND", false);
        List<String> lowFlatDry = hazardReasons(0.0, 5.0, 600.0, "FARMLAND", false);
        List<String> steepButUncorroborated = hazardReasons(21.0, 10.0, 800.0, "FARMLAND", false);

        assertTrue(highFlatDry.isEmpty(), "High elevation alone must not create a hazard");
        assertTrue(lowFlatDry.isEmpty(), "Low elevation alone must not create flood risk");
        assertTrue(steepButUncorroborated.isEmpty(), "Steep slope without terrain or rainfall evidence must not create landslide risk");
    }

    @Test
    void corroboratingSignalsCreateSpecificHazardReasons() throws Exception {
        List<String> waterBackedFlood = hazardReasons(1.0, 5.0, 900.0, "FARMLAND", true);
        List<String> steepWetTerrain = hazardReasons(21.0, 120.0, 1_800.0, "FARMLAND", false);

        assertTrue(waterBackedFlood.stream().anyMatch(reason -> reason.contains("flood risk")));
        assertTrue(steepWetTerrain.stream().anyMatch(reason -> reason.contains("landslide/erosion risk")));
        assertFalse(steepWetTerrain.stream().anyMatch(reason -> reason.contains("flood risk")));
    }

    @Test
    void heuristicSignalsDoNotCreateHardExclusionsByDefault() {
        GeoDataService service = new GeoDataService();

        List<String> reasons = service.computeHardHazardReasons(
                25.0, 5.0, 2_500.0, "FARMLAND", true);

        assertTrue(reasons.isEmpty(),
                "Unverified heuristic signals must not create a hard disaster exclusion by default");
    }

    @Test
    void heuristicSignalsCanBeExplicitlyEnabledForDocumentedLocalRules() {
        GeoDataService service = new GeoDataService();
        org.springframework.test.util.ReflectionTestUtils.setField(
                service, "heuristicHazardHardExclusionEnabled", true);

        List<String> reasons = service.computeHardHazardReasons(
                25.0, 5.0, 2_500.0, "FARMLAND", true);

        assertFalse(reasons.isEmpty());
    }

    @Test
    void authoritativePositiveSignalCreatesSpecificHardHazard() {
        GeoDataService service = new GeoDataService();

        List<String> reasons = service.reconcileHazardsWithExternal(
                List.of(),
                new GeoDataService.ExternalHazardSignal(true, false, "AUTHORITATIVE_WMS",
                        "https://example.test/hazard?lat=12.97&lng=77.59"));

        assertTrue(reasons.stream().anyMatch(reason -> reason.contains("flood risk: verified by AUTHORITATIVE_WMS")));
        assertFalse(reasons.stream().anyMatch(reason -> reason.contains("landslide risk")));
    }

    @SuppressWarnings("unchecked")
    private List<String> hazardReasons(double slope,
                                       double elevation,
                                       double rainfall,
                                       String landUse,
                                       boolean waterNearby) throws Exception {
        GeoDataService service = new GeoDataService();
        Method method = GeoDataService.class.getDeclaredMethod(
                "computeTerrainHazardReasons",
                double.class, double.class, double.class, String.class, boolean.class);
        method.setAccessible(true);
        return (List<String>) method.invoke(service, slope, elevation, rainfall, landUse, waterNearby);
    }
}
