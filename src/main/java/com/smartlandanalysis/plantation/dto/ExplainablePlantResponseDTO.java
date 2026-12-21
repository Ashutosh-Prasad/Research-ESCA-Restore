package com.smartlandanalysis.plantation.dto;

import java.util.List;

/**
 * Response DTO for Mode 5: getExplainablePlan.
 *
 * The most comprehensive response type — includes:
 *   - Aggregated natural-language explanation
 *   - Per-segment feasibility map (which segments to plant on vs avoid)
 *   - Per-segment yield breakdown (plantable area, density, yield estimate)
 *   - Summary counts of feasible vs infeasible segments & total yield
 */
public class ExplainablePlantResponseDTO {

    private final String                        plantName;
    private final double                        averageScore;
    private final double                        yieldEstimate;
    private final double                        totalPlantableArea;         // hectares
    private final double                        totalEstimatedPlantCount;   // plants
    private final List<String>                  aggregatedExplanation;
    private final List<SegmentFeasibilityDTO>   segmentFeasibilityMap;
    private final List<SegmentYieldDTO>         segmentYieldMap;
    private final int                           feasibleSegmentCount;
    private final int                           infeasibleSegmentCount;

    public ExplainablePlantResponseDTO(String plantName, double averageScore,
                                       double yieldEstimate,
                                       double totalPlantableArea,
                                       double totalEstimatedPlantCount,
                                       List<String> aggregatedExplanation,
                                       List<SegmentFeasibilityDTO> segmentFeasibilityMap,
                                       List<SegmentYieldDTO> segmentYieldMap,
                                       int feasibleSegmentCount,
                                       int infeasibleSegmentCount) {
        this.plantName                   = plantName;
        this.averageScore                = averageScore;
        this.yieldEstimate               = yieldEstimate;
        this.totalPlantableArea          = totalPlantableArea;
        this.totalEstimatedPlantCount    = totalEstimatedPlantCount;
        this.aggregatedExplanation       = aggregatedExplanation;
        this.segmentFeasibilityMap       = segmentFeasibilityMap;
        this.segmentYieldMap             = segmentYieldMap;
        this.feasibleSegmentCount        = feasibleSegmentCount;
        this.infeasibleSegmentCount      = infeasibleSegmentCount;
    }

    public String                        getPlantName()              { return plantName; }
    public double                        getAverageScore()           { return averageScore; }
    public double                        getYieldEstimate()          { return yieldEstimate; }
    public double                        getTotalPlantableArea()     { return totalPlantableArea; }
    public double                        getTotalEstimatedPlantCount(){ return totalEstimatedPlantCount; }
    public List<String>                  getAggregatedExplanation()  { return aggregatedExplanation; }
    public List<SegmentFeasibilityDTO>   getSegmentFeasibilityMap()  { return segmentFeasibilityMap; }
    public List<SegmentYieldDTO>         getSegmentYieldMap()        { return segmentYieldMap; }
    public int                           getFeasibleSegmentCount()   { return feasibleSegmentCount; }
    public int                           getInfeasibleSegmentCount() { return infeasibleSegmentCount; }

    // ─── Inner record for per-segment feasibility ─────────────────────────────

    public record SegmentFeasibilityDTO(
            Long    segmentId,
            int     segmentIndex,
            double  hybridScore,
            boolean feasible,
            String  reason,        // null if feasible
            String  recommendationBlockReason,
            Double  conformal90Lower,
            Double  conformal90Upper,
            Double  aoaDissimilarityIndex,
            Boolean insideAoa,
            String  threeWayDecision
    ) {
        public SegmentFeasibilityDTO(
                Long segmentId,
                int segmentIndex,
                double hybridScore,
                boolean feasible,
                String reason,
                String recommendationBlockReason) {
            this(segmentId, segmentIndex, hybridScore, feasible, reason,
                    recommendationBlockReason, null, null, null, null, null);
        }
    }

    // ─── Inner record for per-segment yield ────────────────────────────────────

    public record SegmentYieldDTO(
            Long    segmentId,
            int     segmentIndex,
            double  latitude,
            double  longitude,
            double  plantableAreaFraction,      // 0–1
            double  plantableAreaHectares,      // actual ha
            double  densityPlantsPerHectare,    // plants/ha
            double  yieldPerSegment,            // kg or equivalent
            double  estimatedPlantCount         // total plants
    ) {}
}
