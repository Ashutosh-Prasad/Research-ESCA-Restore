package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * ExplainabilityEngine — generates structured, human-readable explanations
 * for suitability recommendations.
 *
 * Patent relevance:
 *   The explainability layer is a core differentiator of this system.
 *   Rather than exposing raw scores, the system communicates WHY a plant
 *   was recommended or rejected in natural language terms understandable
 *   by non-technical users (farmers, NGO workers, students).
 *
 *   Two explanation modes:
 *   ─ Per-segment: explains a single segment's conditions vs plant needs
 *   ─ Aggregated:  summarises across all segments of a land plot
 *
 *   The AI chatbot integration (limited, to preserve novelty/patentability)
 *   is built on top of this structured explanation output — the chatbot
 *   enriches the text, it does not produce the reasoning.
 */
@Component
public class ExplainabilityEngine {

    // ─── Per-segment explanation ──────────────────────────────────────────────

    /**
     * Generates a list of explanation sentences for a single segment.
     * Each sentence addresses one environmental dimension.
     */
    public List<String> generateSegmentExplanation(LandSegment segment,
                                                    FeatureVector vector,
                                                    PlantProfile plant,
                                                    double hybridScore,
                                                    boolean feasible) {
        List<String> reasons = new ArrayList<>();

        if (isHardNonPlantable(segment)) {
            String detail = segment.getNonPlantableReason() != null
                    ? ": " + segment.getNonPlantableReason()
                    : "";
            reasons.add(String.format(
                    "Surface check: %s is treated as non-plantable%s. Plantable area is %.0f%%.",
                    segment.getSurfaceType(), detail, segment.getPlantableAreaFraction() * 100));
        } else if (segment.getPlantableAreaFraction() < 0.75) {
            reasons.add(String.format(
                    "Surface check: only %.0f%% of this segment is considered plantable, so yield and score are reduced.",
                    segment.getPlantableAreaFraction() * 100));
        }

        // ── Soil ─────────────────────────────────────────────────────────────
        reasons.add(explainSoil(segment.getSoilType(), plant.getSoilType()));

        // ── Temperature ──────────────────────────────────────────────────────
        reasons.add(explainRange("Temperature",
                vector.getTemperature(), plant.getMinTemperature(),
                plant.getMaxTemperature(), "°C"));

        // ── Rainfall ─────────────────────────────────────────────────────────
        reasons.add(explainRange("Rainfall",
                vector.getRainfall(), plant.getMinRainfall(),
                plant.getMaxRainfall(), "mm/yr"));

        // ── Slope ─────────────────────────────────────────────────────────────
        reasons.add(explainSlope(vector.getSlope(), plant.getMaxSlope()));

        // ── Vegetation index ─────────────────────────────────────────────────
        reasons.add(explainVegetation(vector.getVegetationIndex()));

        // ── Terrain hazard ───────────────────────────────────────────────────
        if (segment.isTerrainHazard()) {
            reasons.add("⚠ Terrain hazard (flood or landslide risk) detected for this segment.");
        }

        // ── Data confidence ──────────────────────────────────────────────────
        if (segment.getDataConfidence() < 0.75) {
            reasons.add(String.format(
                "ℹ Data confidence is %.0f%% — some values were estimated due to " +
                "limited geo-data coverage; treat this segment's score with caution.",
                segment.getDataConfidence() * 100));
        }

        // ── Overall verdict ──────────────────────────────────────────────────
        reasons.add(String.format(
            "Overall hybrid suitability score: %.1f/100 — %s",
            hybridScore,
            hybridScore >= 75 ? "Highly suitable ✓" :
            hybridScore >= 55 ? "Moderately suitable" :
            hybridScore >= 40 ? "Marginally suitable" : "Not recommended ✗"));

        return reasons;
    }

    // ─── Aggregated explanation (across all segments of a plot) ──────────────

