package com.smartlandanalysis.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartlandanalysis.dto.LandSegmentResponseDTO;
import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.GeoRegion;
import com.smartlandanalysis.geo.model.RawGeoData;
import com.smartlandanalysis.geo.reliability.ReliabilityAssessment;
import com.smartlandanalysis.geo.reliability.ReliabilityCalculator;
import com.smartlandanalysis.geo.service.GeoDataService;
import com.smartlandanalysis.geo.strategy.AdaptiveGridSegmentation;
import com.smartlandanalysis.repository.LandPlotRepository;
import com.smartlandanalysis.repository.LandSegmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * LandSegmentService — converts a LandPlot entity into a set of geo-populated
 * LandSegment entities using the full data pipeline:
 *
 *   LandPlot (lat/lng/area or polygon)
 *       → GeoRegion (CIRCULAR or POLYGON)
 *       → AdaptiveGridSegmentation → List<GeoCoordinate> (segment centres)
 *       → GeoDataService.fetchData() → RawGeoData per segment
 *       → LandSegment entity persisted to DB
 *
 * Key improvement vs legacy version:
 *   ✗ OLD: Random data (Random().nextDouble()) — scientifically meaningless
 *   ✓ NEW: Coordinate-seeded real/mock geo data — spatially coherent,
 *           reproducible, and API-ready for real deployment
 */
@Service
public class LandSegmentService {

    private static final Logger log = LoggerFactory.getLogger(LandSegmentService.class);

    private final LandSegmentRepository   landSegmentRepository;
    private final LandPlotRepository      landPlotRepository;
    private final GeoDataService          geoDataService;
    private final AdaptiveGridSegmentation segmentationStrategy;
    private final ObjectMapper            objectMapper = new ObjectMapper();

    @Value("${geo.use-real-apis:false}")
    private boolean useRealApis;

    @Value("${geo.allow-mock-recommendations:false}")
    private boolean allowMockRecommendations;

    public LandSegmentService(LandSegmentRepository landSegmentRepository,
                               LandPlotRepository landPlotRepository,
                               GeoDataService geoDataService,
                               AdaptiveGridSegmentation segmentationStrategy) {
        this.landSegmentRepository  = landSegmentRepository;
        this.landPlotRepository     = landPlotRepository;
        this.geoDataService         = geoDataService;
        this.segmentationStrategy   = segmentationStrategy;
    }

    // ─── Generate segments ────────────────────────────────────────────────────

    /**
     * Generates and persists land segments for a given land plot.
     * Deletes any previously generated segments for the same plot first
     * (idempotent — safe to call multiple times).
     */
    @Transactional
    public List<LandSegmentResponseDTO> generateSegments(Long landPlotId) {

        LandPlot landPlot = landPlotRepository.findById(landPlotId)
                .orElseThrow(() -> new CustomException("Land plot not found: " + landPlotId));

        // ── 1. Build GeoRegion ───────────────────────────────────────────────
        GeoRegion region = buildGeoRegion(landPlot);

        log.info("Segmenting land plot {} | type={} area={}ha",
                landPlotId,
                region.getType(),
                String.format(Locale.ROOT, "%.2f", region.getAreaHectares()));

        // ── 2. Compute segment centre coordinates ────────────────────────────
        List<GeoCoordinate> segmentCentres = segmentationStrategy.segment(region);

        log.info("Generated {} segments for land plot {}", segmentCentres.size(), landPlotId);

        // ── 3. Deactivate old segments (re-generation) ──────────────────────
        // Keep historic segments/results; only the latest generation stays active.
        int nextGen = landSegmentRepository.findMaxGeneration(landPlotId) + 1;
        landSegmentRepository.deactivateByLandPlotId(landPlotId);

        // ── 4. Fetch geo data and build entities ─────────────────────────────
        List<LandSegment> segments = new ArrayList<>();

        for (int i = 0; i < segmentCentres.size(); i++) {
            GeoCoordinate centre  = segmentCentres.get(i);
            RawGeoData    geoData = geoDataService.fetchData(centre);

            LandSegment segment   = mapGeoDataToSegment(geoData, landPlot, i);
            double segmentAreaHa = landPlot.getArea() > 0
                    ? landPlot.getArea() / Math.max(1, segmentCentres.size())
                    : 0.01;
            segment.setPlantableAreaHectares(segmentAreaHa * segment.getPlantableAreaFraction());
            segment.setGeneration(nextGen);
            segment.setActive(true);
            segments.add(segment);
        }

        // ── 5. Batch persist ──────────────────────────────────────────────────
        List<LandSegment> saved = landSegmentRepository.saveAll(segments);

        // ── Step 2b: Spatial consistency check ───────────────────────────────
        // After all segments are fetched, verify that neighbouring segments
        // have physically plausible climate values. On flat terrain within a
        // plot, rainfall and temperature should not differ dramatically between
        // adjacent cells (50–200m apart). Large differences indicate a data
        // anomaly from the API and warrant a confidence reduction.
        // Only apply to real API data. Mock data is deterministic but not guaranteed to be smooth enough
        // for adjacent-cell anomaly detection, which can incorrectly depress confidence to the minimum.
        if (useRealApis) {
            applySpatialConsistencyCheck(saved);
            landSegmentRepository.saveAll(saved);   // persist confidence updates
        }
        // ─────────────────────────────────────────────────────────────────────

        log.info("Persisted {} segments for land plot {}", saved.size(), landPlotId);

        return saved.stream().map(this::mapToDTO).collect(Collectors.toList());
    }

