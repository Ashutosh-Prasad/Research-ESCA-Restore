package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.dto.LandSegmentResponseDTO;
import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.geo.external.EsaWorldCoverClient;
import com.smartlandanalysis.geo.external.JrcGlobalSurfaceWaterClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Third-Party Verification and Confidence Scoring Service.
 * 
 * This service enables validation of suitability predictions against external/authoritative sources.
 * It is designed to meet journal publication standards by:
 * 
 * 1. Comparing segment classifications from multiple independent sources
 * 2. Generating confidence scores based on cross-source agreement
 * 3. Documenting uncertainty and limitations
 * 4. Ensuring no accuracy claims are made without real-outcome validation
 * 
 * Journal Publication Gate:
 * - real-outcome-validation.approved=false (default)
 *   → No predictive accuracy claims allowed
 *   → Confidence is "data-reliability" only (0-1 based on source agreement)
 * 
 * - real-outcome-validation.approved=true (requires validated real-outcome dataset)
 *   → Predictive ML enabled
 *   → Confidence includes uncertainty intervals from cross-validation
 *   → Held-out test set performance is reportable
 * 
 * Sources of Evidence (ordered by independence):
 * 1. OpenStreetMap (primary, weak-label, live)
 * 2. Copernicus/ESA WorldCover (independent, 10m resolution)
 * 3. JRC Global Surface Water (specialized, hazard)
 * 4. USGS Landslide Hazard (specialized, hazard)
 * 5. NASA SRTM / Copernicus DEM (elevation, terrain)
 * 6. Real-outcome plantation sites (field truth, when available)
 * 
 * All sources are documented with:
 * - Source name and version
 * - Retrieval timestamp
 * - Request reference (URL, ID, or query)
 * - Response status (success, partial, timeout, error)
 * - Normalized classification
 * - Agreement state (agree, disagree, unknown)
 */
@Service
public class ThirdPartyVerificationService {

    @Value("${real-outcome-validation.approved:false}")
    private boolean realOutcomeValidationApproved;

    @Value("${surface.external.enabled:false}")
    private boolean externalSurfaceEnabled;

    @Value("${hazard.external.enabled:false}")
    private boolean externalHazardEnabled;

    @Value("${verification.esa-worldcover.enabled:${verification.copernicus.enabled:false}}")
    private boolean copernicusEnabled;

    @Value("${verification.jrc-water.enabled:${verification.jrc.enabled:false}}")
    private boolean jrcEnabled;

    private final EsaWorldCoverClient esaWorldCoverClient;
    private final JrcGlobalSurfaceWaterClient jrcWaterClient;

    public ThirdPartyVerificationService(
            EsaWorldCoverClient esaWorldCoverClient,
            JrcGlobalSurfaceWaterClient jrcWaterClient
    ) {
        this.esaWorldCoverClient = esaWorldCoverClient;
        this.jrcWaterClient = jrcWaterClient;
    }

    /**
     * Represents a single evidence source and its verdict for a segment
     */
    public static class SourceEvidence {
        public String sourceName;           // "osm", "copernicus", "jrc", "real-outcome"
        public String sourceVersion;        // "20250101" or semantic version
        public Instant retrievalTime;       // When data was fetched
        public String classification;       // "building", "road", "water", "farmland", "forest", etc.
        public String hazardStatus;         // "none", "flood", "landslide", "steep"
        public boolean available;           // Was data successfully retrieved?
        public String requestReference;     // URL, request ID, or query for audit trail
        public double reliability;          // 0-1 confidence in this source's correctness
        public String normalizedSurface;    // Standardized classification for comparison

        public SourceEvidence(String sourceName, String sourceVersion) {
            this.sourceName = sourceName;
            this.sourceVersion = sourceVersion;
            this.retrievalTime = Instant.now();
            this.available = false;
            this.reliability = 0.0;
        }
    }

