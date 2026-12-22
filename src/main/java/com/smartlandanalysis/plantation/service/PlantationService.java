package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.plantation.data.PlantDataLoader;
import com.smartlandanalysis.plantation.dto.*;
import com.smartlandanalysis.plantation.engine.*;
import com.smartlandanalysis.plantation.model.*;
import com.smartlandanalysis.repository.LandSegmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * PlantationService — the central orchestrator of the Smart Land Analysis pipeline.
 *
 * Pipeline overview (all 6 modes):
 * ─────────────────────────────────────────────────────────────────────────────
 *  For every request:
 *   1. Load land segments from DB (already geo-populated by LandSegmentService)
 *   2. For each segment:
 *       a. Enforce real-source provenance and non-plantable surface prefilter
 *       b. Require centralized 3-flag validation gate (PublicationValidationService)
 *       c. Score species survival via SHA-256 verified ESCA-Restore Flask service
 *          (forcing DEFER_FIELD_AUDIT whenever the species lacks a runtime envelope)
 *       d. Fail closed to ML_UNAVAILABLE_BLOCKED unless legacy compatibility mode
 *          is explicitly enabled via plantation.legacy-rule-fallback.enabled=true
 *       e. Evaluate feasibility and persist SuitabilityResult entities
 *   3. Aggregate, rank, explain, and return results
 * ─────────────────────────────────────────────────────────────────────────────
 *
 * Mode descriptions:
 *   evaluatePlant               → user supplies a specific plant name; per-segment scores returned
 *   recommendPlants             → top-3 plants per segment ranked by score
 *   getGlobalRanking            → all plants ranked by average score across all segments
 *   getOptimizedPlan            → top plants with density, surviving-stem proxy, spacing
 *   getExplainablePlan          → full explanation per plant + feasibility & AOA map
 *   optimizeMultiSpeciesPortfolio → Stage 4 Conformal-LCB NSGA-II portfolio allocation
 */
@Service
public class PlantationService {

    private static final Logger log = LoggerFactory.getLogger(PlantationService.class);

    private final LandSegmentRepository         landSegmentRepository;
    private final PlantDataLoader               plantDataLoader;
    private final FeatureVectorBuilder          featureVectorBuilder;
    private final AdaptiveWeightEngine          adaptiveWeightEngine;
    private final HybridScoringEngine           hybridScoringEngine;
    private final PlantationOptimizationEngine  optimizationEngine;
    private final ExplainabilityEngine          explainabilityEngine;
    private final EconomicFeasibilityEngine     feasibilityEngine;
    private final ClusteringService             clusteringService;
    private final PlantationResultPersister     resultPersister;
    private final PublicationValidationService  publicationValidationService;

    @Value("${pipeline.surface-prefilter.enabled:true}")
    private boolean surfacePrefilterEnabled;

    /**
     * Explicit opt-in gate for legacy rule-only fallback scoring when live ESCA
     * inference is disabled or unreachable. Default false keeps research mode
     * strictly fail-closed (returns ML_UNAVAILABLE_BLOCKED with score 0.0).
     */
    @Value("${plantation.legacy-rule-fallback.enabled:false}")
    private boolean legacyRuleFallbackEnabled;

    private boolean isMlScoringAllowed() {
        return publicationValidationService != null
                && publicationValidationService.isMlScoringAllowed();
    }

    public PlantationService(
            LandSegmentRepository landSegmentRepository,
            PlantDataLoader plantDataLoader,
            FeatureVectorBuilder featureVectorBuilder,
            AdaptiveWeightEngine adaptiveWeightEngine,
            HybridScoringEngine hybridScoringEngine,
            PlantationOptimizationEngine optimizationEngine,
            ExplainabilityEngine explainabilityEngine,
            EconomicFeasibilityEngine feasibilityEngine,
            ClusteringService clusteringService,
            PlantationResultPersister resultPersister,
            PublicationValidationService publicationValidationService) {

        this.landSegmentRepository        = landSegmentRepository;
        this.plantDataLoader              = plantDataLoader;
        this.featureVectorBuilder         = featureVectorBuilder;
        this.adaptiveWeightEngine         = adaptiveWeightEngine;
        this.hybridScoringEngine          = hybridScoringEngine;
        this.optimizationEngine           = optimizationEngine;
        this.explainabilityEngine         = explainabilityEngine;
        this.feasibilityEngine            = feasibilityEngine;
        this.clusteringService            = clusteringService;
        this.resultPersister              = resultPersister;
        this.publicationValidationService = publicationValidationService;
    }

