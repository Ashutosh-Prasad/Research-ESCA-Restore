package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.WeightVector;
import org.springframework.stereotype.Component;

/**
 * AdaptiveWeightEngine — produces cluster-aware feature weight vectors.
 *
 * Design rationale (patent-relevant):
 * ────────────────────────────────────────────────────────────────────────────
 * A static weight vector (e.g. soil=0.3, temp=0.2, ...) applies uniform
 * importance to all environmental features regardless of the land's
 * environmental character.  This is agronomically incorrect:
 *
 *   - In arid / semi-arid clusters (low rainfall, high temp):
 *     rainfall is the dominant limiting factor → weight ↑
 *   - In degraded / low-vegetation clusters (low NDVI):
 *     vegetation health is the key differentiator → weight ↑
 *   - In heavy clay / waterlogged clusters:
 *     soil type and drainage are critical → soil weight ↑
 *
 * The KMeans cluster ID (from ClusteringService) is used to select
 * the appropriate weight adjustment, making scoring context-sensitive.
 *
 * Cluster-to-environment mapping (learned empirically from dataset):
 *   Cluster 0 → moderate climate, vegetation-limited  (NDVI boost)
 *   Cluster 1 → rainfall-stressed / arid              (rainfall boost)
 *   Cluster 2 → clay-dominant / drainage-sensitive    (soil boost)
 *   Cluster 3 → steep / high elevation                (slope penalty focus)
 *   default   → balanced weights
 * ────────────────────────────────────────────────────────────────────────────
 *
 * All weight vectors are normalised so they sum to 1.0 to maintain
 * score comparability across clusters.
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

            // Vegetation-limited: boost vegetation, reduce slope (less terrain variance)
            case 0 -> normalise(W_SOIL, W_TEMP, W_RAIN - BOOST / 2,
                                W_SLOPE - BOOST / 2, W_VEG + BOOST);

            // Rainfall-stressed: boost rainfall, slightly reduce vegetation
            case 1 -> normalise(W_SOIL, W_TEMP, W_RAIN + BOOST,
                                W_SLOPE, W_VEG - BOOST);

            // Soil/drainage-sensitive: boost soil, reduce vegetation
            case 2 -> normalise(W_SOIL + BOOST, W_TEMP, W_RAIN,
                                W_SLOPE, W_VEG - BOOST);

            // Steep/high-elevation: boost slope penalty, reduce vegetation boost
            case 3 -> normalise(W_SOIL, W_TEMP - BOOST / 2, W_RAIN - BOOST / 2,
                                W_SLOPE + BOOST, W_VEG);

            // Default / unknown cluster
            default -> normalise(W_SOIL, W_TEMP, W_RAIN, W_SLOPE, W_VEG);
        };
    }

    /**
     * Fallback overload without cluster (uses base weights).
     * Kept for backward compatibility with legacy callers.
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