    // ─── Retrieve segments ────────────────────────────────────────────────────

    public List<LandSegmentResponseDTO> getSegmentsByLandPlot(Long landPlotId) {
        return landSegmentRepository.findByLandPlotIdAndActiveTrue(landPlotId)
                .stream()
                .map(this::mapToDTO)
                .collect(Collectors.toList());
    }

    // ─── Step 2b: Spatial consistency check ──────────────────────────────────

    /**
     * Verifies that adjacent segments have physically consistent climate values.
     *
     * On a typical plantation plot (few hectares), segments are 50–200m apart.
     * At this scale, rainfall and temperature should be nearly identical.
     * If adjacent segments differ by more than the thresholds below, one or
     * both of them has a data anomaly — both are flagged with reduced confidence.
     *
     * Thresholds (conservative — chosen to catch API errors, not real gradients):
     *   Rainfall :  > 500mm between adjacent cells → likely API return error
     *   Temperature: > 4°C between adjacent cells → impossible at plot scale
     *
     * Adjacent = within 1.5 × average segment spacing (catches diagonal neighbours).
     */
    private void applySpatialConsistencyCheck(List<LandSegment> segments) {
        if (segments.size() < 2) return;

        final double RAIN_THRESHOLD = 500.0;   // mm — max plausible intra-plot diff
        final double TEMP_THRESHOLD = 4.0;     // °C — max plausible intra-plot diff
        final double CONFIDENCE_PENALTY = 0.08;
        final double MIN_CONFIDENCE     = 0.40;

        // Estimate typical spacing via nearest-neighbour distance (robust to ordering).
        // If segments are kilometres apart (large region), skip this check to avoid
        // penalising legitimate climate gradients.
        double typicalSpacingDeg = estimateTypicalSpacingDeg(segments);
        double typicalSpacingM = typicalSpacingDeg * 111_320.0;
        if (typicalSpacingM > 1500.0) {
            log.info("Skipping spatial consistency check (typical spacing ≈ {}m) — region too large for plot-scale anomaly detection",
                     Math.round(typicalSpacingM));
            return;
        }
        double proximityThreshold = typicalSpacingDeg * 1.8;

        int flagged = 0;
        for (int i = 0; i < segments.size(); i++) {
            for (int j = i + 1; j < segments.size(); j++) {
                LandSegment a = segments.get(i);
                LandSegment b = segments.get(j);

                double latDiff = Math.abs(a.getSegmentLat() - b.getSegmentLat());
                double lngDiff = Math.abs(a.getSegmentLng() - b.getSegmentLng());

                // Only check segments that are spatially adjacent
                if (latDiff > proximityThreshold || lngDiff > proximityThreshold) continue;

                double rainDiff = Math.abs(a.getRainfall()    - b.getRainfall());
                double tempDiff = Math.abs(a.getTemperature() - b.getTemperature());

                boolean rainAnomaly = rainDiff > RAIN_THRESHOLD;
                boolean tempAnomaly = tempDiff > TEMP_THRESHOLD;

                if (rainAnomaly || tempAnomaly) {
                    // Flag both segments — we can't know which one has the bad reading
                    double newConfA = Math.max(MIN_CONFIDENCE,
                                               a.getDataConfidence() - CONFIDENCE_PENALTY);
                    double newConfB = Math.max(MIN_CONFIDENCE,
                                               b.getDataConfidence() - CONFIDENCE_PENALTY);
                    a.setDataConfidence(newConfA);
                    b.setDataConfidence(newConfB);
                    a.setCrossValidationFlag(true);
                    b.setCrossValidationFlag(true);
                    flagged++;

                    log.info("Spatial anomaly: S{} ↔ S{} | rain diff={}mm temp diff={}°C",
                             a.getSegmentIndex(), b.getSegmentIndex(), Math.round(rainDiff), String.format("%.1f", tempDiff));
                }
            }
        }

        if (flagged > 0) {
            log.info("Spatial consistency check: {} anomalous segment pairs flagged", flagged);
        } else {
            log.debug("Spatial consistency check passed — all adjacent segments consistent");
        }
    }

