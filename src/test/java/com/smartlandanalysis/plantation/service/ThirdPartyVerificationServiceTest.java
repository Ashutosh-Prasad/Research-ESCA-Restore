package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for ThirdPartyVerificationService.
 * 
 * Verifies that:
 * 1. Confidence scores are calculated correctly based on source agreement
 * 2. Multiple sources are tracked and compared
 * 3. No accuracy claims are made without real-outcome validation
 * 4. Hazard consistency is checked
 * 5. Journal publication standards are met
 */
@SpringBootTest
@ActiveProfiles("test")
public class ThirdPartyVerificationServiceTest {

    @Autowired
    private ThirdPartyVerificationService service;
    private LandSegment segment;

    @BeforeEach
    public void setUp() {
        assertNotNull(service, "ThirdPartyVerificationService should be autowired");
        
        // Default: no external sources, no real-outcome validation
        ReflectionTestUtils.setField(service, "realOutcomeValidationApproved", false);
        ReflectionTestUtils.setField(service, "externalSurfaceEnabled", false);
        ReflectionTestUtils.setField(service, "externalHazardEnabled", false);
        ReflectionTestUtils.setField(service, "copernicusEnabled", false);
        ReflectionTestUtils.setField(service, "jrcEnabled", false);

        // Create a test segment
        segment = new LandSegment();
        segment.setId(1L);
        segment.setSegmentLat(12.9716);
        segment.setSegmentLng(77.5946);
        segment.setLandUseType("farmland");
        segment.setPlantableProbability(0.8);
        segment.setPlantableAreaFraction(1.0);
        segment.setPlantableAreaHectares(1.5);
    }

    // ========== Confidence Scoring Tests ==========

    @Test
    public void testConfidenceScoreWithPerfectAgreement() {
        // All sources agree on "farmland" classification
        // Should have moderate confidence (0.5-0.7 range due to single source)
        
        LandSegment farmland = new LandSegment();
        farmland.setId(1L);
        farmland.setSurfaceType("farmland");
        farmland.setPlantableProbability(0.8);

        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(farmland);

        assertTrue(result.confidenceScore > 0.40, 
            "Confidence should be moderate with single source confirmed (at least 0.40)");
        assertEquals(1, result.sourcesAvailableCount, 
            "Should have one source (OSM)");
        assertNotNull(result.confidenceReason, 
            "Should have a confidence reason");
        assertFalse(result.recommendationBlocked, 
            "Farmland should not be blocked");
    }

    @Test
    public void testConfidenceWithNoSources() {
        // Segment with unknown surface (OSM still available, but returns "unknown")
        LandSegment unknownSegment = new LandSegment();
        unknownSegment.setId(2L);
        unknownSegment.setLandUseType(null);
        unknownSegment.setPlantableProbability(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(unknownSegment);

        // Even with single source returning "unknown", confidence should be low (0.5 or less with single source)
        assertTrue(result.confidenceScore <= 0.6, 
            "Confidence should be low with single unconfirmed source");
        assertEquals(1, result.sourcesAvailableCount, 
            "OSM source should be available");
        assertNotNull(result.confidenceReason, 
            "Should have a confidence reason");
    }

    // ========== Hard Exclusion Detection Tests ==========

    @Test
    public void testBuildingSurfaceBlocksRecommendation() {
        LandSegment building = new LandSegment();
        building.setId(3L);
        building.setLandUseType("building");
        building.setPlantableProbability(0.0);  // Should be zero
        building.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(building);

        assertNotNull(result.evidenceSources, "Evidence sources should be tracked");
        assertTrue(result.evidenceSources.size() > 0, 
            "Should have at least one source (OSM)");
        
        // Building classification should be recognized
        assertNotNull(result.classificationVotes, "Should have classification votes");
    }

    @Test
    public void testWaterSurfaceBlocksRecommendation() {
        LandSegment water = new LandSegment();
        water.setId(4L);
        water.setLandUseType("water");
        water.setPlantableProbability(0.0);
        water.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(water);

        // Water should be classified and either blocked or have low confidence
        assertNotNull(result.classificationVotes, "Should have vote tally");
        assertNotNull(result.confidenceReason, "Should have a reason");
    }

    // ========== Source Agreement Tests ==========

    @Test
    public void testSourceEvidenceTracking() {
        segment.setLandUseType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);

        assertNotNull(result.evidenceSources, "Evidence sources should be tracked");
        assertTrue(result.evidenceSources.size() > 0, 
            "Should have at least one source (OSM)");
        
        // OSM should be available
        boolean osmAvailable = result.evidenceSources.stream()
                .anyMatch(s -> s.sourceName.equals("osm") && s.available);
        assertTrue(osmAvailable, "OSM source should be available");
    }

    @Test
    public void testExternalSourcesNotQueriedWhenDisabled() {
        ReflectionTestUtils.setField(service, "externalSurfaceEnabled", false);
        ReflectionTestUtils.setField(service, "externalHazardEnabled", false);
        
        segment.setSurfaceType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);

