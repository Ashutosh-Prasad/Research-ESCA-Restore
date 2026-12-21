package com.smartlandanalysis.plantation.dto;

/**
 * Response DTO for Mode 3: getGlobalRanking.
 * Ranks all plants by a global score that combines average suitability
 * with feasibility coverage across the entire land plot.
 */
public class GlobalPlantRankingDTO {

    private final String plantName;
    private final double averageHybridScore;  // simple avg across segments (0–100)
    private final double globalScore;         // weighted: 80% avg + 20% feasibility
    private final int    feasibleSegments;
    private final int    totalSegments;

    public GlobalPlantRankingDTO(String plantName, double averageHybridScore,
                                  double globalScore, int feasibleSegments,
                                  int totalSegments) {
        this.plantName           = plantName;
        this.averageHybridScore  = averageHybridScore;
        this.globalScore         = globalScore;
        this.feasibleSegments    = feasibleSegments;
        this.totalSegments       = totalSegments;
    }

    public String getPlantName()          { return plantName; }
    public double getAverageHybridScore() { return averageHybridScore; }
    public double getGlobalScore()        { return globalScore; }
    public int    getFeasibleSegments()   { return feasibleSegments; }
    public int    getTotalSegments()      { return totalSegments; }

    public double getFeasibilityRatio() {
        return totalSegments > 0 ? (double) feasibleSegments / totalSegments : 0;
    }
}
