package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * EconomicFeasibilityEngine — identifies land segments that are NOT worth
 * planting on, and explains why.
 *
 * Decision model (patent-relevant):
 * ─────────────────────────────────────────────────────────────────────────────
 * A segment is declared economically INFEASIBLE when ANY of these hold:
 *
 *   1. SCORE THRESHOLD  : hybridScore < SCORE_CUTOFF (default 45/100)
 *      → The segment's overall suitability is too low to expect viable growth.
 *
 *   2. YIELD FLOOR      : expectedYield < YIELD_FLOOR_PLANTS_PER_HA
 *      → Even at full density, not enough plants would survive to justify cost.
 *
 *   3. TERRAIN HAZARD   : terrainHazard == true (flood / landslide risk)
 *      → Physical risk makes plantation unsafe regardless of suitability score.
 *
 *   4. EXTREME SLOPE    : slope > SLOPE_HARD_LIMIT_DEGREES
 *      → Mechanised planting is impossible; manual effort cost is prohibitive.
 *
 *   5. CONFIDENCE FLOOR : dataConfidence < CONFIDENCE_FLOOR
 *      → Too much geo-data was imputed; recommendation would be unreliable.
 *
 * The engine also computes a FEASIBILITY_REASON string for each infeasible
 * segment — used directly in the explainability output and frontend display.
 * ─────────────────────────────────────────────────────────────────────────────
 */
@Component
public class EconomicFeasibilityEngine {

    // ─── Thresholds (configurable via @Value in production) ─────────────────

    /** Minimum hybrid score for a segment to be considered feasible. */
    public static final double SCORE_CUTOFF = 45.0;

    /** Minimum expected plants-per-hectare yield for economic viability. */
    public static final double YIELD_FLOOR_PLANTS_PER_HA = 20.0;

    /** Slope above which mechanised planting is infeasible (degrees). */
    public static final double SLOPE_HARD_LIMIT_DEGREES = 22.0;

    /** Minimum data confidence required to trust a recommendation. */
    public static final double CONFIDENCE_FLOOR = 0.50;

    /**
     * Optional extra feasibility gate (disabled by default to avoid deviating from the 5-condition SRS).
     * When enabled, segments tagged as URBAN/WATER are treated as infeasible regardless of score.
     */
    @Value("${feasibility.land-use-check.enabled:false}")
    private boolean landUseCheckEnabled;

    /**
     * Optional surface-type gate (disabled by default).
     * When enabled, segments classified as non-plantable surfaces (BUILDING/ROAD/WATER/CONCRETE/ASPHALT/URBAN)
     * are treated as infeasible regardless of score.
     */
    @Value("${feasibility.surface-check.enabled:false}")
    private boolean surfaceCheckEnabled;

    // ─── Public API ──────────────────────────────────────────────────────────

    public record FeasibilityResult(
            Long   segmentId,
            boolean feasible,
            double  hybridScore,
            double  expectedYield,
            double  dataConfidence,
            String  reason          // non-null when infeasible
    ) {}