    private double estimateSegmentAreaHa(LandSegment segment) {
        if (segment == null) {
            return 0.0;
        }

        Double plantableAreaHectares = segment.getPlantableAreaHectares();
        double fraction = segment.getPlantableAreaFraction();

        if (plantableAreaHectares != null && plantableAreaHectares > 0 && fraction > 0) {
            return plantableAreaHectares / fraction;
        }

        return 0.0;
    }

    // ─── Mode 1: Evaluate a specific plant ───────────────────────────────────

    /**
     * Score every segment against a user-specified plant.
     * Returns per-segment evaluation with feasibility decision.
     */
    @Transactional
    public List<PlantEvaluationResponseDTO> evaluatePlant(Long landPlotId, String plantName) {

        List<LandSegment> segments = requireSegments(landPlotId);
        PlantProfile plant = requirePlant(plantName);

        List<PlantEvaluationResponseDTO> results = new ArrayList<>();

        for (LandSegment segment : segments) {
            SegmentScoreBundle bundle = scoreSegment(segment, plant);

            double density = optimizationEngine.calculateDensityForSlope(
                    plant, segment.getSlope());

            EconomicFeasibilityEngine.FeasibilityResult feasibility =
                feasibilityEngine.evaluate(
                        segment, bundle.hybridScore(), plant,
                        density, segment.getDataConfidence(),
                        segment.isTerrainHazard());

            persistSafe(segment, plant, bundle, feasibility);

            List<String> segmentExplanation = explainabilityEngine.generateSegmentExplanation(
                    segment, bundle.vector(), plant,
                    bundle.hybridScore(), feasibility.feasible());

            results.add(new PlantEvaluationResponseDTO(
                    segment.getId(),
                    segment.getSegmentIndex(),
                    bundle.hybridScore(),
                    bundle.ruleScore(),
                    bundle.mlScore(),
                    bundle.clusterId(),
                    feasibility.feasible(),
                    feasibility.reason(),
                    segmentExplanation,
                    bundle.conformal90Lower(),
                    bundle.conformal90Upper(),
                    bundle.aoaDissimilarityIndex(),
                    bundle.insideAoa(),
                    bundle.threeWayDecision()
            ));
        }

        return results;
    }

    // ─── Mode 2: Recommend top-3 plants per segment ───────────────────────────

    public List<PlantRecommendationResponseDTO> recommendPlants(Long landPlotId) {

        List<LandSegment> segments = requireSegments(landPlotId);
        List<PlantProfile> plants  = plantDataLoader.loadPlants();

        List<PlantRecommendationResponseDTO> response = new ArrayList<>();

        for (LandSegment segment : segments) {
            Map<String, Double> scores = new LinkedHashMap<>();
            Map<String, SegmentScoreBundle> bundles = new LinkedHashMap<>();

            for (PlantProfile plant : plants) {
                SegmentScoreBundle bundle = scoreSegment(segment, plant);
                scores.put(plant.getName(), bundle.hybridScore());
                bundles.put(plant.getName(), bundle);
            }

            // REQ-49: persist results for all plants scored in this mode
            for (PlantProfile plant : plants) {
                SegmentScoreBundle bundle = bundles.get(plant.getName());
                double density = optimizationEngine.calculateDensityForSlope(plant, segment.getSlope());
                EconomicFeasibilityEngine.FeasibilityResult fr = feasibilityEngine.evaluate(
                        segment, bundle.hybridScore(), plant,
                        density, segment.getDataConfidence(), segment.isTerrainHazard());
                persistSafe(segment, plant, bundle, fr);
            }

            List<PlantRecommendationResponseDTO.RankedPlant> ranked = scores.entrySet().stream()
                    .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                    .limit(3)
                    .map(e -> new PlantRecommendationResponseDTO.RankedPlant(
                             e.getKey(), e.getValue()))
                    .collect(Collectors.toList());

            response.add(new PlantRecommendationResponseDTO(
                    segment.getId(),
                    segment.getSegmentIndex(),
                    ranked
            ));
        }

        return response;
    }

    // ─── Mode 3: Global plant ranking across all segments ────────────────────

