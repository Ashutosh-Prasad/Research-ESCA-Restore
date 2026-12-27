package com.smartlandanalysis.plantation.dto;

/**
 * PlantProfileDTO — JSON-serializable representation of a plant profile
 * including empirical TreeGOER botanical provenance.
 */
public class PlantProfileDTO {

    private final String name;
    private final String soilType;
    private final double minTemperature;
    private final double maxTemperature;
    private final double minRainfall;
    private final double maxRainfall;
    private final double maxSlope;
    private final double plantSpacing;
    private final double rowSpacing;
    private final double yieldFactor;
    private final String scientificName;
    private final Boolean treegoerMatched;
    private final String envelopeProvenance;

    public PlantProfileDTO(String name, String soilType,
                           double minTemperature, double maxTemperature,
                           double minRainfall, double maxRainfall,
                           double maxSlope, double plantSpacing,
                           double rowSpacing, double yieldFactor) {
        this(name, soilType, minTemperature, maxTemperature, minRainfall, maxRainfall,
                maxSlope, plantSpacing, rowSpacing, yieldFactor, null, null, null);
    }

    public PlantProfileDTO(String name, String soilType,
                           double minTemperature, double maxTemperature,
                           double minRainfall, double maxRainfall,
                           double maxSlope, double plantSpacing,
                           double rowSpacing, double yieldFactor,
                           String scientificName, Boolean treegoerMatched,
                           String envelopeProvenance) {
        this.name               = name;
        this.soilType           = soilType;
        this.minTemperature     = minTemperature;
        this.maxTemperature     = maxTemperature;
        this.minRainfall        = minRainfall;
        this.maxRainfall        = maxRainfall;
        this.maxSlope           = maxSlope;
        this.plantSpacing       = plantSpacing;
        this.rowSpacing         = rowSpacing;
        this.yieldFactor        = yieldFactor;
        this.scientificName     = scientificName;
        this.treegoerMatched    = treegoerMatched;
        this.envelopeProvenance = envelopeProvenance;
    }

    public String getName()               { return name; }
    public String getSoilType()           { return soilType; }
    public double getMinTemperature()     { return minTemperature; }
    public double getMaxTemperature()     { return maxTemperature; }
    public double getMinRainfall()        { return minRainfall; }
    public double getMaxRainfall()        { return maxRainfall; }
    public double getMaxSlope()           { return maxSlope; }
    public double getPlantSpacing()       { return plantSpacing; }
    public double getRowSpacing()         { return rowSpacing; }
    public double getYieldFactor()        { return yieldFactor; }
    public String getScientificName()     { return scientificName; }
    public Boolean getTreegoerMatched()   { return treegoerMatched; }
    public String getEnvelopeProvenance() { return envelopeProvenance; }
}
