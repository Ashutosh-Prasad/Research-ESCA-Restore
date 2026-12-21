package com.smartlandanalysis.geo.reliability;

import com.smartlandanalysis.entity.LandSegment;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Computes a reproducible evidence-quality score from persisted source facts. */
public final class ReliabilityCalculator {

    private ReliabilityCalculator() {}

    public static ReliabilityAssessment assess(LandSegment segment) {
        List<String> factors = new ArrayList<>();
        String origin = segment.getDataOrigin() == null ? "UNKNOWN" : segment.getDataOrigin().trim().toUpperCase();
        if (!"REAL".equals(origin)) {
            factors.add("No complete live surface observation was available (origin: " + origin + ").");
            return new ReliabilityAssessment(0, "Unverified", factors);
        }

        int evidence = 0;
        evidence += 20;
        factors.add("Primary live climate and terrain inputs were available (+20).");

        if (segment.getSurfaceType() != null && !"UNKNOWN".equalsIgnoreCase(segment.getSurfaceType())) {
            evidence += 30;
            factors.add("Live OSM surface evidence classified the segment (+30).");
        } else {
            factors.add("No usable surface classification was available (+0).");
        }

        if (isSurfaceAgreementUncertain(segment)) {
            evidence = Math.max(0, evidence - 10);
            factors.add("Surface agreement was unavailable or uncertain, reducing evidence confidence (-10).");
        } else {
            String agreementValue = agreementValue(segment, "surfaceAgreement");
            factors.add("Surface agreement state was available and consistent (" + agreementValue + ").");
        }

        boolean nasaAvailable = segment.getNasaRainfallMm() != null && segment.getNasaTemperatureC() != null;
        if (nasaAvailable && !segment.isCrossValidationFlag()) {
            evidence += 25;
            factors.add("Open-Meteo and NASA POWER climate values agreed within thresholds (+25).");
        } else if (nasaAvailable) {
            evidence += 8;
            factors.add("Open-Meteo and NASA POWER climate values disagreed; limited credit retained (+8).");
        } else {
            factors.add("Independent NASA POWER climate comparison was unavailable (+0).");
        }

        evidence += 15;
        factors.add("Elevation and local slope evidence were available (+15).");

        if (segment.getExternalFloodProne() != null || segment.getExternalLandslideProne() != null) {
            evidence += 10;
            factors.add("An external hazard service returned a result (+10).");
        } else {
            factors.add("No external hazard-service result was available (+0).");
        }

        if (isHazardAgreementUncertain(segment)) {
            evidence = Math.max(0, evidence - 8);
            factors.add("Hazard agreement was heuristic-only, reducing evidence confidence (-8).");
        } else {
            String agreementValue = agreementValue(segment, "hazardAgreement");
            factors.add("Hazard agreement state was supported by an external signal (" + agreementValue + ").");
        }

        double confidence = Math.max(0.0, Math.min(1.0, segment.getDataConfidence()));
        int score = (int) Math.round(evidence * confidence);
        factors.add("Evidence total is adjusted by the stored data-confidence factor of "
                + Math.round(confidence * 100) + "%.");
        return new ReliabilityAssessment(score, level(score), factors);
    }

    private static boolean isSurfaceAgreementUncertain(LandSegment segment) {
        String provenance = segment.getProvenanceMetadataJson();
        if (provenance == null || provenance.isBlank()) return true;
        try {
            Map<String, Object> metadata = new ObjectMapper().readValue(provenance, new TypeReference<Map<String, Object>>() {});
            Object value = metadata.get("surfaceAgreement");
            return value == null || "unavailable".equalsIgnoreCase(String.valueOf(value));
        } catch (Exception e) {
            return true;
        }
    }

    private static boolean isHazardAgreementUncertain(LandSegment segment) {
        String provenance = segment.getProvenanceMetadataJson();
        if (provenance == null || provenance.isBlank()) return true;
        try {
            Map<String, Object> metadata = new ObjectMapper().readValue(provenance, new TypeReference<Map<String, Object>>() {});
            Object value = metadata.get("hazardAgreement");
            return value == null || "heuristic-only".equalsIgnoreCase(String.valueOf(value));
        } catch (Exception e) {
            return true;
        }
    }

    private static String agreementValue(LandSegment segment, String key) {
        String provenance = segment.getProvenanceMetadataJson();
        if (provenance == null || provenance.isBlank()) return "unavailable";
        try {
            Map<String, Object> metadata = new ObjectMapper().readValue(provenance, new TypeReference<Map<String, Object>>() {});
            Object value = metadata.get(key);
            return value == null ? "unavailable" : String.valueOf(value);
        } catch (Exception e) {
            return "unavailable";
        }
    }

    private static String level(int score) {
        if (score >= 80) return "High evidence";
        if (score >= 55) return "Moderate evidence";
        if (score > 0) return "Limited evidence";
        return "Unverified";
    }
}
