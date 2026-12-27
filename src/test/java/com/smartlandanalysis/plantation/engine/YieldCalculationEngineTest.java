package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YieldCalculationEngineTest {

    @Test
    void zeroPlantableAreaProducesZeroYieldEvenWithHighScore() {
        YieldCalculationEngine engine = new YieldCalculationEngine();

        LandSegment segment = new LandSegment();
        segment.setPlantableAreaFraction(0.0);
        segment.setSurfaceType("CONCRETE");

        PlantProfile plant = new PlantProfile();
        plant.setName("Test Crop");
        plant.setPlantSpacing(1.0);
        plant.setRowSpacing(1.0);
        plant.setYieldFactor(1.0);

        double yield = engine.calculateSegmentYield(segment, plant, 100.0, 1.0);

        assertEquals(0.0, yield, 1e-9);
    }

    @Test
    void callerProvidedSlopeAdjustedDensityReducesYield() {
        YieldCalculationEngine engine = new YieldCalculationEngine();

        LandSegment segment = new LandSegment();
        segment.setPlantableAreaFraction(1.0);

        PlantProfile plant = new PlantProfile();
        plant.setName("Test Crop");
        plant.setPlantSpacing(1.0);
        plant.setRowSpacing(1.0);
        plant.setYieldFactor(1.0);

        double nominal = engine.calculateSegmentYield(segment, plant, 100.0, 1.0);
        double slopeAdjusted = engine.calculateSegmentYield(segment, plant, 100.0, 1.0, 5_000.0);

        assertEquals(10_000.0, nominal, 1e-9);
        assertEquals(5_000.0, slopeAdjusted, 1e-9);
        assertTrue(slopeAdjusted < nominal);
    }

    @Test
    void globalYieldEqualsTheSumOfViableSlopeAdjustedSegments() {
        YieldCalculationEngine engine = new YieldCalculationEngine();
        PlantationOptimizationEngine optimizationEngine = new PlantationOptimizationEngine();
        PlantProfile plant = new PlantProfile();
        plant.setName("Test Crop");
        plant.setPlantSpacing(2.0);
        plant.setRowSpacing(2.0);
        plant.setYieldFactor(0.8);

        LandSegment flat = new LandSegment();
        flat.setPlantableAreaFraction(1.0);
        flat.setSlope(0.0);
        double flatYield = engine.calculateSegmentYield(
                flat, plant, 80.0, 0.5,
                optimizationEngine.calculateDensityForSlope(plant, flat.getSlope()));

        LandSegment sloped = new LandSegment();
        sloped.setPlantableAreaFraction(0.5);
        sloped.setSlope(20.0);
        double slopedYield = engine.calculateSegmentYield(
                sloped, plant, 70.0, 0.5,
                optimizationEngine.calculateDensityForSlope(plant, sloped.getSlope()));

        double total = engine.calculateGlobalYield(List.of(
                new YieldCalculationEngine.SegmentYieldData(1L, 0, 0.5, 2_500.0, flatYield, 1_250.0),
                new YieldCalculationEngine.SegmentYieldData(2L, 1, 0.25, 1_736.111111, slopedYield, 434.027778)
        ));

        assertEquals(flatYield + slopedYield, total, 1e-9);
        assertTrue(flatYield > slopedYield, "Partial, steeper land must contribute less yield");
    }
}