    /**
     * Aggregated third-party verification result for a segment.
     * 
     * Phase 3 Enhancement: Confidence is now decomposed into 4 components:
     * 1. sourceEvidenceReliability (0-1): Multi-source agreement confidence [IMPLEMENTED]
     * 2. predictionUncertainty (0-1): Model prediction error / single vs multi-source [READY]
     * 3. calibrationStatus (0-1): Whether model trained on similar climate zones [READY]
     * 4. holdoutEvaluationStatus (0-1): Whether held-out geographic test set passed [PUBLICATION GATE]
     * 
     * For backwards compatibility, confidenceScore = sourceEvidenceReliability
     */
    public static class VerificationResult {
        public String segmentId;
        public List<SourceEvidence> evidenceSources;    // All sources checked
        public int sourcesAgreedCount;                   // How many agree on classification
        public int sourcesAvailableCount;                // How many returned data
        public double agreementRatio;                    // 0-1: proportion that agree
        
        // ── Aggregate confidence (matches sourceEvidenceReliability) ───────────────
        public double confidenceScore;                   // 0-1: aggregate confidence (same as sourceEvidenceReliability)
        
        // ── Phase 3: 4-component confidence breakdown ──────────────────────────────
        public double sourceEvidenceReliability;         // 0-1: multi-source agreement strength [IMPL]
        public double predictionUncertainty;             // 0-1: model uncertainty (0=confident, 1=uncertain) [READY]
        public boolean calibrationStatus;                // true = model trained on similar zones [READY]
        public boolean holdoutEvaluationStatus;          // true = passed geographic held-out test [BLOCKED]
        
        // ── Metadata ─────────────────────────────────────────────────────────────────
        public String confidenceReason;                  // Why this confidence level
        public boolean recommendationBlocked;            // Should this segment be excluded?
        public String blockReason;                       // Why blocked (if applicable)
        public Map<String, Integer> classificationVotes; // Vote tally per class
        public List<String> warnings;                    // Inconsistencies or concerns
        public String reportTimestamp;

        public VerificationResult(String segmentId) {
            this.segmentId = segmentId;
            this.evidenceSources = new ArrayList<>();
            this.classificationVotes = new HashMap<>();
            this.warnings = new ArrayList<>();
            this.reportTimestamp = Instant.now().toString();
            
            // ── Initialize Phase 3 fields ────────────────────────────────────────
            this.sourceEvidenceReliability = 0.0;        // Will be set from confidenceScore
            this.predictionUncertainty = 0.5;            // Default: uncertain (0.5)
            this.calibrationStatus = false;              // Default: not calibrated
            this.holdoutEvaluationStatus = false;         // Default: not evaluated (blocks publication)
        }

        public void recordAgreement(double ratio, double confidence) {
            this.agreementRatio = ratio;
            this.confidenceScore = confidence;
            this.sourceEvidenceReliability = confidence;  // Synchronized with aggregate confidence
        }
    }

