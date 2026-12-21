package com.smartlandanalysis.dto;

/**
 * Response DTO for a single land segment.
 *
 * Step 2 addition: crossValidationFlag
 *   Exposed to the frontend so segments with uncertain geo-data can display
 *   a warning badge in the Analyse screen's segment list.
 */
public class LandSegmentResponseDTO {

    private final Long    id;
    private final int     segmentIndex;
    private final double  segmentLat;
    private final double  segmentLng;
    private final double  elevation;
    private final double  slope;
    private final String  soilType;
    private final double  rainfall;
    private final double  temperature;
    private final double  vegetationIndex;
    private final String  landUseType;
    private final String  terrainHazardReason;
    private final double  dataConfidence;
    private final boolean terrainHazard;
    private final String  surfaceType;
    private final String  dataOrigin;
    private final int     reliabilityScore;
    private final String  reliabilityLevel;
    private final java.util.List<String> reliabilityFactors;
    private final Double  imperviousScore;
    private final Double  plantableProbability;
    private final String  nonPlantableReason;
    private final String  recommendationBlockReason;
    private final boolean recommendationBlocked;
    private final double  plantableAreaFraction;
    private final Double  plantableAreaHectares;
    private final String  nodePointsJson;
    private final String  hazardVerificationSource;
    private final String  provenanceMetadataJson;
    private final Boolean externalFloodProne;
    private final Boolean externalLandslideProne;
    private final boolean crossValidationFlag;   // Step 2
    private final Double  nasaRainfallMm;
    private final Double  nasaTemperatureC;
    private final Double  crossValidationRainDiffMm;
    private final Double  crossValidationTempDiffC;
    private final Long    landPlotId;

    public LandSegmentResponseDTO(Long id, int segmentIndex,
                                   double segmentLat, double segmentLng,
                                   double elevation, double slope,
                                   String soilType, double rainfall,
                                   double temperature, double vegetationIndex,
                                   String landUseType,
                                   String terrainHazardReason,
                                   double dataConfidence, boolean terrainHazard,
                                   String surfaceType,
                                   String dataOrigin,
                                   int reliabilityScore,
                                   String reliabilityLevel,
                                   java.util.List<String> reliabilityFactors,
                                   Double imperviousScore,
                                   Double plantableProbability,
                                   String nonPlantableReason,
                                   String recommendationBlockReason,
                                   boolean recommendationBlocked,
                                   double plantableAreaFraction,
                                   Double plantableAreaHectares,
                                   String nodePointsJson,
                                   String hazardVerificationSource,
                                   String provenanceMetadataJson,
                                   Boolean externalFloodProne,
                                   Boolean externalLandslideProne,
                                   boolean crossValidationFlag,
                                   Double nasaRainfallMm,
                                   Double nasaTemperatureC,
                                   Double crossValidationRainDiffMm,
                                   Double crossValidationTempDiffC,
                                   Long landPlotId) {
        this.id                  = id;
        this.segmentIndex        = segmentIndex;
        this.segmentLat          = segmentLat;
        this.segmentLng          = segmentLng;
        this.elevation           = elevation;
        this.slope               = slope;
        this.soilType            = soilType;
        this.rainfall            = rainfall;
        this.temperature         = temperature;
        this.vegetationIndex     = vegetationIndex;
        this.landUseType         = landUseType;
        this.terrainHazardReason = terrainHazardReason;
        this.dataConfidence      = dataConfidence;
        this.terrainHazard       = terrainHazard;
        this.surfaceType         = surfaceType;
        this.dataOrigin          = dataOrigin;
        this.reliabilityScore    = reliabilityScore;
        this.reliabilityLevel    = reliabilityLevel;
        this.reliabilityFactors  = reliabilityFactors;
        this.imperviousScore     = imperviousScore;
        this.plantableProbability = plantableProbability;
        this.nonPlantableReason  = nonPlantableReason;
        this.recommendationBlockReason = recommendationBlockReason;
        this.recommendationBlocked = recommendationBlocked;
        this.plantableAreaFraction = plantableAreaFraction;
        this.plantableAreaHectares = plantableAreaHectares;
        this.nodePointsJson      = nodePointsJson;
        this.hazardVerificationSource = hazardVerificationSource;
        this.provenanceMetadataJson = provenanceMetadataJson;
        this.externalFloodProne  = externalFloodProne;
        this.externalLandslideProne = externalLandslideProne;
        this.crossValidationFlag = crossValidationFlag;
        this.nasaRainfallMm      = nasaRainfallMm;
        this.nasaTemperatureC    = nasaTemperatureC;
        this.crossValidationRainDiffMm = crossValidationRainDiffMm;
        this.crossValidationTempDiffC  = crossValidationTempDiffC;
        this.landPlotId          = landPlotId;
    }

    public Long    getId()                  { return id; }
    public int     getSegmentIndex()        { return segmentIndex; }
    public double  getSegmentLat()          { return segmentLat; }
    public double  getSegmentLng()          { return segmentLng; }
    public double  getElevation()           { return elevation; }
    public double  getSlope()               { return slope; }
    public String  getSoilType()            { return soilType; }
    public double  getRainfall()            { return rainfall; }
    public double  getTemperature()         { return temperature; }
    public double  getVegetationIndex()     { return vegetationIndex; }
    public String  getLandUseType()         { return landUseType; }
    public String  getTerrainHazardReason() { return terrainHazardReason; }
    public double  getDataConfidence()      { return dataConfidence; }
    public boolean isTerrainHazard()        { return terrainHazard; }
    public String  getSurfaceType()         { return surfaceType; }
    public String  getDataOrigin()          { return dataOrigin; }
    public int     getReliabilityScore()    { return reliabilityScore; }
    public String  getReliabilityLevel()    { return reliabilityLevel; }
    public java.util.List<String> getReliabilityFactors() { return reliabilityFactors; }
    public Double  getImperviousScore()     { return imperviousScore; }
    public Double  getPlantableProbability(){ return plantableProbability; }
    public String  getNonPlantableReason()  { return nonPlantableReason; }
    public String getRecommendationBlockReason() { return recommendationBlockReason; }
    public boolean isRecommendationBlocked() { return recommendationBlocked; }
    public double  getPlantableAreaFraction(){ return plantableAreaFraction; }
    public Double  getPlantableAreaHectares(){ return plantableAreaHectares; }
    public String  getNodePointsJson()      { return nodePointsJson; }
    public String  getHazardVerificationSource() { return hazardVerificationSource; }
    public String  getProvenanceMetadataJson() { return provenanceMetadataJson; }
    public Boolean getExternalFloodProne()  { return externalFloodProne; }
    public Boolean getExternalLandslideProne() { return externalLandslideProne; }
    public boolean isCrossValidationFlag()  { return crossValidationFlag; }
    public Double  getNasaRainfallMm()      { return nasaRainfallMm; }
    public Double  getNasaTemperatureC()    { return nasaTemperatureC; }
    public Double  getCrossValidationRainDiffMm() { return crossValidationRainDiffMm; }
    public Double  getCrossValidationTempDiffC()  { return crossValidationTempDiffC; }
    public Long    getLandPlotId()          { return landPlotId; }
}
