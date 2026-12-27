package com.smartlandanalysis.entity;

import jakarta.persistence.*;

/**
 * Persisted suitability analysis result for a single segment.
 * Stores both the raw scores and the final feasibility decision
 * so results can be retrieved without re-running the analysis.
 */
@Entity
@Table(name = "suitability_results")
public class SuitabilityResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The land segment this result belongs to. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "segment_id", nullable = false)
    private LandSegment segment;

    /** Name of the plant profile evaluated. */
    @Column(name = "plant_name")
    private String plantName;

    /** Rule-based score component (0–100). */
    @Column(name = "rule_score")
    private double ruleScore;

    /** ML model score component (0–100). */
    @Column(name = "ml_score")
    private double mlScore;

    /** Final hybrid score after confidence penalty (0–100). */
    @Column(name = "hybrid_score")
    private double hybridScore;

    /** De Martonne/terrain ecoclimatic regime ID (0–3; -1 if unassigned/blocked). */
    @Column(name = "cluster_id")
    private int clusterId;

    /** Whether this segment is economically feasible for planting. */
    @Column(name = "economically_feasible")
    private boolean economicallyFeasible;

    /** Human-readable reason if infeasible; null if feasible. */
    @Column(name = "infeasibility_reason", columnDefinition = "TEXT")
    private String infeasibilityReason;

    /** Expected surviving stem count (backward-compatible column name; not calibrated harvest kg). */
    @Column(name = "yield_per_segment")
    private Double yieldPerSegment;

    /**
     * Plantable area fraction for this segment (0–1).
     * Used to calculate actual harvest from segment.
     */
    @Column(name = "segment_plantable_fraction")
    private Double segmentPlantableFraction;

    /**
     * Estimated plant count for this segment based on recommended spacing.
     * = plantableAreaHectares × densityPlantsPerHectare
     */
    @Column(name = "estimated_plant_count")
    private Double estimatedPlantCount;

    /** Timestamp of analysis run. */
    @Column(name = "analysed_at")
    private java.time.LocalDateTime analysedAt;

    @PrePersist
    private void onAnalyse() { this.analysedAt = java.time.LocalDateTime.now(); }

    // ── Getters / Setters ───────────────────────────────────────────────────

    public Long getId()                                  { return id; }
    public LandSegment getSegment()                      { return segment; }
    public void setSegment(LandSegment s)                { this.segment = s; }
    public String getPlantName()                         { return plantName; }
    public void setPlantName(String v)                   { this.plantName = v; }
    public double getRuleScore()                         { return ruleScore; }
    public void setRuleScore(double v)                   { this.ruleScore = v; }
    public double getMlScore()                           { return mlScore; }
    public void setMlScore(double v)                     { this.mlScore = v; }
    public double getHybridScore()                       { return hybridScore; }
    public void setHybridScore(double v)                 { this.hybridScore = v; }
    public int getClusterId()                            { return clusterId; }
    public void setClusterId(int v)                      { this.clusterId = v; }
    public boolean isEconomicallyFeasible()              { return economicallyFeasible; }
    public void setEconomicallyFeasible(boolean v)       { this.economicallyFeasible = v; }
    public String getInfeasibilityReason()               { return infeasibilityReason; }
    public void setInfeasibilityReason(String v)         { this.infeasibilityReason = v; }
    public java.time.LocalDateTime getAnalysedAt()       { return analysedAt; }
    public void setAnalysedAt(java.time.LocalDateTime v)  { this.analysedAt = v; }
    public Double getYieldPerSegment()                  { return yieldPerSegment; }
    public void setYieldPerSegment(Double v)            { this.yieldPerSegment = v; }

    public Double getSegmentPlantableFraction()         { return segmentPlantableFraction; }
    public void setSegmentPlantableFraction(Double v)   { this.segmentPlantableFraction = v; }

    public Double getEstimatedPlantCount()              { return estimatedPlantCount; }
    public void setEstimatedPlantCount(Double v)        { this.estimatedPlantCount = v; }}
