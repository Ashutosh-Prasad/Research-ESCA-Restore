package com.smartlandanalysis.geo.model;

/**
 * Normalised bundle of geo-environmental attributes fetched for one coordinate.
 *
 * Step 2 addition: crossValidationFlag
 *   Set true when NASA POWER and Open-Meteo disagree beyond tolerance thresholds.
 *   Surfaces in the UI as a warning badge on affected segments.
 *   Does NOT block analysis — it informs the user that data quality is uncertain.
 */
public class RawGeoData {

    private final GeoCoordinate coordinate;

    // Terrain
    private final double elevationMetres;
    private final double slopeDegrees;

    // Soil
    private final String soilType;
    private final double soilOrganicCarbon;

    // Climate
    private final double annualRainfallMm;
    private final double meanTemperatureCelsius;

    // Vegetation
    private final double ndviProxy;

    // Land use (optional; "UNKNOWN" when unavailable)
    private final String landUseType;

    // Risk & Quality
    private final boolean terrainHazard;
    private final double  dataConfidence;
    private final String  terrainHazardReason;

    // Surface / plantability (best-effort)
    private final String  surfaceType;            // PLANTABLE / WATER / ROAD / BUILDING / URBAN / UNKNOWN
    private final Double  imperviousScore;        // 0..1 (higher = more built-up)
    private final Double  plantableProbability;   // 0..1
    private final String  nonPlantableReason;

    // Hazard verification metadata (best-effort)
    private final String  hazardVerificationSource;
    private final Boolean externalFloodProne;
    private final Boolean externalLandslideProne;

    // ── Step 2: Cross-validation ─────────────────────────────────────────────
    /** True when two independent climate sources disagree beyond threshold. */
    private final boolean crossValidationFlag;
    private final Double  nasaAnnualRainfallMm;
    private final Double  nasaMeanTemperatureCelsius;
    private final Double  crossValidationRainDiffMm;
    private final Double  crossValidationTempDiffC;

    /** Origin of this record: REAL, MOCK, or UNKNOWN. */
    private final String dataOrigin;

    /** Machine-readable provenance metadata for the live validation sources used. */
    private final String provenanceMetadataJson;

    // ── Full constructor (with cross-validation flag) ────────────────────────
    public RawGeoData(GeoCoordinate coordinate,
                      double elevationMetres,
                      double slopeDegrees,
                      String soilType,
                      double soilOrganicCarbon,
                      double annualRainfallMm,
                      double meanTemperatureCelsius,
                      double ndviProxy,
                      String landUseType,
                      boolean terrainHazard,
                      double dataConfidence,
                      String terrainHazardReason,
                      String surfaceType,
                      Double imperviousScore,
                      Double plantableProbability,
                      String nonPlantableReason,
                      String hazardVerificationSource,
                      Boolean externalFloodProne,
                      Boolean externalLandslideProne,
                      Double nasaAnnualRainfallMm,
                      Double nasaMeanTemperatureCelsius,
                      Double crossValidationRainDiffMm,
                      Double crossValidationTempDiffC,
                      boolean crossValidationFlag,
                      String dataOrigin) {
        this(coordinate, elevationMetres, slopeDegrees, soilType, soilOrganicCarbon, annualRainfallMm,
             meanTemperatureCelsius, ndviProxy, landUseType, terrainHazard, dataConfidence,
             terrainHazardReason, surfaceType, imperviousScore, plantableProbability,
             nonPlantableReason, hazardVerificationSource, externalFloodProne,
             externalLandslideProne, nasaAnnualRainfallMm, nasaMeanTemperatureCelsius,
             crossValidationRainDiffMm, crossValidationTempDiffC, crossValidationFlag,
             dataOrigin, null);
    }

