package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * YieldCalculationEngine — compatibility-only relative stem-output proxy
 * index based on plantable area, plant spacing, and suitability score.
 *
 * NOTE: Not used by the ESCA-Restore scientific survival pipeline and does NOT
 * produce calibrated biomass or harvest mass in kilograms. The output is a
 * dimensionless relative ranking proxy scaled by plant.yieldFactor (0–1).
 *
 * Formula (compatibility proxy only):
 *   proxyIndex = plantableAreaHa × densityPlantsPerHa × yieldFactor × scoreMultiplier
 *
 * Where:
 *   - plantableAreaHa = segment area × plantable_area_fraction
 *   - densityPlantsPerHa = (10000 m²/ha) / (plantSpacing × rowSpacing)
 *   - yieldPerPlantKg = plant.yieldFactor (0–1 normalized)
 *   - scoreMultiplier = (hybridScore / 100)^0.8  → discounts poor scores more gradually
 */
@Component
public class YieldCalculationEngine {

    private static final Logger log = LoggerFactory.getLogger(YieldCalculationEngine.class);

    /**
     * Calculate compatibility-only relative output proxy per segment.
     * Not a calibrated harvest mass in kilograms.
     */
    public double calculateSegmentYield(
            LandSegment segment,
            PlantProfile plant,
            double hybridScore,
            double segmentAreaHectares) {

        // Plant density (plants per hectare)
        // density = 10000 m² / (plantSpacing × rowSpacing)
        double plantSpacingM = plant.getPlantSpacing();
        double rowSpacingM = plant.getRowSpacing();

        if (plantSpacingM <= 0 || rowSpacingM <= 0) {
            log.warn("Invalid spacing for {}: plant={}, row={}", plant.getName(), plantSpacingM, rowSpacingM);
            return 0.0;
        }

        double densityPlantsPerHa = 10000.0 / (plantSpacingM * rowSpacingM);
        return calculateSegmentYield(segment, plant, hybridScore, segmentAreaHectares, densityPlantsPerHa);
    }

    public double calculateSegmentYield(
            LandSegment segment,
            PlantProfile plant,
            double hybridScore,
            double segmentAreaHectares,
            double densityPlantsPerHa) {

        double plantableAreaHa = segmentAreaHectares * segment.getPlantableAreaFraction();
        if (plantableAreaHa <= 0 || densityPlantsPerHa <= 0) {
            return 0.0;
        }

        // Yield per plant (normalized 0–1)
        double baseYieldPerPlant = plant.getYieldFactor(); // typically 0.5–1.0

        // Score multiplier (0–1) — applies a gentle discount for mediocre scores
        // Score of 100 → 1.0, Score of 50 → 0.42, Score of 0 → 0.0
        double scoreMultiplier = Math.pow(Math.max(0.0, hybridScore) / 100.0, 0.8);

        // Total yield = area × density × yield/plant × score adjustment
        double yieldPerSegment = plantableAreaHa * densityPlantsPerHa * baseYieldPerPlant * scoreMultiplier;

        return Math.max(0.0, yieldPerSegment);  // never negative
    }

    /**
     * Calculate global yield across all segments for one plant.
     */
    public double calculateGlobalYield(java.util.List<SegmentYieldData> segmentYields) {
        return segmentYields.stream()
                .mapToDouble(sy -> sy.yieldPerSegment)
                .sum();
    }

    /**
     * Container for per-segment yield data.
     */
    public static class SegmentYieldData {
        public long segmentId;
        public int segmentIndex;
        public double plantableAreaHa;
        public double densityPlantsPerHa;
        public double yieldPerSegment;
        public double estimatedPlantCount;

        public SegmentYieldData(
                long segmentId, int segmentIndex, double plantableAreaHa,
                double densityPlantsPerHa, double yieldPerSegment, double estimatedPlantCount) {
            this.segmentId = segmentId;
            this.segmentIndex = segmentIndex;
            this.plantableAreaHa = plantableAreaHa;
            this.densityPlantsPerHa = densityPlantsPerHa;
            this.yieldPerSegment = yieldPerSegment;
            this.estimatedPlantCount = estimatedPlantCount;
        }
    }
}