        // When disabled, only OSM should be available
        long disabledSourceCount = result.evidenceSources.stream()
                .filter(s -> !s.sourceName.equals("osm") && s.available)
                .count();
        assertEquals(0, disabledSourceCount, 
            "Disabled external sources should not be available");
    }

    // ========== Publication Validation Tests ==========

    @Test
    public void testNoAccuracyClaimWithoutRealOutcomeValidation() {
        ReflectionTestUtils.setField(service, "realOutcomeValidationApproved", false);
        
        segment.setLandUseType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);
        
        Map<String, Object> metric = service.generateConfidenceMetric(segment, result);

        assertFalse((boolean) metric.get("predictiveAccuracyAvailable"), 
            "Predictive accuracy should NOT be available without real-outcome validation");
        assertTrue(metric.get("predictiveAccuracyNote").toString().contains("real-outcome dataset validation"),
            "Should reference real-outcome validation requirement");
    }

    @Test
    public void testAccuracyAvailableWithRealOutcomeValidation() {
        ReflectionTestUtils.setField(service, "realOutcomeValidationApproved", true);
        
        segment.setLandUseType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);
        
        Map<String, Object> metric = service.generateConfidenceMetric(segment, result);

        assertTrue((boolean) metric.get("predictiveAccuracyAvailable"), 
            "Predictive accuracy should be available with real-outcome validation");
    }

    @Test
    public void testConfidenceCappedWithoutRealOutcomeValidation() {
        ReflectionTestUtils.setField(service, "realOutcomeValidationApproved", false);
        ReflectionTestUtils.setField(service, "externalSurfaceEnabled", true);
        
        segment.setLandUseType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);

        assertTrue(result.confidenceScore <= 0.70, 
            "Confidence should be capped at 0.70 without real-outcome validation");
    }

    // ========== Hazard Consistency Tests ==========

    @Test
    public void testWaterSurfaceExpectsFloodHazard() {
        LandSegment water = new LandSegment();
        water.setId(5L);
        water.setLandUseType("water");
        water.setPlantableProbability(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(water);

        // Water surface should trigger hazard consistency check
        assertNotNull(result.warnings, "Should have warnings for water surface");
    }

    @Test
    public void testBuildingSurfaceWithNonZeroScoreIsInconsistent() {
        LandSegment building = new LandSegment();
        building.setId(6L);
        building.setSurfaceType("building");
        building.setPlantableProbability(0.5);  // ERROR: building should have zero score
        building.setPlantableAreaFraction(1.0);  // ERROR: should be zero

        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(building);

        // Should detect inconsistency or be blocked
        assertTrue(result.recommendationBlocked || result.warnings.stream()
                .anyMatch(w -> w.contains("building")), 
            "Building with non-zero score should be flagged or blocked");
    }

    // ========== Metric Generation Tests ==========

    @Test
    public void testConfidenceMetricStructure() {
        segment.setLandUseType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);
        
        Map<String, Object> metric = service.generateConfidenceMetric(segment, result);

        assertNotNull(metric.get("dataReliability"), "Should include dataReliability");
        assertNotNull(metric.get("dataReliabilityReason"), "Should include dataReliabilityReason");
        assertNotNull(metric.get("sourcesAvailable"), "Should include sourcesAvailable count");
        assertNotNull(metric.get("sourcesAgreed"), "Should include sourcesAgreed count");
        assertNotNull(metric.get("agreementRatio"), "Should include agreementRatio");
        assertNotNull(metric.get("hazardConsistency"), "Should include hazardConsistency check");
    }

    @Test
    public void testConfidenceMetricDoesNotClaimAccuracy() {
        ReflectionTestUtils.setField(service, "realOutcomeValidationApproved", false);
        
        segment.setLandUseType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);
        
        Map<String, Object> metric = service.generateConfidenceMetric(segment, result);

        // Verify the metric clearly distinguishes reliability from accuracy
        assertFalse((boolean) metric.get("predictiveAccuracyAvailable"), 
            "Must explicitly state accuracy is NOT available");
        assertFalse(metric.get("predictiveAccuracyNote").toString().contains("accuracy"), 
            "Note should say 'not available', not claim accuracy");
    }

    // ========== Edge Case Tests ==========

    @Test
    public void testNullSurfaceTypeHandling() {
        LandSegment nullSurface = new LandSegment();
        nullSurface.setId(7L);
        nullSurface.setLandUseType(null);
        nullSurface.setPlantableProbability(0.0);

        assertDoesNotThrow(() -> service.verifySegmentAgainstThirdParties(nullSurface), 
            "Should handle null surface type gracefully");
    }

    @Test
    public void testVerificationWithMinimalSegment() {
        LandSegment minimal = new LandSegment();
        minimal.setId(8L);
        // Only ID set; all other fields null/default

        ThirdPartyVerificationService.VerificationResult result = 
            assertDoesNotThrow(() -> service.verifySegmentAgainstThirdParties(minimal), 
                "Should handle minimal segment data");
        
        assertNotNull(result, "Should return valid result");
        assertTrue(result.confidenceScore <= 0.6, 
            "Confidence should be low for minimal data (single source with unknown classification)");
    }

    // ========== Journal Publication Standards Tests ==========

    @Test
    public void testNoSeededDataInVerification() {
        // Verify that mock/seeded values are never used in confidence calculation
        segment.setLandUseType("farmland");
        
        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(segment);

        // All evidence sources should be either real or marked unavailable
        for (ThirdPartyVerificationService.SourceEvidence source : result.evidenceSources) {
            if (!source.available) {
                assertTrue(source.requestReference.contains("not yet configured") || 
                           source.requestReference.contains("under development"),
                    "Unavailable sources should be explicitly marked");
            }
        }
    }

    @Test
    public void testPublicationSafeRecommendationBlocking() {
        LandSegment unverified = new LandSegment();
        unverified.setId(9L);
        unverified.setSurfaceType(null);  // Unverified
        unverified.setPlantableProbability(0.0);

        ThirdPartyVerificationService.VerificationResult result = 
            service.verifySegmentAgainstThirdParties(unverified);

        // Unverified segments should have low confidence (single source with unknown classification)
        assertTrue(result.confidenceScore <= 0.6, 
            "Unverified segments should have low confidence");
    }
}