    public List<GlobalPlantRankingDTO> getGlobalRanking(Long landPlotId) {

        List<LandSegment> segments = requireSegments(landPlotId);
        List<PlantProfile> plants  = plantDataLoader.loadPlants();

        return plants.stream().map(plant -> {

            double totalScore  = 0;
            int    feasibleCnt = 0;

            for (LandSegment segment : segments) {
                SegmentScoreBundle bundle = scoreSegment(segment, plant);
                totalScore += bundle.hybridScore();

                double density = optimizationEngine.calculateDensityForSlope(plant, segment.getSlope());
                EconomicFeasibilityEngine.FeasibilityResult fr =
                    feasibilityEngine.evaluate(segment, bundle.hybridScore(), plant,
                            density, segment.getDataConfidence(),
                            segment.isTerrainHazard());
                if (fr.feasible()) feasibleCnt++;

                // REQ-49: persist results for all modes
                persistSafe(segment, plant, bundle, fr);
            }

            double avgScore          = totalScore / segments.size();
            double feasibilityRatio  = (double) feasibleCnt / segments.size();

            // Weighted global score: 80% avg suitability + 20% feasibility coverage
            double globalScore = (0.80 * avgScore) + (0.20 * feasibilityRatio * 100);

            return new GlobalPlantRankingDTO(
                    plant.getName(), avgScore, globalScore,
                    feasibleCnt, segments.size());

        }).sorted((a, b) -> Double.compare(b.getGlobalScore(), a.getGlobalScore()))
          .collect(Collectors.toList());
    }

    // ─── Mode 4: Optimized planting plan ─────────────────────────────────────

    public List<OptimizedPlantResponseDTO> getOptimizedPlan(Long landPlotId) {

        List<LandSegment> segments = requireSegments(landPlotId);
        List<PlantProfile> plants  = plantDataLoader.loadPlants();

        return plants.stream().map(plant -> {

            double totalScore = 0;
            double totalSlope = 0;
            double totalPlantableArea = 0;
            double totalEstimatedPlantCount = 0;
            java.util.List<OptimizedPlantResponseDTO.SegmentYieldDTO> segmentYields = new java.util.ArrayList<>();

            for (LandSegment segment : segments) {
                SegmentScoreBundle bundle = scoreSegment(segment, plant);
                totalScore += bundle.hybridScore();
                totalSlope += segment.getSlope();

                // REQ-49: persist results for all modes
                double density = optimizationEngine.calculateDensityForSlope(plant, segment.getSlope());
                EconomicFeasibilityEngine.FeasibilityResult fr = feasibilityEngine.evaluate(
                        segment, bundle.hybridScore(), plant,
                        density, segment.getDataConfidence(), segment.isTerrainHazard());
                persistSafe(segment, plant, bundle, fr);

                // Calculate segment yield data
                double segmentAreaHa = estimateSegmentAreaHa(segment);
                double plantableAreaHa = fr.feasible()
                        ? segmentAreaHa * segment.getPlantableAreaFraction()
                        : 0.0;
                double densityPlantsPerHa = optimizationEngine.calculateDensityForSlope(plant, segment.getSlope());
                double estimatedPlants = plantableAreaHa * densityPlantsPerHa;
                double segmentYield = plantableAreaHa > 0 && densityPlantsPerHa > 0
                        ? estimatedPlants * (Math.max(0.0, Math.min(100.0, bundle.hybridScore())) / 100.0)
                        : 0.0;

                totalPlantableArea += plantableAreaHa;
                totalEstimatedPlantCount += estimatedPlants;

                segmentYields.add(new OptimizedPlantResponseDTO.SegmentYieldDTO(
                        segment.getId(),
                        segment.getSegmentIndex(),
                        segment.getSegmentLat(),
                        segment.getSegmentLng(),
                        segment.getPlantableAreaFraction(),
                        plantableAreaHa,
                        densityPlantsPerHa,
                        segmentYield,
                        estimatedPlants
                ));
            }

            double avgScore = totalScore / segments.size();
            double avgSlope = totalSlope / segments.size();

            double density          = optimizationEngine.calculateDensityForSlope(plant, avgSlope);
            double yieldEstimate    = segmentYields.stream()
                    .mapToDouble(OptimizedPlantResponseDTO.SegmentYieldDTO::yieldPerSegment)
                    .sum();
            double plantSpacing     = optimizationEngine.recommendedPlantSpacing(plant, avgSlope);
            double rowSpacing       = optimizationEngine.recommendedRowSpacing(plant, avgSlope);

            return new OptimizedPlantResponseDTO(
                    plant.getName(), avgScore,
                    density, yieldEstimate,
                    plantSpacing, rowSpacing,
                    totalPlantableArea,
                    totalEstimatedPlantCount,
                    segmentYields);

        }).sorted((a, b) -> Double.compare(b.getYieldEstimate(), a.getYieldEstimate()))
          .collect(Collectors.toList());
    }

