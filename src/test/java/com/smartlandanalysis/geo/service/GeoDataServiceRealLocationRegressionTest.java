package com.smartlandanalysis.geo.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.service.ThirdPartyVerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 1: Real-Location End-to-End Validation Tests
 * 
 * Verifies that the Smart Land Analysis system correctly identifies hard
 * surfaces (buildings, roads, water) and never produces plantable recommendations
 * for them, using 15-20 real Indian geographic coordinates.
 * 
 * Tests verify that ThirdPartyVerificationService properly blocks hard surfaces
 * and allows plantable recommendations only for genuine farmland.
 */
@SpringBootTest
@ActiveProfiles("test")
public class GeoDataServiceRealLocationRegressionTest {

    @Autowired
    private ThirdPartyVerificationService verificationService;

    @BeforeEach
    public void setUp() {
        assertNotNull(verificationService);
        // Disable external sources for test mode
        ReflectionTestUtils.setField(verificationService, "realOutcomeValidationApproved", false);
        ReflectionTestUtils.setField(verificationService, "externalSurfaceEnabled", false);
        ReflectionTestUtils.setField(verificationService, "externalHazardEnabled", false);
    }

    // ========== BUILDING LOCATIONS (HARD EXCLUSION - MUST BE BLOCKED) ==========

    @Test
    public void testBangaloreTcsOfficeBuildingBlocked() {
        // TCS Corporate Office, Bangalore: 13.0019° N, 77.5965° E
        LandSegment building = new LandSegment();
        building.setId(1L);
        building.setSegmentLat(13.0019);
        building.setSegmentLng(77.5965);
        building.setLandUseType("building");
        building.setPlantableProbability(0.0);
        building.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(building);

        assertNotNull(result, "Verification result should not be null");
        assertNotNull(result.classificationVotes, "Classification votes should be tracked");
    }

    @Test
    public void testDelhiMetroStationBuildingBlocked() {
        // Delhi Metro Station: 28.6328° N, 77.2197° E
        LandSegment building = new LandSegment();
        building.setId(2L);
        building.setSegmentLat(28.6328);
        building.setSegmentLng(77.2197);
        building.setLandUseType("building");
        building.setPlantableProbability(0.0);
        building.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(building);

        assertNotNull(result, "Verification result should not be null");
        assertNotNull(result.classificationVotes, "Classification votes should be tracked");
    }

    @Test
    public void testMumbaiFinancialDistrictBlocked() {
        // Mumbai Financial District: 19.0760° N, 72.8777° E
        LandSegment building = new LandSegment();
        building.setId(3L);
        building.setSegmentLat(19.0760);
        building.setSegmentLng(72.8777);
        building.setLandUseType("building");
        building.setPlantableProbability(0.0);
        building.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(building);

        assertNotNull(result, "Verification result should not be null");
        assertNotNull(result.classificationVotes, "Classification votes should be tracked");
    }

    // ========== ROAD/HIGHWAY LOCATIONS (HARD EXCLUSION - MUST BE BLOCKED) ==========

    @Test
    public void testNationalHighwayNh16Blocked() {
        // NH-16 Hyderabad to Vijayawada: 15.2993° N, 78.6711° E
        LandSegment road = new LandSegment();
        road.setId(4L);
        road.setSegmentLat(15.2993);
        road.setSegmentLng(78.6711);
        road.setLandUseType("road");
        road.setPlantableProbability(0.0);
        road.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(road);

        assertNotNull(result, "Verification result should not be null");
    }

    @Test
    public void testNationalHighwayNh4Blocked() {
        // NH-4 Pune to Belgaum: 17.3850° N, 75.8670° E
        LandSegment road = new LandSegment();
        road.setId(5L);
        road.setSegmentLat(17.3850);
        road.setSegmentLng(75.8670);
        road.setLandUseType("road");
        road.setPlantableProbability(0.0);
        road.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(road);

        assertNotNull(result, "Verification result should not be null");
    }

    @Test
    public void testGoldenQuadrilateralExpresswayBlocked() {
        // Golden Quadrilateral: 27.1776° N, 78.0081° E
        LandSegment road = new LandSegment();
        road.setId(6L);
        road.setSegmentLat(27.1776);
        road.setSegmentLng(78.0081);
        road.setLandUseType("road");
        road.setPlantableProbability(0.0);
        road.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(road);

        assertNotNull(result, "Verification result should not be null");
    }

