package com.smartlandanalysis.plantation.dto;

import java.util.List;

/**
 * Response DTO for Mode 2: recommendPlants.
 * Returns the top-3 ranked plants for each segment.
 */
public class PlantRecommendationResponseDTO {

    private final Long               segmentId;
    private final int                segmentIndex;
    private final List<RankedPlant>  recommendedPlants;

    public PlantRecommendationResponseDTO(Long segmentId, int segmentIndex,
                                          List<RankedPlant> recommendedPlants) {
        this.segmentId         = segmentId;
        this.segmentIndex      = segmentIndex;
        this.recommendedPlants = recommendedPlants;
    }

    public Long              getSegmentId()        { return segmentId; }
    public int               getSegmentIndex()     { return segmentIndex; }
    public List<RankedPlant> getRecommendedPlants(){ return recommendedPlants; }

    // ─── Inner record ─────────────────────────────────────────────────────────

    public record RankedPlant(String plantName, double score) {}
}