    private double estimateTypicalSpacingDeg(List<LandSegment> segments) {
        if (segments.size() < 2) return 0.01;

        java.util.List<Double> nearest = new java.util.ArrayList<>(segments.size());

        for (int i = 0; i < segments.size(); i++) {
            LandSegment a = segments.get(i);
            double best = Double.POSITIVE_INFINITY;
            for (int j = 0; j < segments.size(); j++) {
                if (i == j) continue;
                LandSegment b = segments.get(j);
                double dLat = a.getSegmentLat() - b.getSegmentLat();
                double dLng = a.getSegmentLng() - b.getSegmentLng();
                double d = Math.sqrt(dLat * dLat + dLng * dLng);
                if (d > 0 && d < best) best = d;
            }
            if (Double.isFinite(best)) nearest.add(best);
        }

        if (nearest.isEmpty()) return 0.01;
        nearest.sort(Double::compareTo);
        return nearest.get(nearest.size() / 2);
    }
    // ─────────────────────────────────────────────────────────────────────────

    // ─── GeoRegion builder ────────────────────────────────────────────────────

    private GeoRegion buildGeoRegion(LandPlot landPlot) {

        boolean isPolygon = "POLYGON".equalsIgnoreCase(landPlot.getRegionType())
                         && landPlot.getPolygonCoordinatesJson() != null
                         && !landPlot.getPolygonCoordinatesJson().isBlank();

        if (isPolygon) {
            List<GeoCoordinate> vertices = parsePolygonJson(landPlot.getPolygonCoordinatesJson());
            if (vertices.size() >= 3) {
                return new GeoRegion(vertices);
            }
            log.warn("Polygon JSON had fewer than 3 vertices — falling back to CIRCULAR for plot {}",
                     landPlot.getId());
        }

        // Default: CIRCULAR region centred on lat/lng
        double area = landPlot.getArea() > 0 ? landPlot.getArea() : 1.0;
        return new GeoRegion(landPlot.getLatitude(), landPlot.getLongitude(), area);
    }

    /**
     * Parses polygonCoordinatesJson of the form: [[lat,lng],[lat,lng],...]
     */
    private List<GeoCoordinate> parsePolygonJson(String json) {
        try {
            List<List<Double>> raw = objectMapper.readValue(json,
                    new TypeReference<List<List<Double>>>() {});
            return raw.stream()
                      .filter(pair -> pair.size() >= 2)
                      .map(pair -> new GeoCoordinate(pair.get(0), pair.get(1)))
                      .collect(Collectors.toList());
        } catch (Exception e) {
            log.error("Failed to parse polygon JSON: {}", e.getMessage());
            return List.of();
        }
    }

    // ─── Mapping helpers ──────────────────────────────────────────────────────