    // ─── Mode 5: Explainable plan with feasibility map ───────────────────────

    @Transactional
    public List<ExplainablePlantResponseDTO> getExplainablePlan(Long landPlotId) {

        List<LandSegment> segments = requireSegments(landPlotId);
        List<PlantProfile> plants  = plantDataLoader.loadPlants();

        return plants.stream().map(plant -> {

            double totalScore = 0;
            double totalPlantableArea = 0;
            double totalEstimatedPlantCount = 0;
            List<FeatureVector> vectors = new ArrayList<>();
            List<ExplainablePlantResponseDTO.SegmentFeasibilityDTO> segmentDetails = new ArrayList<>();
            List<ExplainablePlantResponseDTO.SegmentYieldDTO> segmentYields = new ArrayList<>();

            for (LandSegment segment : segments) {
                SegmentScoreBundle bundle = scoreSegment(segment, plant);
                vectors.add(bundle.vector());
                totalScore += bundle.hybridScore();

                double density = optimizationEngine.calculateDensityForSlope(
                        plant, segment.getSlope());

                EconomicFeasibilityEngine.FeasibilityResult fr =
                    feasibilityEngine.evaluate(segment, bundle.hybridScore(), plant,
                            density, segment.getDataConfidence(),
                            segment.isTerrainHazard());

                persistSafe(segment, plant, bundle, fr);

                segmentDetails.add(new ExplainablePlantResponseDTO.SegmentFeasibilityDTO(
                        segment.getId(),
                        segment.getSegmentIndex(),
                        bundle.hybridScore(),
                        fr.feasible(),
                        fr.reason(),
                        segment.getRecommendationBlockReason(),
                        bundle.conformal90Lower(),
                        bundle.conformal90Upper(),
                        bundle.aoaDissimilarityIndex(),
                        bundle.insideAoa(),
                        bundle.threeWayDecision()
                ));

                // Calculate segment yield data
                double segmentAreaHa = estimateSegmentAreaHa(segment);
                double plantableAreaHa = fr.feasible()
                        ? segmentAreaHa * segment.getPlantableAreaFraction()
                        : 0.0;
                double densityPlantsPerHa = optimizationEngine.calculateDensityForSlope(plant, segment.getSlope());
                double estimatedPlants = plantableAreaHa * densityPlantsPerHa;
                double segmentYield = plantableAreaHa > 0 && densityPlantsPerHa > 0
                        ? estimatedPlants * (Math.max(0.0, Math.min(100.0, bundle.hybridScore())) / 100.0)
                        : 0.0;

                totalPlantableArea += plantableAreaHa;
                totalEstimatedPlantCount += estimatedPlants;

                segmentYields.add(new ExplainablePlantResponseDTO.SegmentYieldDTO(
                        segment.getId(),
                        segment.getSegmentIndex(),
                        segment.getSegmentLat(),
                        segment.getSegmentLng(),
                        segment.getPlantableAreaFraction(),
                        plantableAreaHa,
                        densityPlantsPerHa,
                        segmentYield,
                        estimatedPlants
                ));
            }

            double avgScore   = totalScore / segments.size();
            double avgSlope   = segments.stream()
                                        .mapToDouble(LandSegment::getSlope)
                                        .average().orElse(0);
            double yield      = segmentYields.stream()
                    .mapToDouble(ExplainablePlantResponseDTO.SegmentYieldDTO::yieldPerSegment)
                    .sum();

            List<String> aggregatedExplanation =
                explainabilityEngine.generateAggregatedExplanation(segments, vectors, plant);

            long feasibleCount   = segmentDetails.stream().filter(
                    ExplainablePlantResponseDTO.SegmentFeasibilityDTO::feasible).count();
            long infeasibleCount = segmentDetails.size() - feasibleCount;

            return new ExplainablePlantResponseDTO(
                    plant.getName(), avgScore, yield,
                    totalPlantableArea,
                    totalEstimatedPlantCount,
                    aggregatedExplanation, segmentDetails,
                    segmentYields,
                    (int) feasibleCount, (int) infeasibleCount);

        }).sorted((a, b) -> Double.compare(b.getAverageScore(), a.getAverageScore()))
          .collect(Collectors.toList());
    }

