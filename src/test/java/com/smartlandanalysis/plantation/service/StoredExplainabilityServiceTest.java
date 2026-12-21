package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.entity.SuitabilityResult;
import com.smartlandanalysis.plantation.data.PlantDataLoader;
import com.smartlandanalysis.plantation.dto.ExplainablePlantResponseDTO;
import com.smartlandanalysis.plantation.engine.PlantationOptimizationEngine;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StoredExplainabilityServiceTest {

    @Test
    void storedExplainablePlanForPlantPreservesRecommendationBlockReason() {
        SuitabilityResultRepository repository = mock(SuitabilityResultRepository.class);
        PlantationOptimizationEngine optimizationEngine = new PlantationOptimizationEngine() {
            @Override
            public double calculateDensityForSlope(PlantProfile plant, double slopeDeg) {
                return 100.0;
            }
        };

        PlantProfile plant = new PlantProfile();
        plant.setName("Mango");
        plant.setYieldFactor(0.8);

        PlantDataLoader plantDataLoader = new PlantDataLoader() {
            @Override
            public List<PlantProfile> loadPlants() {
                return List.of(plant);
            }
        };

        LandSegment segment = new LandSegment();
        segment.setId(123L);
        segment.setSegmentIndex(2);
        segment.setSegmentLat(12.9716);
        segment.setSegmentLng(77.5946);
        segment.setPlantableAreaFraction(0.5);
        segment.setPlantableAreaHectares(5.0);
        segment.setRecommendationBlockReason("real-source verification is required before recommendation generation");

        SuitabilityResult result = new SuitabilityResult();
        result.setSegment(segment);
        result.setPlantName("Mango");
        result.setHybridScore(32.0);
        result.setEconomicallyFeasible(false);
        result.setInfeasibilityReason("low score");
        result.setYieldPerSegment(0.0);
        result.setSegmentPlantableFraction(0.5);
        result.setEstimatedPlantCount(0.0);
        result.setAnalysedAt(LocalDateTime.now());

        when(repository.findBySegmentLandPlotIdAndPlantName(1L, "Mango"))
                .thenReturn(new java.util.ArrayList<>(List.of(result)));

        StoredExplainabilityService service = new StoredExplainabilityService(
                repository,
                mock(com.smartlandanalysis.repository.LandSegmentRepository.class),
                plantDataLoader,
                optimizationEngine
        );

        ExplainablePlantResponseDTO dto = service.getStoredExplainablePlanForPlant(1L, "Mango");

        assertEquals("Mango", dto.getPlantName());
        assertEquals(1, dto.getSegmentFeasibilityMap().size());
        assertEquals("real-source verification is required before recommendation generation",
                dto.getSegmentFeasibilityMap().get(0).recommendationBlockReason());
        assertEquals("low score", dto.getSegmentFeasibilityMap().get(0).reason());
    }
}