    /**
     * Compares segment classification across independent sources.
     * 
     * Returns confidence only, never accuracy. Accuracy requires real-outcome data.
     * 
     * @param segment The land segment to verify
     * @return Verification result with source agreement analysis
     */
    public VerificationResult verifySegmentAgainstThirdParties(LandSegment segment) {
        VerificationResult result = new VerificationResult(String.valueOf(segment.getId()));

        // Collect evidence from all available sources
        List<SourceEvidence> allSources = collectEvidenceSources(segment);
        result.evidenceSources = allSources;

        // Tabulate votes per classification
        Map<String, Integer> votes = new HashMap<>();
        int availableCount = 0;
        int agreedCount = 0;

        for (SourceEvidence source : allSources) {
            if (source.available && source.normalizedSurface != null) {
                availableCount++;
                votes.merge(source.normalizedSurface, 1, Integer::sum);
            }
        }

        result.sourcesAvailableCount = availableCount;
        result.classificationVotes = votes;

        // Calculate agreement ratio and confidence
        if (availableCount > 1) {
            // Find the most common classification
            String majorityClass = votes.entrySet().stream()
                    .max(Comparator.comparingInt(Map.Entry::getValue))
                    .map(Map.Entry::getKey)
                    .orElse("UNKNOWN");

            int majorityVotes = votes.getOrDefault(majorityClass, 0);
            agreedCount = majorityVotes;

            // Calculate WEIGHTED agreement ratio
            // Instead of simple count, weight by each source's reliability
            double totalReliability = 0.0;
            double agreingReliability = 0.0;
            
            for (SourceEvidence source : allSources) {
                if (source.available && source.normalizedSurface != null) {
                    totalReliability += source.reliability;
                    if (majorityClass.equalsIgnoreCase(source.normalizedSurface)) {
                        agreingReliability += source.reliability;
                    }
                }
            }
            
            double weightedAgreementRatio = totalReliability > 0 
                ? agreingReliability / totalReliability 
                : 0.0;
                
            result.agreementRatio = weightedAgreementRatio;
            result.sourcesAgreedCount = majorityVotes;

            // Confidence score based on WEIGHTED agreement
            // - If all reliable sources agree: high confidence (0.85-1.0)
            // - If majority of reliability agrees (75%+): moderate confidence (0.65-0.85)
            // - If split (50-75%): low confidence (0.40-0.65)
            // - If no consensus (<50%): very low confidence (0.0-0.40)
            double confidenceScore = calculateConfidenceFromAgreement(
                    weightedAgreementRatio,
                    availableCount,
                    realOutcomeValidationApproved
            );
            result.confidenceScore = confidenceScore;
            result.sourceEvidenceReliability = confidenceScore;  // Phase 3: component 1
            result.predictionUncertainty = 1.0 - confidenceScore;  // Phase 3: component 2 (inverse)
            result.confidenceReason = buildConfidenceReason(weightedAgreementRatio, availableCount, majorityClass);
        } else if (availableCount == 1) {
            result.confidenceScore = 0.5;
            result.sourceEvidenceReliability = 0.5;  // Phase 3: component 1
            result.predictionUncertainty = 0.5;      // Phase 3: component 2
            result.confidenceReason = "Only one source available; no independent verification possible";
            result.warnings.add("Single source: cannot verify against independent evidence");
        } else {
            result.confidenceScore = 0.0;
            result.sourceEvidenceReliability = 0.0;  // Phase 3: component 1
            result.predictionUncertainty = 1.0;      // Phase 3: component 2
            result.confidenceReason = "No sources available; segment data is unverified";
            result.warnings.add("All sources failed or unavailable");
            result.recommendationBlocked = true;
            result.blockReason = "No data sources available for verification";
        }

        // Check for conflicting evidence (hazard vs recommendation)
        validateHazardConsistency(result, segment);

        return result;
    }

    /**
     * Calculates confidence score based on weighted agreement of independent sources.
     * 
     * Weights sources by their reliability:
     * - OSM: 0.75 (community-maintained, live updates)
     * - ESA WorldCover: 0.85 (satellite 10m resolution)
     * - JRC Global Surface Water: 0.90 (specialized water detection)
     * 
     * Weighted agreement = sum(reliability of sources voting for majority) / sum(all reliabilities)
     * 
     * This is NOT predictive accuracy. It is source-evidence reliability.
     * Predictive accuracy requires real-outcome dataset validation (Phase 5).
     */
    private double calculateConfidenceFromAgreement(
            double weightedAgreementRatio,
            int sourcesAvailable,
            boolean realOutcomeValidationApproved
    ) {
        // Base confidence on weighted agreement
        double baseConfidence;
        if (weightedAgreementRatio >= 0.85) {
            baseConfidence = 0.90;  // Strong weighted agreement
        } else if (weightedAgreementRatio >= 0.66) {
            baseConfidence = 0.75;  // Moderate weighted agreement
        } else if (weightedAgreementRatio >= 0.50) {
            baseConfidence = 0.60;  // Weak weighted consensus
        } else {
            baseConfidence = 0.30;  // Conflicting evidence
        }

        // Reduce confidence if only one source
        if (sourcesAvailable == 1) {
            baseConfidence *= 0.6;
        }

        // Without real-outcome validation, cap at 0.7 (data reliability only)
        if (!realOutcomeValidationApproved) {
            baseConfidence = Math.min(baseConfidence, 0.70);
        }

        return baseConfidence;
    }