    // ─── Shared scoring helper ────────────────────────────────────────────────

    /**
     * Publication-safe scoring gate:
     * only segments produced from a fully verified real-source scan may generate
     * a positive recommendation. MOCK/PARTIAL/UNKNOWN sources are kept at zero.
     */
    private boolean isPublicationSafeSegment(LandSegment segment) {
        if (segment == null) {
            return false;
        }

        String origin = segment.getDataOrigin() == null ? "" : segment.getDataOrigin().trim();
        if (!"REAL".equalsIgnoreCase(origin)) {
            return false;
        }

        String surface = segment.getSurfaceType() == null ? "" : segment.getSurfaceType().trim();
        if (surface.isEmpty() || "UNKNOWN".equalsIgnoreCase(surface)) {
            return false;
        }

        return segment.getPlantableAreaFraction() > 0.0;
    }

    /**
     * Executes the full per-segment scoring sub-pipeline:
     *   FeatureVector → ClusterId → WeightVector → HybridScore
     */
    private SegmentScoreBundle scoreSegment(LandSegment segment, PlantProfile plant) {

        if (!isPublicationSafeSegment(segment)) {
            return new SegmentScoreBundle(null, -1, 0.0, 0.0, 0.0, null, null, null, null, "BLOCKED_UNVERIFIED");
        }

        FeatureVector vector = featureVectorBuilder.build(segment);

        if (surfacePrefilterEnabled && isStrictlyNonPlantableSurface(segment)) {
            return new SegmentScoreBundle(vector, -1, 0.0, 0.0, 0.0, 0.0, 0.0, null, false, "UNSUITABLE");
        }

        boolean mlAllowed = isMlScoringAllowed();
        int clusterId = mlAllowed && clusteringService != null ? clusteringService.getClusterId(vector) : -1;

        if (mlAllowed && hybridScoringEngine.getMlService() != null) {
            try {
                MLService.EscaSurvivalPrediction pred =
                        hybridScoringEngine.getMlService().predictSpeciesSurvival(segment, vector, plant);
                double mlScore = pred.survivalScore100();
                double hybridScore = hybridScoringEngine.scoreWithEscaSurvival(segment, pred);
                String decision = pred.treegoerMatched()
                        ? pred.threeWayDecision()
                        : "DEFER_FIELD_AUDIT";
                return new SegmentScoreBundle(
                        vector, clusterId, 0.0, mlScore, hybridScore,
                        pred.conformal90Lower(), pred.conformal90Upper(),
                        pred.aoaDissimilarityIndex(), pred.insideAoa(), decision
                );
            } catch (Exception e) {
                log.warn("ESCA survival endpoint unavailable for segment={} plant={}: {}",
                        segment.getId(), plant.getName(), e.getMessage());
            }
        }

        if (!legacyRuleFallbackEnabled) {
            return new SegmentScoreBundle(
                    vector, -1, 0.0, 0.0, 0.0,
                    null, null, null, null, "ML_UNAVAILABLE_BLOCKED"
            );
        }

        // Explicit opt-in compatibility mode only (plantation.legacy-rule-fallback.enabled=true)
        int fallbackCluster = clusterId >= 0 ? clusterId : 0;
        WeightVector weights = adaptiveWeightEngine.generateWeights(vector, fallbackCluster);
        double ruleScore = hybridScoringEngine.getRuleEngine()
                .calculateScore(segment, vector, weights, plant);
        double hybridScore = hybridScoringEngine.computeHybridScore(
                segment, ruleScore, ruleScore, segment.getDataConfidence());

        return new SegmentScoreBundle(
                vector, fallbackCluster, ruleScore, 0.0, hybridScore,
                null, null, null, null, "RULE_ONLY"
        );
    }