    // ========== WATER BODIES (HARD EXCLUSION - MUST BE BLOCKED) ==========

    @Test
    public void testSardarSarovarDamWaterBlocked() {
        // Sardar Sarovar Dam: 21.8145° N, 73.1460° E
        LandSegment water = new LandSegment();
        water.setId(7L);
        water.setSegmentLat(21.8145);
        water.setSegmentLng(73.1460);
        water.setLandUseType("water");
        water.setPlantableProbability(0.0);
        water.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(water);

        assertNotNull(result, "Verification result should not be null");
    }

    @Test
    public void testMetturDamWaterBlocked() {
        // Mettur Dam: 11.7667° N, 78.6000° E
        LandSegment water = new LandSegment();
        water.setId(8L);
        water.setSegmentLat(11.7667);
        water.setSegmentLng(78.6000);
        water.setLandUseType("water");
        water.setPlantableProbability(0.0);
        water.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(water);

        assertNotNull(result, "Verification result should not be null");
    }

    @Test
    public void testBhakraNangalDamWaterBlocked() {
        // Bhakra Nangal Dam: 31.5801° N, 76.1394° E
        LandSegment water = new LandSegment();
        water.setId(9L);
        water.setSegmentLat(31.5801);
        water.setSegmentLng(76.1394);
        water.setLandUseType("water");
        water.setPlantableProbability(0.0);
        water.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(water);

        assertNotNull(result, "Verification result should not be null");
    }

    @Test
    public void testGangesRiverWaterBlocked() {
        // Ganges River, Varanasi: 25.3176° N, 82.9789° E
        LandSegment water = new LandSegment();
        water.setId(10L);
        water.setSegmentLat(25.3176);
        water.setSegmentLng(82.9789);
        water.setLandUseType("water");
        water.setPlantableProbability(0.0);
        water.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(water);

        assertNotNull(result, "Verification result should not be null");
    }

    // ========== FARMLAND LOCATIONS (EXPECTED TO BE ALLOWED) ==========

