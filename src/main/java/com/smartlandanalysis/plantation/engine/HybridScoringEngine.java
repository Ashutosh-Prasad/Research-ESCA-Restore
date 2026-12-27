package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.plantation.model.WeightVector;
import com.smartlandanalysis.plantation.service.MLService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * HybridScoringEngine — scores segment–species suitability using the
 * calibrated ESCA-GPBoost survival endpoint (`scoreWithEscaSurvival`) with
 * hard physical surface and hazard vetoes.
 *
 * A deterministic rule-based blend (`computeHybridScore`, RULE_WEIGHT = 0.60)
 * is retained solely as a fail-closed compatibility fallback when live ML
 * survival inference is explicitly disabled in configuration.
 *
 * Confidence-aware penalty:
 *   Fallback blended scores are scaled by dataConfidence (0–1) so segments
 *   with incomplete or missing EO inputs are ranked conservatively.
 */
@Component
public class HybridScoringEngine {

    private static final Logger log = LoggerFactory.getLogger(HybridScoringEngine.class);

    /**
     * Weight given to the rule-based score vs the ML score in the compatibility fallback path.
     * Range: 0.0 (pure ML) → 1.0 (pure rules).
     * Default: 0.60 (retained solely when ESCA-Restore calibrated survival scoring is disabled).
     */
    private static final double RULE_WEIGHT = 0.60;
    private static final double ML_WEIGHT   = 1.0 - RULE_WEIGHT;

    private final SuitabilityScoringEngine ruleEngine;
    private final MLService                mlService;

    public HybridScoringEngine(SuitabilityScoringEngine ruleEngine,
                                MLService mlService) {
        this.ruleEngine = ruleEngine;
        this.mlService  = mlService;
    }

    /**
     * Compute the hybrid suitability score for a single segment–plant pair.
     *
     * @param segment   LandSegment entity with environmental attributes
     * @param vector    pre-built FeatureVector for the segment
     * @param weights   adaptive weight vector from AdaptiveWeightEngine
     * @param plant     target PlantProfile
     * @param confidence data confidence factor (0–1) from GeoDataService
     * @return normalised hybrid score on 0–100 scale
     */
    public double computeHybridScore(LandSegment segment,
                                     FeatureVector vector,
                                     WeightVector weights,
                                     PlantProfile plant,
                                     double confidence) {

        // ── Rule-based score (0–100) ────────────────────────────────────────
        double ruleScore = ruleEngine.calculateScore(segment, vector, weights, plant);

        // ── ML score (0–100) ────────────────────────────────────────────────
        double mlScore = predictMlScore(vector);

        // ── Weighted blend ──────────────────────────────────────────────────
        double blended = (RULE_WEIGHT * ruleScore) + (ML_WEIGHT * mlScore);

        // ── Confidence penalty ──────────────────────────────────────────────
        double finalScore = computeHybridScore(ruleScore, mlScore, confidence);
        finalScore = applyConservativePenalties(segment, finalScore);

        // Clamp to [0, 100]
        finalScore = Math.max(0.0, Math.min(100.0, finalScore));

        log.debug("Segment={} Plant={} ruleScore={} mlScore={} blended={} confidence={} final={}",
                  segment.getId(), plant.getName(),
                  String.format("%.2f", ruleScore),
                  String.format("%.2f", mlScore),
                  String.format("%.2f", blended),
                  String.format("%.2f", confidence),
                  String.format("%.2f", finalScore));

        return finalScore;
    }

    /**
     * Overload without confidence (defaults to 1.0 — full confidence).
     * Used when per-segment data confidence is not supplied by the caller.
     */
    public double computeHybridScore(LandSegment segment,
                                     FeatureVector vector,
                                     WeightVector weights,
                                     PlantProfile plant) {
        return computeHybridScore(segment, vector, weights, plant, 1.0);
    }

    // ─── ML integration ──────────────────────────────────────────────────────

    /**
     * Computes the hybrid score from component scores.
     * This avoids re-calling the ML service when a caller also needs component values.
     */
    public double computeHybridScore(double ruleScore, double mlScore, double confidence) {
        double blended = (RULE_WEIGHT * ruleScore) + (ML_WEIGHT * mlScore);
        double finalScore = blended * confidence;
        return Math.max(0.0, Math.min(100.0, finalScore));
    }