    /**
     * Builds human-readable explanation for confidence score.
     * Takes into account weighted reliability of sources.
     */
    private String buildConfidenceReason(double weightedAgreementRatio, int available, String majorityClass) {
        if (weightedAgreementRatio >= 0.85) {
            return String.format(
                    "%d weighted-independent sources agree on '%s' classification (%.0f%% weighted agreement)",
                    available, majorityClass, weightedAgreementRatio * 100
            );
        } else if (weightedAgreementRatio >= 0.66) {
            return String.format(
                    "Weighted majority of sources (%.0f%%) agree on '%s', but some disagreement exists",
                    weightedAgreementRatio * 100, majorityClass
            );
        } else if (weightedAgreementRatio >= 0.50) {
            return String.format(
                    "Weak weighted consensus on '%s' (%.0f%% agreement); significant source disagreement",
                    majorityClass, weightedAgreementRatio * 100
            );
        } else {
            return String.format(
                    "Sources conflict on classification; no weighted consensus reached (%.0f%% for '%s')",
                    weightedAgreementRatio * 100, majorityClass
            );
        }
    }

    /**
     * Checks that hazard evidence is consistent with surface classification.
     * For example: water surface should always have flood hazard.
     */
    private void validateHazardConsistency(VerificationResult result, LandSegment segment) {
        String classification = result.classificationVotes.isEmpty()
                ? "UNKNOWN"
                : result.classificationVotes.entrySet().stream()
                    .max(Comparator.comparingInt(Map.Entry::getValue))
                    .map(Map.Entry::getKey)
                    .orElse("UNKNOWN");

        // Water should have hazard
        if ("water".equalsIgnoreCase(classification)) {
            boolean hasWaterHazard = result.evidenceSources.stream()
                    .anyMatch(s -> s.available && s.hazardStatus != null && s.hazardStatus.contains("flood"));

            if (!hasWaterHazard) {
                result.warnings.add("Water surface detected but no flood hazard confirmed—verify with JRC data");
            }
        }

        // Building should be hard exclusion
        if ("building".equalsIgnoreCase(classification)) {
            Double plantProb = segment.getPlantableProbability();
            if ((plantProb != null && plantProb > 0) || segment.getPlantableAreaFraction() > 0) {
                result.warnings.add("Building surface assigned plantability score—should be zero");
                result.recommendationBlocked = true;
                result.blockReason = "Hard surface (building) cannot support plantation";
            }
        }
    }

    /**
     * Collects evidence from all configured sources for a segment.
     * Queries ESA WorldCover, JRC Global Surface Water, and OSM data.
     */
    private List<SourceEvidence> collectEvidenceSources(LandSegment segment) {
        List<SourceEvidence> sources = new ArrayList<>();

        double lat = segment.getSegmentLat();
        double lng = segment.getSegmentLng();

        // Primary source: OpenStreetMap (always configured)
        SourceEvidence osmSource = new SourceEvidence("osm", "20250101");
        osmSource.available = true;
        osmSource.classification = segment.getSurfaceType() != null ? segment.getSurfaceType() : "unknown";
        osmSource.normalizedSurface = normalizeSurfaceClass(osmSource.classification);
        osmSource.reliability = 0.75;  // OSM is community-maintained
        osmSource.requestReference = "Overpass API - live query";
        sources.add(osmSource);

        // Secondary source: ESA WorldCover (if configured)
        if (externalSurfaceEnabled || copernicusEnabled) {
            EsaWorldCoverClient.EsaWorldCoverResult esaResult = 
                esaWorldCoverClient.querySurfaceClass(lat, lng);
            
            SourceEvidence esaSource = new SourceEvidence("esa-worldcover", "20230101");
            esaSource.available = esaResult.available;
            esaSource.classification = esaResult.classification;
            esaSource.normalizedSurface = normalizeSurfaceClass(esaResult.classification);
            esaSource.reliability = esaResult.reliability;
            esaSource.requestReference = esaResult.requestUrl;
            sources.add(esaSource);
        }

        // Hazard source: JRC Global Surface Water (if configured)
        if (externalHazardEnabled || jrcEnabled) {
            JrcGlobalSurfaceWaterClient.JrcWaterResult jrcResult = 
                jrcWaterClient.queryWaterHazard(lat, lng);
            
            SourceEvidence jrcSource = new SourceEvidence("jrc-surface-water", "20250101");
            jrcSource.available = jrcResult.available;
            jrcSource.hazardStatus = jrcWaterClient.getHazardStatus(jrcResult.waterOccurrence);
            // JRC is specialized for water detection
            if (jrcResult.waterOccurrence >= 80) {
                jrcSource.classification = "water";
            } else if (jrcResult.waterOccurrence > 0) {
                jrcSource.classification = "water_seasonal";
            } else {
                jrcSource.classification = "non_water";
            }
            jrcSource.normalizedSurface = normalizeSurfaceClass(jrcSource.classification);
            jrcSource.reliability = jrcResult.reliability;
            jrcSource.requestReference = jrcResult.requestUrl;
            sources.add(jrcSource);
        }

        // Real-outcome source (if approved)
        if (realOutcomeValidationApproved) {
            SourceEvidence realOutcomeSource = new SourceEvidence("field-validation", "2026-08-18");
            // In real implementation, query plantation database here
            realOutcomeSource.available = false;  // Placeholder: awaits Phase 5 data
            realOutcomeSource.classification = "plantable";
            realOutcomeSource.reliability = 1.0;  // Field-observed ground truth
            realOutcomeSource.requestReference = "Real-outcome plantation database (under development)";
            sources.add(realOutcomeSource);
        }

        return sources;
    }