    private LandSegment mapGeoDataToSegment(RawGeoData data, LandPlot plot, int index) {
        LandSegment s = new LandSegment();
        s.setSegmentIndex(index);
        s.setSegmentLat(data.getCoordinate().getLatitude());
        s.setSegmentLng(data.getCoordinate().getLongitude());
        s.setElevation(data.getElevationMetres());
        s.setSlope(data.getSlopeDegrees());
        s.setSoilType(data.getSoilType());
        s.setRainfall(data.getAnnualRainfallMm());
        s.setTemperature(data.getMeanTemperatureCelsius());
        s.setVegetationIndex(data.getNdviProxy());
        s.setLandUseType(data.getLandUseType());
        s.setTerrainHazardReason(data.getTerrainHazardReason());
        s.setDataConfidence(data.getDataConfidence());
        s.setTerrainHazard(data.isTerrainHazard());
        boolean unverifiedSource = !"REAL".equalsIgnoreCase(data.getDataOrigin()) && !allowMockRecommendations;
        s.setDataOrigin(data.getDataOrigin());
        boolean publicationSafeRefusal = !"REAL".equalsIgnoreCase(data.getDataOrigin())
                || data.getSurfaceType() == null
                || "UNKNOWN".equalsIgnoreCase(data.getSurfaceType())
                || data.getPlantableProbability() == null
                || data.getPlantableProbability() <= 0.0;
        s.setSurfaceType(publicationSafeRefusal ? "UNKNOWN" : data.getSurfaceType());
        s.setImperviousScore(data.getImperviousScore());
        s.setPlantableProbability(publicationSafeRefusal ? 0.0 : data.getPlantableProbability());
        String blockReason = data.getNonPlantableReason();
        if (blockReason == null || blockReason.isBlank()) {
            blockReason = "surface is rejected for recommendation because the scan is not verified real-source evidence";
        }
        String recommendationBlockReason = extractRecommendationBlockReason(data.getProvenanceMetadataJson(), blockReason);
        s.setNonPlantableReason(publicationSafeRefusal ? blockReason : data.getNonPlantableReason());
        s.setRecommendationBlocked(publicationSafeRefusal);
        s.setRecommendationBlockReason(recommendationBlockReason);
        s.setHazardVerificationSource(data.getHazardVerificationSource());
        s.setProvenanceMetadataJson(data.getProvenanceMetadataJson());
        s.setExternalFloodProne(data.getExternalFloodProne());
        s.setExternalLandslideProne(data.getExternalLandslideProne());
        s.setCrossValidationFlag(data.isCrossValidationFlag());  // Step 2
        s.setNasaRainfallMm(data.getNasaAnnualRainfallMm());
        s.setNasaTemperatureC(data.getNasaMeanTemperatureCelsius());
        s.setCrossValidationRainDiffMm(data.getCrossValidationRainDiffMm());
        s.setCrossValidationTempDiffC(data.getCrossValidationTempDiffC());
        s.setLandPlot(plot);

        // ── Calculate plantable area fraction based on surface type ──────────
        double plantableAreaFraction = calculatePlantableAreaFraction(
                s.getSurfaceType(),
                data.getImperviousScore(),
                s.getPlantableProbability(),
                data.isTerrainHazard(),
                data.getExternalFloodProne(),
                data.getSlopeDegrees());
        s.setPlantableAreaFraction(plantableAreaFraction);

        // ── Generate simple node points for planting positions ──────────────
        String nodePointsJson = generateNodePointsJson(s);
        s.setNodePointsJson(nodePointsJson);

        return s;
    }

    /**
     * Calculates plantable area fraction (0–1) based on surface classification.
     * Accounts for concrete/water/urban surfaces that reduce plantability.
     */
    private double calculatePlantableAreaFraction(String surfaceType, Double imperviousScore, Double plantableProb) {
        return calculatePlantableAreaFraction(surfaceType, imperviousScore, plantableProb, false, null, 0.0);
    }

    private double calculatePlantableAreaFraction(String surfaceType,
                                                  Double imperviousScore,
                                                  Double plantableProb,
                                                  boolean terrainHazard,
                                                  Boolean floodProne,
                                                  double slopeDegrees) {
        if (isHardNonPlantableSurface(surfaceType)) {
            return 0.0;
        }

        double fraction = 0.85;
        if (plantableProb != null && plantableProb >= 0 && plantableProb <= 1) {
            fraction = plantableProb;
        } else if (imperviousScore != null) {
            double imperv = Math.max(0.0, Math.min(1.0, imperviousScore));
            if (imperv > 0.7) {
                fraction = 0.2;  // Heavy impervious (pavement, roof, concrete)
            } else if (imperv > 0.4) {
                fraction = 0.65;  // Moderate impervious (mixed urban/rural)
            } else {
                fraction = Math.max(0.8, 1.0 - imperv);  // Low impervious (mostly plantable)
            }
        }

        if (terrainHazard || Boolean.TRUE.equals(floodProne)) {
            fraction *= 0.55;
        }
        if (slopeDegrees > 15.0) {
            fraction *= 0.80;
        }
        if (slopeDegrees > 22.0) {
            fraction *= 0.70;
        }

        return clamp01(fraction);
    }

    private boolean isHardNonPlantableSurface(String surfaceType) {
        if (surfaceType == null) {
            return false;
        }
        String norm = surfaceType.toUpperCase(Locale.ROOT);
        return norm.contains("CONCRETE")
                || norm.contains("WATER")
                || norm.contains("ASPHALT")
                || norm.contains("TARMAC")
                || norm.contains("PAVEMENT")
                || norm.contains("ROOF")
                || norm.contains("URBAN")
                || norm.contains("ROAD")
                || norm.contains("BUILDING")
                || norm.contains("RAIL")
                || norm.contains("INDUSTRIAL");
    }

