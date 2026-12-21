package com.smartlandanalysis.dto;

import java.time.LocalDateTime;

/**
 * Response DTO for a persisted suitability result.
 * Returned by SuitabilityService when reading stored analysis results.
 */
public class SuitabilityResponseDTO {

    private final Long          id;
    private final Long          segmentId;
    private final int           segmentIndex;
    private final String        plantName;
    private final double        ruleScore;
    private final double        mlScore;
    private final double        hybridScore;
    private final int           clusterId;
    private final boolean       economicallyFeasible;
    private final String        infeasibilityReason;
    private final LocalDateTime analysedAt;

    public SuitabilityResponseDTO(Long id, Long segmentId, int segmentIndex,
                                   String plantName, double ruleScore,
                                   double mlScore, double hybridScore,
                                   int clusterId, boolean economicallyFeasible,
                                   String infeasibilityReason,
                                   LocalDateTime analysedAt) {
        this.id                   = id;
        this.segmentId            = segmentId;
        this.segmentIndex         = segmentIndex;
        this.plantName            = plantName;
        this.ruleScore            = ruleScore;
        this.mlScore              = mlScore;
        this.hybridScore          = hybridScore;
        this.clusterId            = clusterId;
        this.economicallyFeasible = economicallyFeasible;
        this.infeasibilityReason  = infeasibilityReason;
        this.analysedAt           = analysedAt;
    }

    public Long          getId()                   { return id; }
    public Long          getSegmentId()            { return segmentId; }
    public int           getSegmentIndex()         { return segmentIndex; }
    public String        getPlantName()            { return plantName; }
    public double        getRuleScore()            { return ruleScore; }
    public double        getMlScore()              { return mlScore; }
    public double        getHybridScore()          { return hybridScore; }
    public int           getClusterId()            { return clusterId; }
    public boolean       isEconomicallyFeasible()  { return economicallyFeasible; }
    public String        getInfeasibilityReason()  { return infeasibilityReason; }
    public LocalDateTime getAnalysedAt()           { return analysedAt; }
}
