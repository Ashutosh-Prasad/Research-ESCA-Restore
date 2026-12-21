package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.entity.SuitabilityResult;
import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.plantation.data.PlantDataLoader;
import com.smartlandanalysis.plantation.dto.ExplainablePlantResponseDTO;
import com.smartlandanalysis.plantation.engine.PlantationOptimizationEngine;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.repository.LandSegmentRepository;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds "explain" DTOs from persisted SuitabilityResult rows without re-running analysis.
 * This powers viewing/exporting historic results.
 */
@Service
public class StoredExplainabilityService {

    private final SuitabilityResultRepository suitabilityResultRepository;
    private final LandSegmentRepository landSegmentRepository;
    private final PlantDataLoader plantDataLoader;
    private final PlantationOptimizationEngine optimizationEngine;

    public StoredExplainabilityService(
            SuitabilityResultRepository suitabilityResultRepository,
            LandSegmentRepository landSegmentRepository,
            PlantDataLoader plantDataLoader,
            PlantationOptimizationEngine optimizationEngine) {
        this.suitabilityResultRepository = suitabilityResultRepository;
        this.landSegmentRepository = landSegmentRepository;
        this.plantDataLoader = plantDataLoader;
        this.optimizationEngine = optimizationEngine;
    }

    public List<ExplainablePlantResponseDTO> getStoredExplainablePlan(Long landPlotId) {
        List<SuitabilityResult> all = suitabilityResultRepository.findBySegmentLandPlotId(landPlotId);
        if (all.isEmpty()) {
            throw new CustomException("No stored analysis found for plot " + landPlotId + ".");
        }

        Map<String, List<SuitabilityResult>> byPlant = new HashMap<>();
        for (SuitabilityResult r : all) {
            byPlant.computeIfAbsent(r.getPlantName(), k -> new ArrayList<>()).add(r);
        }

        List<ExplainablePlantResponseDTO> out = new ArrayList<>();
        for (Map.Entry<String, List<SuitabilityResult>> e : byPlant.entrySet()) {
            out.add(buildForPlant(landPlotId, e.getKey(), e.getValue()));
        }

        out.sort((a, b) -> Double.compare(b.getAverageScore(), a.getAverageScore()));
        return out;
    }

    public ExplainablePlantResponseDTO getStoredExplainablePlanForPlant(Long landPlotId, String plantName) {
        List<SuitabilityResult> results =
                suitabilityResultRepository.findBySegmentLandPlotIdAndPlantName(landPlotId, plantName);
        if (results.isEmpty()) {
            throw new CustomException("No stored analysis found for plot " + landPlotId + " and plant '" + plantName + "'.");
        }

        return buildForPlant(landPlotId, plantName, results);
    }

    private ExplainablePlantResponseDTO buildForPlant(
            Long landPlotId,
            String plantName,
            List<SuitabilityResult> results) {

        PlantProfile plant = plantDataLoader.loadPlants().stream()
                .filter(p -> p.getName().equalsIgnoreCase(plantName))
                .findFirst()
                .orElseThrow(() -> new CustomException("Plant '" + plantName + "' not found in the plant database."));

        results.sort(Comparator.comparingInt(r -> r.getSegment().getSegmentIndex()));

        double avgScore = results.stream().mapToDouble(SuitabilityResult::getHybridScore).average().orElse(0.0);
        long feasibleCnt = results.stream().filter(SuitabilityResult::isEconomicallyFeasible).count();
        long infeasibleCnt = results.size() - feasibleCnt;
        double totalPlantableArea = 0;
        double totalEstimatedPlantCount = 0;
        double totalYield = 0;

        List<ExplainablePlantResponseDTO.SegmentFeasibilityDTO> map = results.stream()
                .map(r -> new ExplainablePlantResponseDTO.SegmentFeasibilityDTO(
                        r.getSegment().getId(),
                        r.getSegment().getSegmentIndex(),
                        r.getHybridScore(),
                        r.isEconomicallyFeasible(),
                        r.getInfeasibilityReason(),
                        r.getSegment().getRecommendationBlockReason()
                ))
                .toList();

        List<ExplainablePlantResponseDTO.SegmentYieldDTO> segmentYields = new ArrayList<>();
        for (SuitabilityResult r : results) {
            LandSegment segment = r.getSegment();
            double segmentAreaHa = (segment.getPlantableAreaHectares() != null
                    && segment.getPlantableAreaHectares() > 0
                    && segment.getPlantableAreaFraction() > 0)
                    ? segment.getPlantableAreaHectares() / segment.getPlantableAreaFraction()
                    : 0.0;
            double plantableAreaHa = r.isEconomicallyFeasible()
                    ? segmentAreaHa * segment.getPlantableAreaFraction()
                    : 0.0;
            double densityPlantsPerHa = optimizationEngine.calculateDensityForSlope(plant, segment.getSlope());
            double estimatedPlants = plantableAreaHa * densityPlantsPerHa;
            double segmentYield = !r.isEconomicallyFeasible() ? 0.0
                    : r.getYieldPerSegment() != null ? r.getYieldPerSegment()
                    : (plantableAreaHa > 0 && densityPlantsPerHa > 0
                            ? estimatedPlants * (Math.max(0.0, Math.min(100.0, r.getHybridScore())) / 100.0)
                            : 0.0);

            totalPlantableArea += plantableAreaHa;
            totalEstimatedPlantCount += estimatedPlants;
            totalYield += segmentYield;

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

        LocalDateTime latest = results.stream()
                .map(SuitabilityResult::getAnalysedAt)
                .max(Comparator.naturalOrder())
                .orElse(null);

        Map<String, Long> reasonCounts = new HashMap<>();
        results.stream()
                .map(SuitabilityResult::getInfeasibilityReason)
                .filter(v -> v != null && !v.isBlank())
                .forEach(r -> reasonCounts.put(r, reasonCounts.getOrDefault(r, 0L) + 1));

        List<String> topReasons = reasonCounts.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(3)
                .map(e -> e.getKey() + " (" + e.getValue() + ")")
                .toList();

        List<String> explanation = new ArrayList<>();
        explanation.add("Loaded from stored analysis results (no re-analysis executed)." + (latest != null ? " Last run: " + latest : ""));
        explanation.add("To recompute using the latest geo inputs, use Regenerate + Run Full Analysis.");
        if (!topReasons.isEmpty()) {
            explanation.add("Top infeasibility reasons: " + String.join("; ", topReasons));
        }

        return new ExplainablePlantResponseDTO(
                plant.getName(),
                avgScore,
                totalYield,
                totalPlantableArea,
                totalEstimatedPlantCount,
                explanation,
                map,
                segmentYields,
                (int) feasibleCnt,
                (int) infeasibleCnt
        );
    }
}