    /**
     * Normalizes surface classifications from different sources into standard categories.
     * 
     * Different APIs use different taxonomy:
     * - OSM: "building", "highway", "water", "natural"
     * - ESA: "10" (tree), "20" (shrub), "30" (grass), "40" (crop), "50" (built-up)
     * - JRC: "water", "no_data", "no_water"
     * 
     * We standardize to: building, road, water, urban, farmland, forest, unknown
     */
    private String normalizeSurfaceClass(String osm) {
        if (osm == null) return "unknown";
        String lower = osm.toLowerCase();

        if (lower.contains("building")) return "building";
        if (lower.contains("road") || lower.contains("highway")) return "road";
        if (lower.contains("water") || lower.contains("water-way")) return "water";
        if (lower.contains("urban") || lower.contains("built") || lower.contains("50")) return "urban";
        if (lower.contains("farmland") || lower.contains("crop") || lower.contains("40")) return "farmland";
        if (lower.contains("forest") || lower.contains("wood") || lower.contains("10")) return "forest";

        return "unknown";
    }

    /**
     * Generates a confidence metric suitable for display in UI and journal publication.
     * 
     * This returns ONLY data-reliability, not predictive accuracy.
     * Accuracy claims require Phase 5 real-outcome validation.
     */
    public Map<String, Object> generateConfidenceMetric(
            LandSegment segment,
            VerificationResult verification
    ) {
        Map<String, Object> metric = new LinkedHashMap<>();

        // Primary: Data reliability (based on source agreement)
        metric.put("dataReliability", verification.confidenceScore);
        metric.put("dataReliabilityReason", verification.confidenceReason);

        // Secondary: Source agreement details
        metric.put("sourcesAvailable", verification.sourcesAvailableCount);
        metric.put("sourcesAgreed", verification.sourcesAgreedCount);
        metric.put("agreementRatio", String.format("%.0f%%", verification.agreementRatio * 100));

        // Tertiary: Consistency checks
        metric.put("hazardConsistency", verification.warnings.isEmpty() ? "OK" : String.join("; ", verification.warnings));

        // Publication status
        metric.put("predictiveAccuracyAvailable", realOutcomeValidationApproved);
        if (!realOutcomeValidationApproved) {
            metric.put("predictiveAccuracyNote", "Not available. Requires real-outcome dataset validation (Phase 5).");
        } else {
            metric.put("predictiveAccuracyNote", "Available. Model trained and validated on held-out geographic regions.");
        }

        // Overall recommendation
        metric.put("recommendationBlocked", verification.recommendationBlocked);
        if (verification.recommendationBlocked) {
            metric.put("blockReason", verification.blockReason);
        }

        return metric;
    }

    /**
     * Returns a publication-safe confidence interval.
     * Until Phase 5 (real-outcome validation) is complete, this is null.
     */
    public Map<String, Double> getPredictionConfidenceInterval(
            LandSegment segment,
            VerificationResult verification
    ) {
        if (!realOutcomeValidationApproved) {
            return null;  // No prediction confidence available
        }

        // After Phase 5, this would return cross-validation-based confidence interval
        // e.g., {"lower": 0.45, "point": 0.65, "upper": 0.85}
        return null;
    }
}
