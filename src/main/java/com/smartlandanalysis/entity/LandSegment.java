package com.smartlandanalysis.entity;

import jakarta.persistence.*;

/**
 * Persisted land segment — one cell of the adaptive segmentation grid.
 *
 * Key geographic and provenance fields:
 *   - segmentLat / segmentLng  : actual geo-coordinate of the cell centre
 *   - dataConfidence           : 0–1 quality factor from GeoDataService
 *   - terrainHazard            : flood/landslide risk flag from GeoDataService
 *   - elevationMetres          : renamed from 'elevation' for clarity
 *   - segmentIndex             : row-major ordering index within the grid
 */
@Entity
@Table(name = "land_segments")
public class LandSegment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ── Grid position ───────────────────────────────────────────────────────

    /** Row-major index (0-based) within the parent plot's segment grid. */
    @Column(name = "segment_index", nullable = false)
    private int segmentIndex;

    /** Geographic coordinate of this segment's centre point. */
    @Column(name = "segment_lat")
    private double segmentLat;

    @Column(name = "segment_lng")
    private double segmentLng;

    // ── Environmental attributes ────────────────────────────────────────────

    @Column(name = "elevation_metres")
    private double elevation;

    private double slope;

    @Column(name = "soil_type")
    private String soilType;

    /** Annual rainfall in millimetres. */
    private double rainfall;

    /** Mean annual temperature in Celsius. */
    private double temperature;

    /** NDVI proxy value (0–1). */
    @Column(name = "vegetation_index")
    private double vegetationIndex;

    /**
     * Best-effort land-use classification (optional).
     * Used for display and (optionally) feasibility checks.
     */
    @Column(name = "land_use_type")
    private String landUseType = "UNKNOWN";

    // ── Quality / risk metadata ─────────────────────────────────────────────

    /**
     * Data confidence factor (0–1).
     * Reduced when geo-data was imputed or API calls failed.
     * Used by HybridScoringEngine and EconomicFeasibilityEngine.
     */
    @Column(name = "data_confidence")
    private double dataConfidence = 1.0;

    /**
     * True when GeoDataService detected a terrain hazard (flood, landslide)
     * for this segment's coordinate.
     */
    @Column(name = "terrain_hazard")
    private boolean terrainHazard = false;

    /**
     * Step 2: Cross-validation flag.
     * True when two independent climate data sources (Open-Meteo + NASA POWER)
     * disagreed beyond acceptable thresholds for this segment's coordinate.
     * Indicates uncertain geo-data — shown as a warning badge in the UI.
     */
    @Column(name = "cross_validation_flag")
    private boolean crossValidationFlag = false;

    // â”€â”€ Cross-verification metrics (optional) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    @Column(name = "nasa_rainfall_mm")
    private Double nasaRainfallMm;

    @Column(name = "nasa_temperature_c")
    private Double nasaTemperatureC;

    @Column(name = "cv_rain_diff_mm")
    private Double crossValidationRainDiffMm;

    @Column(name = "cv_temp_diff_c")
    private Double crossValidationTempDiffC;

    @Column(name = "terrain_hazard_reason", columnDefinition = "TEXT")
    private String terrainHazardReason;

    // ── Surface / plantability (best-effort) ───────────────────────────────

    @Column(name = "surface_type")
    private String surfaceType = "UNKNOWN";

    @Column(name = "data_origin")
    private String dataOrigin = "UNKNOWN";

    @Column(name = "impervious_score")
    private Double imperviousScore;

    @Column(name = "plantable_probability")
    private Double plantableProbability;

    @Column(name = "non_plantable_reason", columnDefinition = "TEXT")
    private String nonPlantableReason;

    @Column(name = "recommendation_blocked")
    private Boolean recommendationBlocked = false;

    @Column(name = "recommendation_block_reason", columnDefinition = "TEXT")
    private String recommendationBlockReason;

    @Column(name = "hazard_verification_source")
    private String hazardVerificationSource;

    @Column(name = "provenance_metadata_json", columnDefinition = "TEXT")
    private String provenanceMetadataJson;

    @Column(name = "external_flood_prone")
    private Boolean externalFloodProne;

    @Column(name = "external_landslide_prone")
    private Boolean externalLandslideProne;

    // ── Plantable area / yield ──────────────────────────────────────────────
    /**
     * Fraction of this segment that is actually plantable (0–1).
     * E.g., 0.85 means 85% of segment is PLANTABLE, 15% is concrete/water/etc.
     * Calculated from surface classification and imperviousness score.
     */
    @Column(name = "plantable_area_fraction")
    private double plantableAreaFraction = 1.0;

    /**
     * Actual hectares of plantable area within this segment.
     * = (segment_area_ha) × (plantable_area_fraction)
     */
    @Column(name = "plantable_area_hectares")
    private Double plantableAreaHectares;

    /**
     * JSON array of planting node points (lat,lng,priority) for optimal positioning.
     * Used for visualization on map and spacing recommendations.
     */
    @Column(name = "node_points_json", columnDefinition = "TEXT")
    private String nodePointsJson;

    // ── Segment generation/versioning ───────────────────────────────────────
    @Column(name = "generation")
    private int generation = 0;

    @Column(name = "active")
    private boolean active = true;

    // ── Relationships ───────────────────────────────────────────────────────

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "land_plot_id", nullable = false)
    private LandPlot landPlot;

    // ── Getters / Setters ───────────────────────────────────────────────────

    public Long getId()                              { return id; }
    public void setId(Long id)                       { this.id = id; }
    public int getSegmentIndex()                     { return segmentIndex; }
    public void setSegmentIndex(int i)               { this.segmentIndex = i; }
    public double getSegmentLat()                    { return segmentLat; }
    public void setSegmentLat(double v)              { this.segmentLat = v; }
    public double getSegmentLng()                    { return segmentLng; }
    public void setSegmentLng(double v)              { this.segmentLng = v; }
    public double getElevation()                     { return elevation; }
    public void setElevation(double v)               { this.elevation = v; }
    public double getSlope()                         { return slope; }
    public void setSlope(double v)                   { this.slope = v; }
    public String getSoilType()                      { return soilType; }
    public void setSoilType(String v)                { this.soilType = v; }
    public double getRainfall()                      { return rainfall; }
    public void setRainfall(double v)                { this.rainfall = v; }
    public double getTemperature()                   { return temperature; }
    public void setTemperature(double v)             { this.temperature = v; }
    public double getVegetationIndex()               { return vegetationIndex; }
    public void setVegetationIndex(double v)         { this.vegetationIndex = v; }
    public String getLandUseType()                   { return landUseType; }
    public void setLandUseType(String v)             { this.landUseType = v; }
    public double getDataConfidence()                { return dataConfidence; }
    public void setDataConfidence(double v)          { this.dataConfidence = v; }
    public boolean isTerrainHazard()                 { return terrainHazard; }
    public void setTerrainHazard(boolean v)          { this.terrainHazard = v; }
    public boolean isCrossValidationFlag()           { return crossValidationFlag; }
    public void setCrossValidationFlag(boolean v)    { this.crossValidationFlag = v; }
    public Double getNasaRainfallMm()                { return nasaRainfallMm; }
    public void setNasaRainfallMm(Double v)          { this.nasaRainfallMm = v; }
    public Double getNasaTemperatureC()              { return nasaTemperatureC; }
    public void setNasaTemperatureC(Double v)        { this.nasaTemperatureC = v; }
    public Double getCrossValidationRainDiffMm()     { return crossValidationRainDiffMm; }
    public void setCrossValidationRainDiffMm(Double v){ this.crossValidationRainDiffMm = v; }
    public Double getCrossValidationTempDiffC()      { return crossValidationTempDiffC; }
    public void setCrossValidationTempDiffC(Double v){ this.crossValidationTempDiffC = v; }
    public String getTerrainHazardReason()           { return terrainHazardReason; }
    public void setTerrainHazardReason(String v)     { this.terrainHazardReason = v; }

    public String getSurfaceType()                   { return surfaceType; }
    public void setSurfaceType(String v)             { this.surfaceType = v; }
    public String getDataOrigin()                    { return dataOrigin; }
    public void setDataOrigin(String v)              { this.dataOrigin = v; }

    public Double getImperviousScore()               { return imperviousScore; }
    public void setImperviousScore(Double v)         { this.imperviousScore = v; }

    public Double getPlantableProbability()          { return plantableProbability; }
    public void setPlantableProbability(Double v)    { this.plantableProbability = v; }

    public String getNonPlantableReason()            { return nonPlantableReason; }
    public void setNonPlantableReason(String v)      { this.nonPlantableReason = v; }

    public boolean isRecommendationBlocked()         { return recommendationBlocked != null && recommendationBlocked; }
    public void setRecommendationBlocked(boolean v)  { this.recommendationBlocked = v; }
    public void setRecommendationBlocked(Boolean v)  { this.recommendationBlocked = v; }

    public String getRecommendationBlockReason()     { return recommendationBlockReason; }
    public void setRecommendationBlockReason(String v) { this.recommendationBlockReason = v; }

    public String getHazardVerificationSource()      { return hazardVerificationSource; }
    public void setHazardVerificationSource(String v){ this.hazardVerificationSource = v; }

    public String getProvenanceMetadataJson()        { return provenanceMetadataJson; }
    public void setProvenanceMetadataJson(String v)  { this.provenanceMetadataJson = v; }

    public Boolean getExternalFloodProne()           { return externalFloodProne; }
    public void setExternalFloodProne(Boolean v)     { this.externalFloodProne = v; }

    public Boolean getExternalLandslideProne()       { return externalLandslideProne; }
    public void setExternalLandslideProne(Boolean v) { this.externalLandslideProne = v; }

    public double getPlantableAreaFraction()        { return plantableAreaFraction; }
    public void setPlantableAreaFraction(double v)  { this.plantableAreaFraction = v; }

    public Double getPlantableAreaHectares()        { return plantableAreaHectares; }
    public void setPlantableAreaHectares(Double v)  { this.plantableAreaHectares = v; }

    public String getNodePointsJson()               { return nodePointsJson; }
    public void setNodePointsJson(String v)         { this.nodePointsJson = v; }

    public int getGeneration()                       { return generation; }
    public void setGeneration(int v)                 { this.generation = v; }

    public boolean isActive()                        { return active; }
    public void setActive(boolean v)                 { this.active = v; }
    public LandPlot getLandPlot()                    { return landPlot; }
    public void setLandPlot(LandPlot landPlot)       { this.landPlot = landPlot; }
}
