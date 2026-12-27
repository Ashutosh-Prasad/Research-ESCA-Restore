package com.smartlandanalysis.plantation.dto;

import java.util.List;

/**
 * Response DTO for Mode 4: getOptimizedPlan.
 * Includes density, yield, spacing recommendations, and segment-level yield breakdown.
 */
public class OptimizedPlantResponseDTO {

    private final String plantName;
    private final double averageScore;
    private final double densityPlantsPerHectare;
    private final double yieldEstimate;
    private final double recommendedPlantSpacingMetres;
    private final double recommendedRowSpacingMetres;
    private final double totalPlantableArea;         // hectares
    private final double totalEstimatedPlantCount;   // plants across all segments
    private final List<SegmentYieldDTO> segmentYields; // per-segment breakdown

    public OptimizedPlantResponseDTO(String plantName, double averageScore,
                                     double densityPlantsPerHectare,
                                     double yieldEstimate,
                                     double recommendedPlantSpacingMetres,
                                     double recommendedRowSpacingMetres,
                                     double totalPlantableArea,
                                     double totalEstimatedPlantCount,
                                     List<SegmentYieldDTO> segmentYields) {
        this.plantName                       = plantName;
        this.averageScore                    = averageScore;
        this.densityPlantsPerHectare         = densityPlantsPerHectare;
        this.yieldEstimate                   = yieldEstimate;
        this.recommendedPlantSpacingMetres   = recommendedPlantSpacingMetres;
        this.recommendedRowSpacingMetres     = recommendedRowSpacingMetres;
        this.totalPlantableArea              = totalPlantableArea;
        this.totalEstimatedPlantCount        = totalEstimatedPlantCount;
        this.segmentYields                   = segmentYields;
    }

    public String getPlantName()                       { return plantName; }
    public double getAverageScore()                    { return averageScore; }
    public double getDensityPlantsPerHectare()         { return densityPlantsPerHectare; }
    public double getYieldEstimate()                   { return yieldEstimate; }
    public double getRecommendedPlantSpacingMetres()   { return recommendedPlantSpacingMetres; }
    public double getRecommendedRowSpacingMetres()     { return recommendedRowSpacingMetres; }
    public double getTotalPlantableArea()              { return totalPlantableArea; }
    public double getTotalEstimatedPlantCount()        { return totalEstimatedPlantCount; }
    public List<SegmentYieldDTO> getSegmentYields()    { return segmentYields; }

    // ─── Inner record for per-segment yield ──────────────────────────────────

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