    /**
     * Aggregates per-segment conditions into a plot-level explanation.
     * Used in the global ranking and explainable plan endpoints.
     */
    public List<String> generateAggregatedExplanation(List<LandSegment> segments,
                                                       List<FeatureVector> vectors,
                                                       PlantProfile plant) {
        int n = segments.size();
        if (n == 0) return List.of("No segments available for analysis.");

        int goodSoil = 0, goodTemp = 0, goodRain = 0, goodSlope = 0, goodVeg = 0, hazards = 0;
        int hardBlocked = 0, limitedPlantable = 0;

        for (int i = 0; i < n; i++) {
            LandSegment s = segments.get(i);
            FeatureVector v = vectors.get(i);

            double soilSim = SimilarityUtils.soilSimilarity(s.getSoilType(), plant.getSoilType());
            if (soilSim >= 0.65) goodSoil++;

            if (v.getTemperature() >= plant.getMinTemperature() &&
                v.getTemperature() <= plant.getMaxTemperature()) goodTemp++;

            if (v.getRainfall() >= plant.getMinRainfall() &&
                v.getRainfall() <= plant.getMaxRainfall()) goodRain++;

            if (v.getSlope() <= plant.getMaxSlope()) goodSlope++;

            if (v.getVegetationIndex() >= 0.5) goodVeg++;

            if (s.isTerrainHazard()) hazards++;
            if (isHardNonPlantable(s)) hardBlocked++;
            else if (s.getPlantableAreaFraction() < 0.75) limitedPlantable++;
        }

        List<String> reasons = new ArrayList<>();
        reasons.add(formatAggregate("Soil compatibility",   goodSoil,  n));
        reasons.add(formatAggregate("Temperature match",    goodTemp,  n));
        reasons.add(formatAggregate("Rainfall adequacy",    goodRain,  n));
        reasons.add(formatAggregate("Safe slope conditions", goodSlope, n));
        reasons.add(formatAggregate("Vegetation health",    goodVeg,   n));
        if (hardBlocked > 0 || limitedPlantable > 0) {
            reasons.add(String.format(
                "Surface screening: %d/%d segments are hard non-plantable and %d/%d are only partially plantable.",
                hardBlocked, n, limitedPlantable, n));
        }

        if (hazards > 0) {
            reasons.add(String.format(
                "⚠ %d of %d segments have terrain hazard flags (flood/landslide risk) " +
                "and should be avoided.", hazards, n));
        }

        return reasons;
    }

    // ─── Private helpers ──────────────────────────────────────────────────────

    private String explainSoil(String actual, String required) {
        double sim = SimilarityUtils.soilSimilarity(actual, required);
        if (sim >= 1.0) return String.format("Soil type '%s' is an exact match for %s. ✓", actual, required);
        if (sim >= 0.65) return String.format("Soil type '%s' is partially compatible with required '%s'.", actual, required);
        return String.format("Soil type '%s' is incompatible with required '%s'. ✗", actual, required);
    }

    private String explainRange(String label, double value,
                                double min, double max, String unit) {
        if (value >= min && value <= max)
            return String.format("%s %.1f%s is within the optimal range [%.0f–%.0f%s]. ✓",
                                 label, value, unit, min, max, unit);
        if (value < min)
            return String.format("%s %.1f%s is below the minimum required %.0f%s.",
                                 label, value, unit, min, unit);
        return String.format("%s %.1f%s exceeds the maximum tolerated %.0f%s.",
                             label, value, unit, max, unit);
    }

    private String explainSlope(double slope, double maxSlope) {
        if (slope <= maxSlope)
            return String.format("Slope %.1f° is within the safe planting limit of %.0f°. ✓",
                                 slope, maxSlope);
        return String.format("Slope %.1f° exceeds the safe planting limit of %.0f° — " +
                             "soil erosion and runoff risk is elevated.", slope, maxSlope);
    }

    private String explainVegetation(double ndvi) {
        if (ndvi >= 0.7) return String.format("Vegetation index %.2f indicates a healthy, active canopy. ✓", ndvi);
        if (ndvi >= 0.4) return String.format("Vegetation index %.2f indicates moderate ground cover.", ndvi);
        return String.format("Vegetation index %.2f is low — sparse or degraded vegetation present.", ndvi);
    }

    private String formatAggregate(String label, int count, int total) {
        double ratio = (double) count / total;
        String level = ratio >= 0.8 ? "highly favourable ✓"
                     : ratio >= 0.5 ? "moderately suitable"
                     : "suboptimal ✗";
        return String.format("%s: %d/%d segments are %s (%.0f%%)",
                             label, count, total, level, ratio * 100);
    }

    private boolean isHardNonPlantable(LandSegment segment) {
        String surfaceType = segment.getSurfaceType();
        if (surfaceType != null) {
            String value = surfaceType.trim().toUpperCase();
            if (value.contains("CONCRETE") || value.contains("WATER")
                    || value.contains("ASPHALT") || value.contains("TARMAC")
                    || value.contains("PAVEMENT") || value.contains("ROAD")
                    || value.contains("BUILDING") || value.contains("RAIL")
                    || value.contains("INDUSTRIAL") || value.contains("URBAN")) {
                return true;
            }
        }

        String reason = segment.getNonPlantableReason();
        if (reason == null) return false;
        String value = reason.toLowerCase();
        return value.contains("concrete") || value.contains("water")
                || value.contains("road") || value.contains("building")
                || value.contains("urban") || value.contains("flood");
    }
}
