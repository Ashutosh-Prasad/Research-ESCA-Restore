package com.smartlandanalysis.plantation.dto;

/**
 * DTO for per-segment yield and planting information.
 * Includes both suitability score and yield estimate.
 */
public class SegmentYieldResponseDTO {

    private final long segmentId;
    private final int segmentIndex;
    private final double latitude;
    private final double longitude;
    private final double hybridScore;
    private final double plantableAreaFraction;    // 0–1, portion of segment that is plantable
    private final double plantableAreaHectares;    // actual hectares available for planting
    private final double densityPlantsPerHectare;  // plants/ha based on spacing
    private final double yieldPerSegment;          // kg or equivalent
    private final double estimatedPlantCount;      // total plants that fit in segment
    private final boolean feasible;
    private final String infeasibilityReason;

    public SegmentYieldResponseDTO(
            long segmentId,
            int segmentIndex,
            double latitude,
            double longitude,
            double hybridScore,
            double plantableAreaFraction,
            double plantableAreaHectares,
            double densityPlantsPerHectare,
            double yieldPerSegment,
            double estimatedPlantCount,
            boolean feasible,
            String infeasibilityReason) {
        this.segmentId = segmentId;
        this.segmentIndex = segmentIndex;
        this.latitude = latitude;
        this.longitude = longitude;
        this.hybridScore = hybridScore;
        this.plantableAreaFraction = plantableAreaFraction;
        this.plantableAreaHectares = plantableAreaHectares;
        this.densityPlantsPerHectare = densityPlantsPerHectare;
        this.yieldPerSegment = yieldPerSegment;
        this.estimatedPlantCount = estimatedPlantCount;
        this.feasible = feasible;
        this.infeasibilityReason = infeasibilityReason;
    }

    public long getSegmentId()                     { return segmentId; }
    public int getSegmentIndex()                   { return segmentIndex; }
    public double getLatitude()                    { return latitude; }
    public double getLongitude()                   { return longitude; }
    public double getHybridScore()                 { return hybridScore; }
    public double getPlantableAreaFraction()       { return plantableAreaFraction; }
    public double getPlantableAreaHectares()       { return plantableAreaHectares; }
    public double getDensityPlantsPerHectare()     { return densityPlantsPerHectare; }
    public double getYieldPerSegment()             { return yieldPerSegment; }
    public double getEstimatedPlantCount()         { return estimatedPlantCount; }
    public boolean isFeasible()                    { return feasible; }
    public String getInfeasibilityReason()         { return infeasibilityReason; }
}