    /**
     * Mode 6 (ESCA-Restore Stage 4): Multi-species Pareto Conformal-LCB portfolio optimization.
     */
    public Map<String, Object> optimizeMultiSpeciesPortfolio(Long landPlotId, double wMax) {
        List<LandSegment> segments = requireSegments(landPlotId);
        List<LandSegment> plantable = segments.stream()
                .filter(this::isPublicationSafeSegment)
                .filter(s -> !isStrictlyNonPlantableSurface(s))
                .collect(Collectors.toList());

        if (plantable.isEmpty()) {
            return Map.of(
                    "status", "NO_PLANTABLE_SEGMENTS",
                    "landPlotId", landPlotId,
                    "allocation", List.of()
            );
        }

        if (!isMlScoringAllowed() || hybridScoringEngine.getMlService() == null) {
            return Map.of(
                    "status", "ESCA_ML_DISABLED",
                    "landPlotId", landPlotId,
                    "message", "Enable ml.suitability.enabled, real-outcome-validation.approved, and real-outcome-validation.dataset-validated to compute ESCA Conformal-LCB allocations.",
                    "allocation", List.of()
            );
        }

        // Build representative plantable site climate/terrain centroid across safe segments
        LandSegment rep = new LandSegment();
        rep.setTemperature(plantable.stream().mapToDouble(LandSegment::getTemperature).average().orElse(25.0));
        rep.setRainfall(plantable.stream().mapToDouble(LandSegment::getRainfall).average().orElse(1100.0));
        rep.setElevation(plantable.stream().mapToDouble(LandSegment::getElevation).average().orElse(300.0));
        rep.setSlope(plantable.stream().mapToDouble(LandSegment::getSlope).average().orElse(4.0));
        rep.setVegetationIndex(plantable.stream().mapToDouble(LandSegment::getVegetationIndex).average().orElse(0.45));

        List<String> candidates = plantDataLoader.loadPlants().stream()
                .filter(p -> Boolean.TRUE.equals(p.getRuntimeIndexed())
                        && Boolean.TRUE.equals(p.getTreegoerMatched())
                        && p.getScientificName() != null && !p.getScientificName().isBlank())
                .map(PlantProfile::getScientificName)
                .distinct()
                .collect(Collectors.toList());

        Map<String, Object> opt = hybridScoringEngine.getMlService().optimizePortfolio(rep, candidates, wMax);
        Map<String, Object> response = new LinkedHashMap<>(opt);
        response.put("status", "OK");
        response.put("landPlotId", landPlotId);
        response.put("plantableSegmentCount", plantable.size());
        return response;
    }

    private boolean isStrictlyNonPlantableSurface(LandSegment segment) {
        String surface = segment.getSurfaceType();
        if (surface == null) return false;
        String v = surface.trim().toUpperCase(Locale.ROOT);
        return v.equals("BUILDING") || v.equals("ROAD") || v.equals("WATER") ||
               v.equals("CONCRETE") || v.equals("ASPHALT") || v.equals("URBAN");
    }

    // ─── Persistence helper ───────────────────────────────────────────────────

    /**
     * Delegates to PlantationResultPersister which runs in REQUIRES_NEW
     * transaction, ensuring each result is committed independently.
     * Errors during persistence are logged but do not abort the analysis.
     */
    private void persistSafe(LandSegment segment,
                              PlantProfile plant,
                              SegmentScoreBundle bundle,
                              EconomicFeasibilityEngine.FeasibilityResult fr) {
        try {
            resultPersister.save(
                    segment, plant,
                    bundle.ruleScore(), bundle.mlScore(), bundle.hybridScore(),
                    bundle.clusterId(), fr);
        } catch (Exception e) {
            log.warn("Failed to persist result for segment={} plant={}: {}",
                     segment.getId(), plant.getName(), e.getMessage());
        }
    }

    // ─── Validation helpers ───────────────────────────────────────────────────

    private List<LandSegment> requireSegments(Long landPlotId) {
        List<LandSegment> segments = landSegmentRepository.findByLandPlotIdAndActiveTrue(landPlotId);
        if (segments.isEmpty())
            throw new CustomException(
                "No segments found for land plot " + landPlotId +
                ". Run POST /segment/generate/{landPlotId} first.");
        return segments;
    }

    private PlantProfile requirePlant(String plantName) {
        return plantDataLoader.loadPlants().stream()
                .filter(p -> p.getName().equalsIgnoreCase(plantName))
                .findFirst()
                .orElseThrow(() -> new CustomException(
                    "Plant '" + plantName + "' not found in the plant database."));
    }

    // ─── Internal bundle record ───────────────────────────────────────────────

    private record SegmentScoreBundle(
        FeatureVector vector,
        int     clusterId,
        double  ruleScore,
        double  mlScore,
        double  hybridScore,
        Double  conformal90Lower,
        Double  conformal90Upper,
        Double  aoaDissimilarityIndex,
        Boolean insideAoa,
        String  threeWayDecision
    ) {}
}
