package com.smartlandanalysis.geo.surface;

import java.util.Locale;

/**
 * Rule-based surface classifier used as a safe fallback when ML is unavailable.
 *
 * The goal is to differentiate plantable land vs impervious/non-plantable surfaces
 * (buildings, roads/highways, water bodies, dense urban fabric).
 */
public final class SurfaceClassifier {

    private SurfaceClassifier() {}

    public record SurfaceFeatures(
            boolean waterNearby,
            boolean majorRoadNearby,
            boolean buildingNearby,
            boolean pavedSurfaceNearby,
            boolean industrialNearby,
            boolean residentialNearby
    ) {}

    public static SurfaceAssessment assess(
            String landUseType,
            double ndviProxy,
            SurfaceFeatures f) {

        String lu = landUseType == null ? "UNKNOWN" : landUseType.trim().toUpperCase(Locale.ROOT);

        // Priority: hard non-plantable first
        if (f.waterNearby || "WATER".equals(lu)) {
            return new SurfaceAssessment("WATER", 0.10, 0.02, "water body / wetland / waterway nearby");
        }
        if (f.majorRoadNearby) {
            return new SurfaceAssessment("ROAD", 0.90, 0.05, "road/highway corridor nearby");
        }
        if (f.buildingNearby) {
            return new SurfaceAssessment("BUILDING", 0.95, 0.03, "buildings detected nearby");
        }
        if (f.pavedSurfaceNearby) {
            return new SurfaceAssessment("CONCRETE", 0.92, 0.04, "concrete/asphalt paved surface detected nearby");
        }
        if (f.industrialNearby) {
            return new SurfaceAssessment("URBAN", 0.85, 0.08, "industrial/commercial landuse nearby");
        }
        if (f.residentialNearby || "URBAN".equals(lu)) {
            // NDVI can be misleading in cities (parks), keep it non-plantable but with a bit more probability.
            return new SurfaceAssessment("URBAN", 0.75, 0.15, "residential/urban landuse nearby");
        }

        // Plantable candidates: use NDVI as a soft signal
        double impervious = ndviProxy < 0.10 ? 0.70 : ndviProxy < 0.20 ? 0.45 : 0.15;
        double plantableProb = clamp01(0.35 + (ndviProxy * 0.75) - (impervious * 0.30));
        return new SurfaceAssessment("PLANTABLE", impervious, plantableProb, null);
    }

    private static double clamp01(double v) {
        if (v < 0.0) return 0.0;
        if (v > 1.0) return 1.0;
        return v;
    }
}