    private double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    /**
     * Generates a JSON array of planting node points for visualization on the map.
     * Returns a JSON array like: [{"lat": 13.5, "lng": 74.2, "priority": 1}, ...]
     */
    private String generateNodePointsJson(LandSegment segment) {
        try {
            // A segment must be both verified real-source and plantable before any
            // visualization markers are allowed. This prevents unverified or partial
            // scans from creating green planting nodes in the UI or maps.
            if (segment == null
                    || !"REAL".equalsIgnoreCase(segment.getDataOrigin())
                    || segment.getSurfaceType() == null
                    || "UNKNOWN".equalsIgnoreCase(segment.getSurfaceType())
                    || segment.getPlantableAreaFraction() <= 0.05
                    || segment.isTerrainHazard()
                    || Boolean.TRUE.equals(segment.getExternalFloodProne())
                    || Boolean.TRUE.equals(segment.getExternalLandslideProne())
                    || segment.getSlope() > 22.0
                    || isHardNonPlantableSurface(segment.getSurfaceType())) {
                return "[]";
            }

            // Create a simple grid of planting points within the segment
            // For now, use 1 central point + up to 4 surrounding positions based on plantable area
            java.util.List<java.util.Map<String, Object>> points = new java.util.ArrayList<>();

            double centerLat = segment.getSegmentLat();
            double centerLng = segment.getSegmentLng();
            double plantableFraction = segment.getPlantableAreaFraction();

            // Always add center point with top priority
            java.util.Map<String, Object> center = new java.util.HashMap<>();
            center.put("lat", centerLat);
            center.put("lng", centerLng);
            center.put("priority", 1);
            points.add(center);

            // Add surrounding points if segment is sufficiently plantable
            if (plantableFraction >= 0.5) {
                double offset = 0.0002;  // ~20m at equator, varies by latitude
                int[][] offsets = {
                    {1, 0}, {-1, 0}, {0, 1}, {0, -1}
                };
                int priority = 2;
                for (int[] off : offsets) {
                    if (points.size() >= 5) break;  // Limit to 5 points per segment
                    java.util.Map<String, Object> point = new java.util.HashMap<>();
                    point.put("lat", centerLat + (off[0] * offset));
                    point.put("lng", centerLng + (off[1] * offset));
                    point.put("priority", priority++);
                    points.add(point);
                }
            }

            return objectMapper.writeValueAsString(points);
        } catch (Exception e) {
            log.warn("Failed to generate node points JSON for segment {}: {}", 
                     segment.getSegmentIndex(), e.getMessage());
            return "[]";
        }
    }

    private String extractRecommendationBlockReason(String provenanceMetadataJson, String fallbackReason) {
        if (provenanceMetadataJson == null || provenanceMetadataJson.isBlank()) {
            return fallbackReason;
        }
        try {
            java.util.Map<String, Object> metadata = objectMapper.readValue(provenanceMetadataJson, new TypeReference<>() {});
            Object reason = metadata.get("recommendationBlockReason");
            if (reason != null) {
                return String.valueOf(reason);
            }
        } catch (Exception ignored) {
            log.debug("Failed to parse provenance metadata for recommendationBlockReason: {}", ignored.getMessage());
        }
        return fallbackReason;
    }

    private LandSegmentResponseDTO mapToDTO(LandSegment s) {
        ReliabilityAssessment reliability = ReliabilityCalculator.assess(s);
        return new LandSegmentResponseDTO(
                s.getId(),
                s.getSegmentIndex(),
                s.getSegmentLat(),
                s.getSegmentLng(),
                s.getElevation(),
                s.getSlope(),
                s.getSoilType(),
                s.getRainfall(),
                s.getTemperature(),
                s.getVegetationIndex(),
                s.getLandUseType(),
                s.getTerrainHazardReason(),
                s.getDataConfidence(),
                s.isTerrainHazard(),
                s.getSurfaceType(),
                s.getDataOrigin(),
                reliability.score(),
                reliability.level(),
                reliability.factors(),
                s.getImperviousScore(),
                s.getPlantableProbability(),
                s.getNonPlantableReason(),
                s.getRecommendationBlockReason(),
                s.isRecommendationBlocked(),
                s.getPlantableAreaFraction(),
                s.getPlantableAreaHectares(),
                s.getNodePointsJson(),
                s.getHazardVerificationSource(),
                s.getProvenanceMetadataJson(),
                s.getExternalFloodProne(),
                s.getExternalLandslideProne(),
                s.isCrossValidationFlag(),   // Step 2
                s.getNasaRainfallMm(),
                s.getNasaTemperatureC(),
                s.getCrossValidationRainDiffMm(),
                s.getCrossValidationTempDiffC(),
                s.getLandPlot().getId()
        );
    }
}