    /**
     * Evaluate a single segment.
     *
     * @param segment         the LandSegment entity
     * @param hybridScore     score from HybridScoringEngine (0–100)
     * @param plant           target plant profile
     * @param density         plants per hectare (from OptimizationEngine)
     * @param dataConfidence  data quality factor (0–1)
     * @param terrainHazard   whether a terrain hazard was flagged by GeoDataService
     * @return FeasibilityResult
     */
    public FeasibilityResult evaluate(LandSegment segment,
                                      double hybridScore,
                                      PlantProfile plant,
                                      double density,
                                      double dataConfidence,
                                      boolean terrainHazard) {

        double expectedYield = density * plant.getYieldFactor() * (hybridScore / 100.0);

        List<String> issues = new ArrayList<>();

        if (hybridScore < SCORE_CUTOFF)
            issues.add(String.format("suitability score %.1f < threshold %.1f",
                                     hybridScore, SCORE_CUTOFF));

        if (expectedYield < YIELD_FLOOR_PLANTS_PER_HA)
            issues.add(String.format("expected yield %.1f plants/ha below economic floor %.1f",
                                     expectedYield, YIELD_FLOOR_PLANTS_PER_HA));

        if (isHardNonPlantable(segment)) {
            issues.add("surface classified as non-plantable");
        }
        if (segment.getPlantableAreaFraction() <= 0.05) {
            issues.add("plantable area fraction is too low for reliable planting");
        }

        if (terrainHazard)
            issues.add("terrain hazard detected (flood / landslide risk)");

        if (segment.getSlope() > SLOPE_HARD_LIMIT_DEGREES)
            issues.add(String.format("slope %.1f° exceeds safe planting limit %.1f°",
                                     segment.getSlope(), SLOPE_HARD_LIMIT_DEGREES));

        if (dataConfidence < CONFIDENCE_FLOOR)
            issues.add(String.format("data confidence %.0f%% is too low for a reliable recommendation",
                                     dataConfidence * 100));

        if (landUseCheckEnabled) {
            String landUse = segment.getLandUseType();
            if (landUse != null) {
                String v = landUse.trim().toUpperCase();
                if (v.equals("URBAN") || v.equals("WATER")) {
                    issues.add("land use indicates non-plantable surface (" + v + ")");
                }
            }
        }

        if (surfaceCheckEnabled) {
            String surface = segment.getSurfaceType();
            if (surface != null) {
                String v = surface.trim().toUpperCase();
                if (v.equals("BUILDING") || v.equals("ROAD") || v.equals("WATER") ||
                    v.equals("CONCRETE") || v.equals("ASPHALT") || v.equals("URBAN")) {
                    String detail = segment.getNonPlantableReason();
                    issues.add("surface classified as non-plantable (" + v + ")" + (detail != null ? (": " + detail) : ""));
                }
            }
        }

        boolean feasible = issues.isEmpty();
        String reason    = feasible ? null : "Infeasible — " + String.join("; ", issues);

        return new FeasibilityResult(
                segment.getId(), feasible, hybridScore,
                expectedYield, dataConfidence, reason
        );
    }

    private boolean isHardNonPlantable(LandSegment segment) {
        String surfaceType = segment.getSurfaceType();
        if (surfaceType != null) {
            String normalized = surfaceType.trim().toUpperCase(Locale.ROOT);
            if (normalized.contains("CONCRETE") || normalized.contains("WATER")
                    || normalized.contains("ASPHALT") || normalized.contains("TARMAC")
                    || normalized.contains("PAVEMENT") || normalized.contains("ROAD")
                    || normalized.contains("BUILDING") || normalized.contains("RAIL")
                    || normalized.contains("INDUSTRIAL") || normalized.contains("URBAN")) {
                return true;
            }
        }

        String reason = segment.getNonPlantableReason();
        if (reason != null) {
            String normalizedReason = reason.toLowerCase(Locale.ROOT);
            return normalizedReason.contains("concrete") || normalizedReason.contains("water")
                    || normalizedReason.contains("road") || normalizedReason.contains("building")
                    || normalizedReason.contains("urban") || normalizedReason.contains("flood");
        }
        return false;
    }

    /**
     * Convenience batch evaluation.
     */
    public List<FeasibilityResult> evaluateBatch(
            List<LandSegment> segments,
            List<Double> hybridScores,
            PlantProfile plant,
            List<Double> densities,
            List<Double> confidences,
            List<Boolean> hazardFlags) {

        List<FeasibilityResult> results = new ArrayList<>();
        for (int i = 0; i < segments.size(); i++) {
            results.add(evaluate(
                    segments.get(i),
                    hybridScores.get(i),
                    plant,
                    densities.get(i),
                    confidences.get(i),
                    hazardFlags.get(i)
            ));
        }
        return results;
    }

    /**
     * Returns only the infeasible segments from a batch result.
     */
    public List<FeasibilityResult> filterInfeasible(List<FeasibilityResult> results) {
        return results.stream().filter(r -> !r.feasible()).toList();
    }

    /**
     * Returns only the feasible segments from a batch result.
     */
    public List<FeasibilityResult> filterFeasible(List<FeasibilityResult> results) {
        return results.stream().filter(FeasibilityResult::feasible).toList();
    }
}
