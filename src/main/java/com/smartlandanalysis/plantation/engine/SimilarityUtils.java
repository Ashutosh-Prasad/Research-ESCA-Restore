package com.smartlandanalysis.plantation.engine;

/**
 * Stateless utility methods for computing per-feature similarity scores.
 * All methods return values on [0, 1].
 *
 * Used by SuitabilityScoringEngine to produce the rule-based component
 * of the HybridScoringEngine pipeline.
 */
public final class SimilarityUtils {

    private SimilarityUtils() {}

    /**
     * Linear range similarity.
     * Returns 1.0 when value is within [min, max].
     * Decays linearly to 0 as the value moves outside the range.
     * The decay gradient is normalised by the range width so that
     * narrow-tolerance plants penalise out-of-range values more steeply.
     */
    public static double rangeSimilarity(double value, double min, double max) {
        if (max <= min) return 0.5;
        if (value >= min && value <= max) return 1.0;
        double rangeWidth = max - min;
        double distance = (value < min) ? (min - value) : (value - max);
        return Math.max(0.0, 1.0 - (distance / rangeWidth));
    }

    /**
     * Slope similarity: 1.0 for slope <= maxSlope, decays to 0 beyond.
     * Uses a steeper decay than rangeSimilarity because slope risk is
     * non-linear and should drop faster once the safe limit is crossed.
     */
    public static double slopeSimilarity(double slope, double maxSlope) {
        if (maxSlope <= 0) return slope <= 0 ? 1.0 : 0.0;
        if (slope <= maxSlope) return 1.0;

        double remainingHeadroom = 1.0 - ((slope - maxSlope) / maxSlope);
        return Math.pow(Math.max(0.0, remainingHeadroom), 1.5);
    }

    /**
     * NDVI vegetation similarity: higher index -> higher score.
     * Clamps to [0, 1]. A value above 0.6 is considered excellent.
     */
    public static double vegetationSimilarity(double ndvi) {
        return Math.min(1.0, Math.max(0.0, ndvi));
    }

    /**
     * Soil type compatibility.
     * Exact match: 1.0
     * Adjacent textures (clay<->loamy, sandy<->loamy): partial credit
     * Incompatible (clay<->sandy): minimal credit
     */
    public static double soilSimilarity(String actual, String required) {
        if (actual == null || required == null) return 0.2;
        String a = actual.toLowerCase().trim();
        String r = required.toLowerCase().trim();
        if (a.equals(r)) return 1.0;
        boolean adjacent =
            (a.equals("clay") && r.equals("loamy")) ||
            (a.equals("loamy") && r.equals("clay")) ||
            (a.equals("sandy") && r.equals("loamy")) ||
            (a.equals("loamy") && r.equals("sandy"));
        return adjacent ? 0.65 : 0.25;
    }
}
