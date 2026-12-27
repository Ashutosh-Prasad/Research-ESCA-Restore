package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.data.PlantDataLoader;
import com.smartlandanalysis.plantation.dto.PlantEvaluationResponseDTO;
import com.smartlandanalysis.plantation.engine.*;
import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.repository.LandSegmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlantationServiceGateTest {

    private LandSegment realPlantableSegment() {
        LandSegment seg = new LandSegment();
        seg.setId(1L);
        seg.setSegmentIndex(0);
        seg.setDataOrigin("REAL");
        seg.setSurfaceType("PLANTABLE");
        seg.setPlantableAreaFraction(0.8);
        seg.setPlantableAreaHectares(0.4);
        seg.setSoilType("loamy");
        seg.setTemperature(26.0);
        seg.setRainfall(1200.0);
        seg.setSlope(5.0);
        seg.setElevation(300.0);
        seg.setVegetationIndex(0.55);
        seg.setDataConfidence(0.95);
        return seg;
    }

    private PlantationService buildService(
            LandSegmentRepository repo,
            MLService mlService,
            PublicationValidationService validationService,
            boolean legacyFallbackEnabled) {
        HybridScoringEngine hybrid = new HybridScoringEngine(new SuitabilityScoringEngine(), mlService);
        ClusteringService noopCluster = new ClusteringService() {
            @Override
            public int getClusterId(FeatureVector vector) {
                return 0;
            }
        };
        PlantationResultPersister noopPersister = new PlantationResultPersister(null, null, null) {
            @Override
            public void save(LandSegment segment, PlantProfile plant, double ruleScore, double mlScore,
                             double hybridScore, int clusterId, EconomicFeasibilityEngine.FeasibilityResult fr) {
                // no-op for unit test
            }
        };
        PlantationService svc = new PlantationService(
                repo,
                new PlantDataLoader(),
                new FeatureVectorBuilder(),
                new AdaptiveWeightEngine(),
                hybrid,
                new PlantationOptimizationEngine(),
                new ExplainabilityEngine(),
                new EconomicFeasibilityEngine(),
                noopCluster,
                noopPersister,
                validationService
        );
        ReflectionTestUtils.setField(svc, "surfacePrefilterEnabled", true);
        ReflectionTestUtils.setField(svc, "legacyRuleFallbackEnabled", legacyFallbackEnabled);
        return svc;
    }

    @Test
    void missingDatasetValidatedFlagBlocksMlAndReturnsBlockedDecisionWithoutNumericRuleScore() {
        LandSegmentRepository repo = mock(LandSegmentRepository.class);
        when(repo.findByLandPlotIdAndActiveTrue(7L)).thenReturn(List.of(realPlantableSegment()));

        AtomicBoolean mlCalled = new AtomicBoolean(false);
        MLService ml = new MLService() {
            @Override
            public EscaSurvivalPrediction predictSpeciesSurvival(LandSegment s, FeatureVector v, PlantProfile p) {
                mlCalled.set(true);
                throw new AssertionError("ML must not be called when dataset-validated=false");
            }
        };

        PublicationValidationService gate = new PublicationValidationService();
        ReflectionTestUtils.setField(gate, "suitabilityMlEnabled", true);
        ReflectionTestUtils.setField(gate, "realOutcomeValidationApproved", true);
        ReflectionTestUtils.setField(gate, "realOutcomeDatasetValidated", false);

        PlantationService svc = buildService(repo, ml, gate, false);
        List<PlantEvaluationResponseDTO> out = svc.evaluatePlant(7L, "Teak");

        assertEquals(1, out.size());
        assertFalse(mlCalled.get());
        assertEquals("ML_UNAVAILABLE_BLOCKED", out.get(0).getThreeWayDecision());
        assertEquals(0.0, out.get(0).getHybridScore(), 1e-9);
        assertEquals(0.0, out.get(0).getRuleScore(), 1e-9);
    }

    @Test
    void legacyRuleFallbackOnlyRunsWhenExplicitlyEnabled() {
        LandSegmentRepository repo = mock(LandSegmentRepository.class);
        when(repo.findByLandPlotIdAndActiveTrue(7L)).thenReturn(List.of(realPlantableSegment()));

        PublicationValidationService gate = new PublicationValidationService();
        PlantationService svc = buildService(repo, new MLService(), gate, true);

        List<PlantEvaluationResponseDTO> out = svc.evaluatePlant(7L, "Teak");
        assertEquals("RULE_ONLY", out.get(0).getThreeWayDecision());
        assertTrue(out.get(0).getRuleScore() > 0.0);
        assertTrue(out.get(0).getHybridScore() > 0.0);
    }

    @Test
    void unindexedSpeciesForcesDeferFieldAuditEvenIfMlReturnsRecommend() {
        LandSegmentRepository repo = mock(LandSegmentRepository.class);
        when(repo.findByLandPlotIdAndActiveTrue(7L)).thenReturn(List.of(realPlantableSegment()));

        MLService ml = new MLService() {
            @Override
            public EscaSurvivalPrediction predictSpeciesSurvival(LandSegment s, FeatureVector v, PlantProfile p) {
                return new EscaSurvivalPrediction(
                        "Dalbergia sissoo", false, 0.78, 78.0, 0.55, 0.92, 0.4, true, "RECOMMEND"
                );
            }
        };

        PublicationValidationService gate = new PublicationValidationService();
        ReflectionTestUtils.setField(gate, "suitabilityMlEnabled", true);
        ReflectionTestUtils.setField(gate, "realOutcomeValidationApproved", true);
        ReflectionTestUtils.setField(gate, "realOutcomeDatasetValidated", true);

        PlantationService svc = buildService(repo, ml, gate, false);
        List<PlantEvaluationResponseDTO> out = svc.evaluatePlant(7L, "Shisham");

        assertEquals("DEFER_FIELD_AUDIT", out.get(0).getThreeWayDecision());
    }

    @Test
    void optimizePortfolioFailsClosedUntilValidatedStressInputsAreAvailable() {
        LandSegmentRepository repo = mock(LandSegmentRepository.class);
        when(repo.findByLandPlotIdAndActiveTrue(7L)).thenReturn(List.of(realPlantableSegment()));

        AtomicBoolean called = new AtomicBoolean(false);
        MLService ml = new MLService() {
            @Override
            public Map<String, Object> optimizePortfolio(LandSegment s, List<String> candidates, double wMax) {
                called.set(true);
                return Map.of("allocation", List.of());
            }
        };

        PublicationValidationService gate = new PublicationValidationService();
        ReflectionTestUtils.setField(gate, "suitabilityMlEnabled", true);
        ReflectionTestUtils.setField(gate, "realOutcomeValidationApproved", true);
        ReflectionTestUtils.setField(gate, "realOutcomeDatasetValidated", true);

        PlantationService svc = buildService(repo, ml, gate, false);
        Map<String, Object> response = svc.optimizeMultiSpeciesPortfolio(7L, 0.45);

        assertEquals("PORTFOLIO_STRESS_INPUTS_UNAVAILABLE", response.get("status"));
        assertEquals(List.of(), response.get("allocation"));
        assertTrue(String.valueOf(response.get("message")).contains("P10 precipitation"));
        assertFalse(called.get(), "The Flask optimizer must not receive fabricated or incomplete stress inputs");
    }
}
