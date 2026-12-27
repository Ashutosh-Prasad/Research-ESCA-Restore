package com.smartlandanalysis.plantation.dto;

import java.util.List;

/**
 * Response DTO for Mode 1: evaluatePlant.
 * Includes calibrated ESCA-Restore Beta-Binomial survival bounds, AOA index, and 3-way decision when available.
 */
public class PlantEvaluationResponseDTO {

    private final Long         segmentId;
    private final int          segmentIndex;
    private final double       hybridScore;
    private final double       ruleScore;
    private final double       mlScore;
    private final int          clusterId;
    private final boolean      suitable;
    private final String       infeasibilityReason;
    private final List<String> segmentExplanation;
    private final Double       conformal90Lower;
    private final Double       conformal90Upper;
    private final Double       aoaDissimilarityIndex;
    private final Boolean      insideAoa;
    private final String       threeWayDecision;

    public PlantEvaluationResponseDTO(Long segmentId, int segmentIndex,
                                      double hybridScore, double ruleScore,
                                      double mlScore, int clusterId,
                                      boolean suitable, String infeasibilityReason,
                                      List<String> segmentExplanation) {
        this(segmentId, segmentIndex, hybridScore, ruleScore, mlScore, clusterId,
                suitable, infeasibilityReason, segmentExplanation,
                null, null, null, null, null);
    }

    public PlantEvaluationResponseDTO(Long segmentId, int segmentIndex,
                                      double hybridScore, double ruleScore,
                                      double mlScore, int clusterId,
                                      boolean suitable, String infeasibilityReason,
                                      List<String> segmentExplanation,
                                      Double conformal90Lower, Double conformal90Upper,
                                      Double aoaDissimilarityIndex, Boolean insideAoa,
                                      String threeWayDecision) {
        this.segmentId             = segmentId;
        this.segmentIndex          = segmentIndex;
        this.hybridScore           = hybridScore;
        this.ruleScore             = ruleScore;
        this.mlScore               = mlScore;
        this.clusterId             = clusterId;
        this.suitable              = suitable;
        this.infeasibilityReason   = infeasibilityReason;
        this.segmentExplanation    = segmentExplanation;
        this.conformal90Lower      = conformal90Lower;
        this.conformal90Upper      = conformal90Upper;
        this.aoaDissimilarityIndex = aoaDissimilarityIndex;
        this.insideAoa             = insideAoa;
        this.threeWayDecision      = threeWayDecision;
    }

    public Long         getSegmentId()             { return segmentId; }
    public int          getSegmentIndex()          { return segmentIndex; }
    public double       getHybridScore()           { return hybridScore; }
    public double       getRuleScore()             { return ruleScore; }
    public double       getMlScore()               { return mlScore; }
    public int          getClusterId()             { return clusterId; }
    public boolean      isSuitable()               { return suitable; }
    public String       getInfeasibilityReason()   { return infeasibilityReason; }
    public List<String> getSegmentExplanation()    { return segmentExplanation; }
    public Double       getConformal90Lower()      { return conformal90Lower; }
    public Double       getConformal90Upper()      { return conformal90Upper; }
    public Double       getAoaDissimilarityIndex() { return aoaDissimilarityIndex; }
    public Boolean      getInsideAoa()             { return insideAoa; }
    public String       getThreeWayDecision()      { return threeWayDecision; }
}
