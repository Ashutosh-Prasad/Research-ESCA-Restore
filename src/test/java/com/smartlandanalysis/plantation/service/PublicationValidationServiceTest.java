package com.smartlandanalysis.plantation.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicationValidationServiceTest {

    @Test
    void defaultStatusBlocksPredictiveAccuracyClaims() {
        PublicationValidationService service = configuredService(false, false, false, false, false, false);

        Map<String, Object> status = service.getValidationStatus();

        assertFalse((Boolean) status.get("publicationMlAllowed"));
        assertFalse((Boolean) status.get("thirdPartyVerificationConfigured"));
        assertEquals("Source-evidence reliability", status.get("confidenceMetricName"));
        assertTrue(String.valueOf(status.get("accuracyClaimStatus")).contains("Blocked"));
        assertTrue(String.valueOf(status.get("approvedDatasetLimit")).contains("not field-survey ground truth"));
    }

    @Test
    void approvedOutcomeAndExternalSourcesEnablePublicationMlStatus() {
        PublicationValidationService service = configuredService(true, true, true, false, false, true);

        Map<String, Object> status = service.getValidationStatus();

        assertTrue((Boolean) status.get("publicationMlAllowed"));
        assertTrue((Boolean) status.get("thirdPartyVerificationConfigured"));
        assertTrue((Boolean) status.get("independentSurfaceConfigured"));
        assertTrue((Boolean) status.get("hazardVerificationConfigured"));
    }

    @Test
    void approvalWithoutValidatedDatasetStillBlocksPublicationMl() {
        PublicationValidationService service = configuredService(true, true, true, false, false, true);
        ReflectionTestUtils.setField(service, "realOutcomeDatasetValidated", false);

        Map<String, Object> status = service.getValidationStatus();

        assertFalse((Boolean) status.get("publicationMlAllowed"));
        assertTrue(String.valueOf(status.get("blockers")).contains("dataset validation evidence"));
    }

    @Test
    void validationStatusIncludesHierarchicalGates() {
        PublicationValidationService service = configuredService(false, false, false, false, false, false);
        Map<String, Object> status = service.getValidationStatus();

        @SuppressWarnings("unchecked")
        Map<String, Object> gates = (Map<String, Object>) status.get("hierarchicalGates");
        assertEquals(false, gates.get("simulationBenchmarkReady"));
        assertEquals(false, gates.get("independentReferenceValidationReady"));
        assertEquals(false, gates.get("empiricalOutcomeValidationReady"));
        assertEquals(false, gates.get("fullPublicationReady"));
    }

    @Test
    void allEightFlagCombinationsRequireAllThreeGatesForMlScoring() {
        for (int mask = 0; mask < 8; mask++) {
            boolean enabled = (mask & 1) != 0;
            boolean approved = (mask & 2) != 0;
            boolean validated = (mask & 4) != 0;

            PublicationValidationService service = new PublicationValidationService();
            ReflectionTestUtils.setField(service, "suitabilityMlEnabled", enabled);
            ReflectionTestUtils.setField(service, "realOutcomeValidationApproved", approved);
            ReflectionTestUtils.setField(service, "realOutcomeDatasetValidated", validated);

            boolean expected = enabled && approved && validated;
            assertEquals(expected, service.isMlScoringAllowed(),
                    "Mismatch for enabled=" + enabled + " approved=" + approved + " validated=" + validated);
            assertEquals(expected, service.getValidationStatus().get("publicationMlAllowed"));
        }
    }

    @Test
    void empiricalValidationSummaryRemainsFailClosedUntilRealEvaluationExists() {
        PublicationValidationService service = new PublicationValidationService();
        Map<String, Object> summary = service.getEmpiricalValidationSummary();

        assertEquals("BLOCKED", summary.get("status"));
        assertEquals(false, summary.get("trainingReady"));
        assertNull(summary.get("metrics"));
    }

    private PublicationValidationService configuredService(
            boolean suitabilityMlEnabled,
            boolean realOutcomeValidationApproved,
            boolean secondarySurfaceEnabled,
            boolean externalSurfaceEnabled,
            boolean externalHazardEnabled,
            boolean wmsHazardEnabled) {
        PublicationValidationService service = new PublicationValidationService();
        ReflectionTestUtils.setField(service, "suitabilityMlEnabled", suitabilityMlEnabled);
        ReflectionTestUtils.setField(service, "realOutcomeValidationApproved", realOutcomeValidationApproved);
        ReflectionTestUtils.setField(service, "realOutcomeDatasetValidated", true);
        ReflectionTestUtils.setField(service, "secondarySurfaceEnabled", secondarySurfaceEnabled);
        ReflectionTestUtils.setField(service, "externalSurfaceEnabled", externalSurfaceEnabled);
        ReflectionTestUtils.setField(service, "externalHazardEnabled", externalHazardEnabled);
        ReflectionTestUtils.setField(service, "wmsHazardEnabled", wmsHazardEnabled);
        return service;
    }
}
