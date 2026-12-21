package com.smartlandanalysis.geo.reliability;

import com.smartlandanalysis.entity.LandSegment;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReliabilityCalculatorTest {

    @Test
    void mockOrPartialDataIsAlwaysUnverified() {
        LandSegment segment = baseSegment();
        segment.setDataOrigin("MOCK");

        ReliabilityAssessment assessment = ReliabilityCalculator.assess(segment);

        assertEquals(0, assessment.score());
        assertEquals("Unverified", assessment.level());
    }

    @Test
    void provenanceAgreementStateReducesReliabilityWhenEvidenceIsUncertain() {
        LandSegment uncertain = baseSegment();
        uncertain.setDataOrigin("REAL");
        uncertain.setSurfaceType("PLANTABLE");
        uncertain.setNasaRainfallMm(1200.0);
        uncertain.setNasaTemperatureC(26.0);
        uncertain.setCrossValidationFlag(false);
        uncertain.setExternalFloodProne(false);
        uncertain.setProvenanceMetadataJson("{\"surfaceAgreement\":\"unavailable\",\"hazardAgreement\":\"heuristic-only\"}");

        ReliabilityAssessment assessment = ReliabilityCalculator.assess(uncertain);

        assertTrue(assessment.score() < 100);
        assertTrue(assessment.factors().stream().anyMatch(f -> f.contains("Surface agreement")));
    }

    @Test
    void completeAgreeingEvidenceScoresHigherThanIncompleteEvidence() {
        LandSegment complete = baseSegment();
        complete.setDataOrigin("REAL");
        complete.setSurfaceType("PLANTABLE");
        complete.setNasaRainfallMm(1200.0);
        complete.setNasaTemperatureC(26.0);
        complete.setCrossValidationFlag(false);
        complete.setExternalFloodProne(false);

        LandSegment incomplete = baseSegment();
        incomplete.setDataOrigin("REAL");
        incomplete.setSurfaceType("UNKNOWN");

        ReliabilityAssessment high = ReliabilityCalculator.assess(complete);
        ReliabilityAssessment low = ReliabilityCalculator.assess(incomplete);

        assertEquals(100, high.score());
        assertEquals("High evidence", high.level());
        assertTrue(low.score() < high.score());
        assertEquals("Limited evidence", low.level());
    }

    private LandSegment baseSegment() {
        LandSegment segment = new LandSegment();
        segment.setDataConfidence(1.0);
        segment.setProvenanceMetadataJson("{\"surfaceAgreement\":\"independent-surface-and-landuse-available\",\"hazardAgreement\":\"external-signal-available\"}");
        return segment;
    }
}
