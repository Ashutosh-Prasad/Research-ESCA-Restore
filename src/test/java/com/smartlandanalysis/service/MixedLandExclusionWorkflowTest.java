package com.smartlandanalysis.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.entity.SuitabilityResult;
import com.smartlandanalysis.plantation.engine.EconomicFeasibilityEngine;
import com.smartlandanalysis.plantation.engine.HybridScoringEngine;
import com.smartlandanalysis.plantation.engine.PlantationOptimizationEngine;
import com.smartlandanalysis.plantation.engine.SuitabilityScoringEngine;
import com.smartlandanalysis.plantation.engine.YieldCalculationEngine;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.plantation.service.MLService;
import com.smartlandanalysis.plantation.service.PlantationResultPersister;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MixedLandExclusionWorkflowTest {

    private static final List<String> EXCLUDED_SURFACES = List.of(
            "WATER", "CONCRETE", "ROAD", "BUILDING", "URBAN", "ASPHALT", "RAIL");

    @Test
    void excludedSurfacesCannotProduceScoresNodesOrPersistedYield() throws Exception {
        LandSegmentService segmentService = new LandSegmentService(null, null, null, null);
        Method plantableArea = LandSegmentService.class.getDeclaredMethod(
                "calculatePlantableAreaFraction", String.class, Double.class, Double.class);
        plantableArea.setAccessible(true);
        Method nodes = LandSegmentService.class.getDeclaredMethod("generateNodePointsJson", LandSegment.class);
        nodes.setAccessible(true);

        HybridScoringEngine scoringEngine = new HybridScoringEngine(
                new SuitabilityScoringEngine(), highScoreMlService());
        EconomicFeasibilityEngine feasibilityEngine = new EconomicFeasibilityEngine();
        PlantProfile plant = testPlant();

        for (String surface : EXCLUDED_SURFACES) {
            LandSegment segment = new LandSegment();
            segment.setSurfaceType(surface);
            segment.setPlantableAreaFraction((Double) plantableArea.invoke(segmentService, surface, 0.0, 1.0));
            segment.setPlantableAreaHectares(1.0);
            segment.setSegmentLat(12.9716);
            segment.setSegmentLng(77.5946);
            segment.setSlope(0.0);
            segment.setDataConfidence(1.0);

            double score = scoringEngine.computeHybridScore(segment, 100.0, 100.0, 1.0);
            var feasibility = feasibilityEngine.evaluate(segment, score, plant, 100.0, 1.0, false);

            assertEquals(0.0, segment.getPlantableAreaFraction(), surface + " must have no plantable area");
            assertEquals(0.0, score, surface + " must have no final score");
            assertFalse(feasibility.feasible(), surface + " must not be feasible");
            assertEquals("[]", nodes.invoke(segmentService, segment), surface + " must have no planting nodes");

            SuitabilityResult persisted = persist(segment, plant, score, feasibility);
            assertFalse(persisted.isEconomicallyFeasible());
            assertEquals(0.0, persisted.getYieldPerSegment(), 1e-9, surface + " must not persist yield");
            assertEquals(0.0, persisted.getEstimatedPlantCount(), 1e-9, surface + " must not persist plants");
        }
    }

    @Test
    void hazardousPlantableSurfaceCannotProduceNodesOrPersistedYield() throws Exception {
        LandSegmentService segmentService = new LandSegmentService(null, null, null, null);
        Method nodes = LandSegmentService.class.getDeclaredMethod("generateNodePointsJson", LandSegment.class);
        nodes.setAccessible(true);

        LandSegment segment = new LandSegment();
        segment.setSurfaceType("PLANTABLE");
        segment.setPlantableAreaFraction(0.9);
        segment.setPlantableAreaHectares(0.9);
        segment.setSegmentLat(12.9716);
        segment.setSegmentLng(77.5946);
        segment.setSlope(8.0);
        segment.setDataConfidence(1.0);
        segment.setTerrainHazard(true);

        HybridScoringEngine scoringEngine = new HybridScoringEngine(
                new SuitabilityScoringEngine(), highScoreMlService());
        PlantProfile plant = testPlant();
        double score = scoringEngine.computeHybridScore(segment, 100.0, 100.0, 1.0);
        var feasibility = new EconomicFeasibilityEngine().evaluate(segment, score, plant, 100.0, 1.0, true);

        assertEquals(0.0, score);
        assertFalse(feasibility.feasible());
        assertEquals("[]", nodes.invoke(segmentService, segment));

        SuitabilityResult persisted = persist(segment, plant, score, feasibility);
        assertEquals(0.0, persisted.getYieldPerSegment(), 1e-9);
        assertEquals(0.0, persisted.getEstimatedPlantCount(), 1e-9);
    }

    private SuitabilityResult persist(LandSegment segment,
                                      PlantProfile plant,
                                      double score,
                                      EconomicFeasibilityEngine.FeasibilityResult feasibility) {
        SuitabilityResultRepository repository = mock(SuitabilityResultRepository.class);
        when(repository.findBySegmentIdAndPlantName(segment.getId(), plant.getName()))
                .thenReturn(Optional.empty());
        when(repository.save(any(SuitabilityResult.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PlantationResultPersister persister = new PlantationResultPersister(
                repository, new YieldCalculationEngine(), new PlantationOptimizationEngine());
        persister.save(segment, plant, score, score, score, 0, feasibility);

        ArgumentCaptor<SuitabilityResult> captor = ArgumentCaptor.forClass(SuitabilityResult.class);
        org.mockito.Mockito.verify(repository).save(captor.capture());
        return captor.getValue();
    }

    private MLService highScoreMlService() {
        return new MLService() {
            @Override
            public double predictSuitability(com.smartlandanalysis.plantation.model.FeatureVector vector) {
                return 100.0;
            }
        };
    }

    private PlantProfile testPlant() {
        PlantProfile plant = new PlantProfile();
        plant.setName("Test Plant");
        plant.setPlantSpacing(10.0);
        plant.setRowSpacing(10.0);
        plant.setYieldFactor(1.0);
        return plant;
    }
}
