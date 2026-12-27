package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.plantation.model.PlantProfile;
import org.springframework.stereotype.Component;

/**
 * PlantationOptimizationEngine — spatial and economic optimisation layer.
 *
 * Responsibilities:
 *   1. Compute optimal plantation density (plants per hectare) from spacing
 *   2. Estimate yield given suitability score and plant characteristics
 *   3. Compute recommended plant-to-plant and row-to-row spacing
 *      adjusted for slope (steeper terrain → wider spacing for stability)
 *
 * Density formula:
 *   density = 10 000 / (plantSpacing × rowSpacing)   [plants per hectare]
 *   10 000 m² = 1 hectare
 *
 * Yield formula:
 *   yield = density × yieldFactor × (hybridScore / 100)
 *   This expresses expected productive output normalised by land suitability.
 *
 * Slope-adjusted spacing:
 *   For slopes > 10° each additional degree adds a 2% spacing buffer
 *   to account for reduced root anchorage and higher runoff on steep terrain.
 */
@Component
public class PlantationOptimizationEngine {

    private static final double SLOPE_SPACING_THRESHOLD_DEG = 10.0;
    private static final double SLOPE_SPACING_BUFFER_PER_DEG = 0.02;  // 2% per degree

    // ─── Density ─────────────────────────────────────────────────────────────

    /**
     * Standard density without slope adjustment.
     */
    public double calculateDensity(PlantProfile plant) {
        double ps = Math.max(0.1, plant.getPlantSpacing());
        double rs = Math.max(0.1, plant.getRowSpacing());
        return 10_000.0 / (ps * rs);
    }

    /**
     * Slope-adjusted density — accounts for terrain-induced spacing increase.
     *
     * @param plant      plant profile containing nominal spacing values
     * @param slopeDeg   actual slope in degrees for this segment
     */
    public double calculateDensityForSlope(PlantProfile plant, double slopeDeg) {
        double multiplier = 1.0;
        if (slopeDeg > SLOPE_SPACING_THRESHOLD_DEG) {
            double extraDeg = slopeDeg - SLOPE_SPACING_THRESHOLD_DEG;
            multiplier = 1.0 + extraDeg * SLOPE_SPACING_BUFFER_PER_DEG;
        }
        double ps = Math.max(0.1, plant.getPlantSpacing() * multiplier);
        double rs = Math.max(0.1, plant.getRowSpacing()   * multiplier);
        return 10_000.0 / (ps * rs);
    }

    // ─── Yield estimate ───────────────────────────────────────────────────────

    /**
     * Yield estimate in abstract productive units per hectare.
     * (unit = plants × yieldFactor, interpreted per-plant-type)
     */
    public double calculateYield(double hybridScore, PlantProfile plant) {
        double density = calculateDensity(plant);
        return density * plant.getYieldFactor() * (hybridScore / 100.0);
    }

    /**
     * Slope-adjusted yield estimate.
     */
    public double calculateYieldForSlope(double hybridScore,
                                          PlantProfile plant,
                                          double slopeDeg) {
        double density = calculateDensityForSlope(plant, slopeDeg);
        return density * plant.getYieldFactor() * (hybridScore / 100.0);
    }

    // ─── Spacing recommendation ───────────────────────────────────────────────

    /**
     * Returns the recommended plant-to-plant spacing in metres,
     * adjusted for slope.
     */
    public double recommendedPlantSpacing(PlantProfile plant, double slopeDeg) {
        double buffer = (slopeDeg > SLOPE_SPACING_THRESHOLD_DEG)
                ? (slopeDeg - SLOPE_SPACING_THRESHOLD_DEG) * SLOPE_SPACING_BUFFER_PER_DEG
                : 0.0;
        return plant.getPlantSpacing() * (1.0 + buffer);
    }

    /**
     * Returns the recommended row-to-row spacing in metres,
     * adjusted for slope.
     */
    public double recommendedRowSpacing(PlantProfile plant, double slopeDeg) {
        double buffer = (slopeDeg > SLOPE_SPACING_THRESHOLD_DEG)
                ? (slopeDeg - SLOPE_SPACING_THRESHOLD_DEG) * SLOPE_SPACING_BUFFER_PER_DEG
                : 0.0;
        return plant.getRowSpacing() * (1.0 + buffer);
    }
}