    public RawGeoData(GeoCoordinate coordinate,
                      double elevationMetres,
                      double slopeDegrees,
                      String soilType,
                      double soilOrganicCarbon,
                      double annualRainfallMm,
                      double meanTemperatureCelsius,
                      double ndviProxy,
                      String landUseType,
                      boolean terrainHazard,
                      double dataConfidence,
                      String terrainHazardReason,
                      String surfaceType,
                      Double imperviousScore,
                      Double plantableProbability,
                      String nonPlantableReason,
                      String hazardVerificationSource,
                      Boolean externalFloodProne,
                      Boolean externalLandslideProne,
                      Double nasaAnnualRainfallMm,
                      Double nasaMeanTemperatureCelsius,
                      Double crossValidationRainDiffMm,
                      Double crossValidationTempDiffC,
                      boolean crossValidationFlag,
                      String dataOrigin,
                      String provenanceMetadataJson) {
        this.coordinate             = coordinate;
        this.elevationMetres        = elevationMetres;
        this.slopeDegrees           = slopeDegrees;
        this.soilType               = soilType;
        this.soilOrganicCarbon      = soilOrganicCarbon;
        this.annualRainfallMm       = annualRainfallMm;
        this.meanTemperatureCelsius = meanTemperatureCelsius;
        this.ndviProxy              = ndviProxy;
        this.landUseType            = landUseType;
        this.terrainHazard          = terrainHazard;
        this.dataConfidence         = dataConfidence;
        this.terrainHazardReason    = terrainHazardReason;
        this.surfaceType            = surfaceType;
        this.imperviousScore        = imperviousScore;
        this.plantableProbability   = plantableProbability;
        this.nonPlantableReason     = nonPlantableReason;
        this.hazardVerificationSource = hazardVerificationSource;
        this.externalFloodProne     = externalFloodProne;
        this.externalLandslideProne = externalLandslideProne;
        this.crossValidationFlag    = crossValidationFlag;
        this.nasaAnnualRainfallMm   = nasaAnnualRainfallMm;
        this.nasaMeanTemperatureCelsius = nasaMeanTemperatureCelsius;
        this.crossValidationRainDiffMm  = crossValidationRainDiffMm;
        this.crossValidationTempDiffC   = crossValidationTempDiffC;
        this.dataOrigin                 = dataOrigin == null ? "UNKNOWN" : dataOrigin;
        this.provenanceMetadataJson     = provenanceMetadataJson;
    }

    // ── Legacy constructor (without cross-validation flag) ───────────────────
    // Kept for backward compatibility with any callers that don't set the flag.
    public RawGeoData(GeoCoordinate coordinate,
                      double elevationMetres,
                      double slopeDegrees,
                      String soilType,
                      double soilOrganicCarbon,
                      double annualRainfallMm,
                      double meanTemperatureCelsius,
                      double ndviProxy,
                      boolean terrainHazard,
                      double dataConfidence) {
        this(coordinate, elevationMetres, slopeDegrees, soilType,
             soilOrganicCarbon, annualRainfallMm, meanTemperatureCelsius,
             ndviProxy, "UNKNOWN", terrainHazard, dataConfidence, null,
             "UNKNOWN", null, null, null, null, null, null,
             null, null, null, null, false, "UNKNOWN");
    }

    /**
     * Legacy constructor with land use but without cross-validation flag.
     */
    public RawGeoData(GeoCoordinate coordinate,
                      double elevationMetres,
                      double slopeDegrees,
                      String soilType,
                      double soilOrganicCarbon,
                      double annualRainfallMm,
                      double meanTemperatureCelsius,
                      double ndviProxy,
                      String landUseType,
                      boolean terrainHazard,
                      double dataConfidence) {
        this(coordinate, elevationMetres, slopeDegrees, soilType,
             soilOrganicCarbon, annualRainfallMm, meanTemperatureCelsius,
             ndviProxy, landUseType, terrainHazard, dataConfidence, null,
             "UNKNOWN", null, null, null, null, null, null,
             null, null, null, null, false, "UNKNOWN");
    }

    public GeoCoordinate getCoordinate()           { return coordinate; }
    public double getElevationMetres()             { return elevationMetres; }
    public double getSlopeDegrees()                { return slopeDegrees; }
    public String getSoilType()                    { return soilType; }
    public double getSoilOrganicCarbon()           { return soilOrganicCarbon; }
    public double getAnnualRainfallMm()            { return annualRainfallMm; }
    public double getMeanTemperatureCelsius()      { return meanTemperatureCelsius; }
    public double getNdviProxy()                   { return ndviProxy; }
    public String getLandUseType()                 { return landUseType; }
    public boolean isTerrainHazard()               { return terrainHazard; }
    public double getDataConfidence()              { return dataConfidence; }
    public String getTerrainHazardReason()         { return terrainHazardReason; }
    public String getSurfaceType()                 { return surfaceType; }
    public Double getImperviousScore()             { return imperviousScore; }
    public Double getPlantableProbability()        { return plantableProbability; }
    public String getNonPlantableReason()          { return nonPlantableReason; }
    public String getHazardVerificationSource()    { return hazardVerificationSource; }
    public Boolean getExternalFloodProne()         { return externalFloodProne; }
    public Boolean getExternalLandslideProne()     { return externalLandslideProne; }
    public boolean isCrossValidationFlag()         { return crossValidationFlag; }
    public Double getNasaAnnualRainfallMm()        { return nasaAnnualRainfallMm; }
    public Double getNasaMeanTemperatureCelsius()  { return nasaMeanTemperatureCelsius; }
    public Double getCrossValidationRainDiffMm()   { return crossValidationRainDiffMm; }
    public Double getCrossValidationTempDiffC()    { return crossValidationTempDiffC; }
    public String getDataOrigin()                   { return dataOrigin; }
    public String getProvenanceMetadataJson()       { return provenanceMetadataJson; }
}
