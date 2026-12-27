package com.smartlandanalysis.geo.surface;

/**
 * Best-effort surface/plantability assessment derived from OSM tags (and optionally ML).
 *
 * surfaceType is intentionally coarse and stable for UX + feasibility messaging:
 *   PLANTABLE | WATER | ROAD | BUILDING | CONCRETE | URBAN | UNKNOWN
 */
public record SurfaceAssessment(
        String surfaceType,
        double imperviousScore,
        double plantableProbability,
        String nonPlantableReason
) {
    public static SurfaceAssessment unknown() {
        return new SurfaceAssessment("UNKNOWN", 0.0, 0.75, null);
    }
}