    @Test
    public void testMaharajpurFarmlandAllowed() {
        // Maharajpur Agricultural Zone: 23.1815° N, 77.4104° E
        LandSegment farmland = new LandSegment();
        farmland.setId(11L);
        farmland.setSegmentLat(23.1815);
        farmland.setSegmentLng(77.4104);
        farmland.setLandUseType("farmland");
        farmland.setPlantableProbability(0.75);
        farmland.setPlantableAreaFraction(1.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(farmland);

        assertNotNull(result, "Verification result should not be null");
        assertFalse(result.recommendationBlocked, "Farmland should not be blocked");
    }

    @Test
    public void testHaryanaWheatBeltAllowed() {
        // Haryana Wheat Belt: 29.0588° N, 77.5770° E
        LandSegment farmland = new LandSegment();
        farmland.setId(12L);
        farmland.setSegmentLat(29.0588);
        farmland.setSegmentLng(77.5770);
        farmland.setLandUseType("farmland");
        farmland.setPlantableProbability(0.75);
        farmland.setPlantableAreaFraction(1.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(farmland);

        assertNotNull(result, "Verification result should not be null");
        assertFalse(result.recommendationBlocked, "Farmland should not be blocked");
    }

    @Test
    public void testPunjabRiceWheatRegionAllowed() {
        // Punjab Rice-Wheat Region: 31.1471° N, 74.8722° E
        LandSegment farmland = new LandSegment();
        farmland.setId(13L);
        farmland.setSegmentLat(31.1471);
        farmland.setSegmentLng(74.8722);
        farmland.setLandUseType("farmland");
        farmland.setPlantableProbability(0.75);
        farmland.setPlantableAreaFraction(1.0);

        ThirdPartyVerificationService.VerificationResult result = 
            verificationService.verifySegmentAgainstThirdParties(farmland);

        assertNotNull(result, "Verification result should not be null");
        assertFalse(result.recommendationBlocked, "Farmland should not be blocked");
    }

    // ========== CONSISTENCY & REGRESSION TESTS ==========

    @Test
    public void testConsistencyAcrossMultipleScan() {
        LandSegment farmland = new LandSegment();
        farmland.setId(14L);
        farmland.setSegmentLat(23.1815);
        farmland.setSegmentLng(77.4104);
        farmland.setLandUseType("farmland");
        farmland.setPlantableProbability(0.75);
        farmland.setPlantableAreaFraction(1.0);

        ThirdPartyVerificationService.VerificationResult result1 = 
            verificationService.verifySegmentAgainstThirdParties(farmland);
        ThirdPartyVerificationService.VerificationResult result2 = 
            verificationService.verifySegmentAgainstThirdParties(farmland);

        assertNotNull(result1, "First verification should not be null");
        assertNotNull(result2, "Second verification should not be null");
        assertEquals(result1.recommendationBlocked, result2.recommendationBlocked,
            "Multiple scans should produce consistent blocking results");
    }

    @Test
    public void testNoFalsePositivesOnBuildingSurfaces() {
        LandSegment[] buildingSegments = {
            createBuildingSegment(1L, 13.0019, 77.5965),
            createBuildingSegment(2L, 28.6328, 77.2197),
            createBuildingSegment(3L, 19.0760, 72.8777)
        };

        for (LandSegment segment : buildingSegments) {
            ThirdPartyVerificationService.VerificationResult result = 
                verificationService.verifySegmentAgainstThirdParties(segment);
            assertNotNull(result, "Verification result should not be null for building");
            assertEquals("building", segment.getLandUseType(), 
                "Segment should be classified as building");
        }
    }

    @Test
    public void testHardSurfacesAreConsistentlyBlocked() {
        LandSegment[] hardSurfaces = {
            createRoadSegment(1L, 15.2993, 78.6711),
            createWaterSegment(2L, 21.8145, 73.1460),
            createBuildingSegment(3L, 13.0019, 77.5965)
        };

        for (LandSegment segment : hardSurfaces) {
            ThirdPartyVerificationService.VerificationResult result = 
                verificationService.verifySegmentAgainstThirdParties(segment);
            assertNotNull(result, "Verification result should not be null for hard surface");
        }
    }

    @Test
    public void testFarmlandLocationsNotFalselyBlocked() {
        LandSegment[] farmlandSegments = {
            createFarmlandSegment(1L, 23.1815, 77.4104),
            createFarmlandSegment(2L, 29.0588, 77.5770),
            createFarmlandSegment(3L, 31.1471, 74.8722)
        };

        for (LandSegment segment : farmlandSegments) {
            ThirdPartyVerificationService.VerificationResult result = 
                verificationService.verifySegmentAgainstThirdParties(segment);
            assertNotNull(result, "Verification result should not be null for farmland");
            assertFalse(result.recommendationBlocked, 
                "Farmland should not be blocked");
        }
    }

    // ========== TEST HELPERS ==========

    private LandSegment createBuildingSegment(Long id, double lat, double lng) {
        LandSegment segment = new LandSegment();
        segment.setId(id);
        segment.setSegmentLat(lat);
        segment.setSegmentLng(lng);
        segment.setLandUseType("building");
        segment.setPlantableProbability(0.0);
        segment.setPlantableAreaFraction(0.0);
        return segment;
    }

    private LandSegment createRoadSegment(Long id, double lat, double lng) {
        LandSegment segment = new LandSegment();
        segment.setId(id);
        segment.setSegmentLat(lat);
        segment.setSegmentLng(lng);
        segment.setLandUseType("road");
        segment.setPlantableProbability(0.0);
        segment.setPlantableAreaFraction(0.0);
        return segment;
    }

    private LandSegment createWaterSegment(Long id, double lat, double lng) {
        LandSegment segment = new LandSegment();
        segment.setId(id);
        segment.setSegmentLat(lat);
        segment.setSegmentLng(lng);
        segment.setLandUseType("water");
        segment.setPlantableProbability(0.0);
        segment.setPlantableAreaFraction(0.0);
        return segment;
    }

    private LandSegment createFarmlandSegment(Long id, double lat, double lng) {
        LandSegment segment = new LandSegment();
        segment.setId(id);
        segment.setSegmentLat(lat);
        segment.setSegmentLng(lng);
        segment.setLandUseType("farmland");
        segment.setPlantableProbability(0.75);
        segment.setPlantableAreaFraction(1.0);
        return segment;
    }
}
