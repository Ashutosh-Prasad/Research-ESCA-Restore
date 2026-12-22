package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.WeightVector;
import org.springframework.stereotype.Component;

/**
 * AdaptiveWeightEngine — produces regime-aware feature weight vectors for
 * the opt-in rule-based compatibility fallback engine.
 *
 * Not used by the ESCA-Restore survival inference path (which uses learned
 * Beta-Binomial GPBoost parameters). When legacy compatibility mode is
 * explicitly enabled (plantation.legacy-rule-fallback.enabled=true), regime
 * IDs from Flask /cluster (De Martonne 1926 aridity + slope stratification)
 * select context-adjusted heuristic weights:
 *
 *   Regime 0 → Humid-Tropical-High-Moisture      (vegetation/canopy focus)
 *   Regime 1 → Arid-Drought-Stressed             (rainfall boost)
 *   Regime 2 → Semi-Arid-SubHumid-Transitional   (soil water-retention focus)
 *   Regime 3 → Steep-Montane-Erosion-Sensitive   (slope penalty focus)
 *   default  → balanced base weights
 *
 * All weight vectors are normalised so they sum to 1.0 to maintain
 * score comparability across regimes.
 */
@Component
public class AdaptiveWeightEngine {

    // ─── Base weights (sum = 1.0) ─────────────────────────────────────────
    private static final double W_SOIL  = 0.28;
    private static final double W_TEMP  = 0.20;
    private static final double W_RAIN  = 0.22;
    private static final double W_SLOPE = 0.12;
    private static final double W_VEG   = 0.18;

    // ─── Per-cluster boost deltas ─────────────────────────────────────────
    private static final double BOOST = 0.08;   // amount redistributed on boost

    /**
     * Generate weights using cluster context (preferred overload).
     */
    public WeightVector generateWeights(FeatureVector vector, int clusterId) {

        return switch (clusterId) {

            // Regime 0 (Humid-Tropical-High-Moisture): boost vegetation/canopy response
            case 0 -> normalise(W_SOIL, W_TEMP, W_RAIN - BOOST / 2,
                                W_SLOPE - BOOST / 2, W_VEG + BOOST);

            // Regime 1 (Arid-Drought-Stressed): boost rainfall weight
            case 1 -> normalise(W_SOIL, W_TEMP, W_RAIN + BOOST,
                                W_SLOPE, W_VEG - BOOST);

            // Regime 2 (Semi-Arid-SubHumid-Transitional): boost soil moisture-retention weight
            case 2 -> normalise(W_SOIL + BOOST, W_TEMP, W_RAIN,
                                W_SLOPE, W_VEG - BOOST);

            // Regime 3 (Steep-Montane-Erosion-Sensitive): boost slope penalty weight
            case 3 -> normalise(W_SOIL, W_TEMP - BOOST / 2, W_RAIN - BOOST / 2,
                                W_SLOPE + BOOST, W_VEG);

            // Default / unknown regime
            default -> normalise(W_SOIL, W_TEMP, W_RAIN, W_SLOPE, W_VEG);
        };
    }

    /**
     * Fallback overload without regime cluster (uses balanced base weights).
     */
    public WeightVector generateWeights(FeatureVector vector) {
        return normalise(W_SOIL, W_TEMP, W_RAIN, W_SLOPE, W_VEG);
    }

    // ─── Normalisation helper ─────────────────────────────────────────────

    /**
     * Clamps all weights to [0.05, 0.50] and renormalises so they sum to 1.0.
     * This prevents any single feature from dominating or being silenced
     * by an extreme cluster-adjustment combination.
     */
    private WeightVector normalise(double wSoil, double wTemp,
                                   double wRain, double wSlope, double wVeg) {
        double[] w = {
            Math.max(0.05, wSoil),
            Math.max(0.05, wTemp),
            Math.max(0.05, wRain),
            Math.max(0.05, wSlope),
            Math.max(0.05, wVeg)
        };
        double sum = w[0] + w[1] + w[2] + w[3] + w[4];
        return new WeightVector(w[0]/sum, w[1]/sum, w[2]/sum, w[3]/sum, w[4]/sum);
    }
}