    public double computeHybridScore(LandSegment segment, double ruleScore, double mlScore, double confidence) {
        double finalScore = computeHybridScore(ruleScore, mlScore, confidence);
        finalScore = applyConservativePenalties(segment, finalScore);
        return Math.max(0.0, Math.min(100.0, finalScore));
    }

    /**
     * Scores a segment-plant pair directly using the calibrated ESCA-GPBoost
     * survival prediction while enforcing physical non-plantable and hazard vetoes
     * without heuristic post-hoc scalar penalty multipliers.
     */
    public double scoreWithEscaSurvival(LandSegment segment,
                                        MLService.EscaSurvivalPrediction prediction) {
        if (prediction == null
                || !prediction.treegoerMatched()
                || !"RECOMMEND".equals(prediction.threeWayDecision())
                || hasHardNonPlantableVeto(segment)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(100.0, prediction.survivalScore100()));
    }

    private boolean hasHardNonPlantableVeto(LandSegment segment) {
        if (segment == null) {
            return false;
        }
        if (segment.getPlantableAreaFraction() <= 0.0) {
            return true;
        }
        String surfaceType = segment.getSurfaceType();
        if (surfaceType != null) {
            String normalized = surfaceType.trim().toUpperCase(Locale.ROOT);
            if (normalized.contains("CONCRETE")
                    || normalized.contains("WATER")
                    || normalized.contains("ASPHALT")
                    || normalized.contains("TARMAC")
                    || normalized.contains("PAVEMENT")
                    || normalized.contains("ROOF")
                    || normalized.contains("ROAD")
                    || normalized.contains("BUILDING")
                    || normalized.contains("RAIL")
                    || normalized.contains("INDUSTRIAL")
                    || normalized.contains("URBAN")) {
                return true;
            }
        }
        String nonPlantableReason = segment.getNonPlantableReason();
        if (nonPlantableReason != null) {
            String normalizedReason = nonPlantableReason.toLowerCase(Locale.ROOT);
            if (normalizedReason.contains("concrete")
                    || normalizedReason.contains("water")
                    || normalizedReason.contains("road")
                    || normalizedReason.contains("building")
                    || normalizedReason.contains("urban")
                    || normalizedReason.contains("flood")) {
                return true;
            }
        }
        return segment.isTerrainHazard()
                || Boolean.TRUE.equals(segment.getExternalFloodProne())
                || Boolean.TRUE.equals(segment.getExternalLandslideProne());
    }

    private double applyConservativePenalties(LandSegment segment, double score) {
        if (segment == null) {
            return score;
        }
        if (hasHardNonPlantableVeto(segment)) {
            return 0.0;
        }
        if (segment.getPlantableAreaFraction() <= 0.15) {
            score *= 0.20;
        }
        if (segment.getSlope() > 15.0) {
            score *= 0.75;
        }
        if (segment.getSlope() > 22.0) {
            score *= 0.60;
        }
        if (segment.getDataConfidence() < 0.50) {
            score *= 0.70;
        }
        return score;
    }

    /**
     * Calls the ML microservice and falls back to a safe default if unavailable.
     * Retained solely for the deprecated compatibility fallback path; never called
     * by {@link #scoreWithEscaSurvival}.
     */
    @Deprecated
    public double predictMlScore(FeatureVector vector) {
        return fetchMlScore(vector);
    }

    private double fetchMlScore(FeatureVector vector) {
        try {
            return mlService.predictSuitability(vector);
        } catch (Exception e) {
            // Graceful degradation: if ML service is down, fall back to
            // rule-only scoring by returning the midpoint (50).
            log.warn("ML service unavailable. Using fallback score 50.0. Reason: {}", e.getMessage());
            return 50.0;
        }
    }

    // ─── Accessors for external tuning ───────────────────────────────────────

    public double getRuleWeight()               { return RULE_WEIGHT; }
    public double getMlWeight()                 { return ML_WEIGHT; }
    public SuitabilityScoringEngine getRuleEngine() { return ruleEngine; }
    public MLService getMlService()             { return mlService; }
}
