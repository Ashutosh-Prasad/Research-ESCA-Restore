// =======================
// PlantProfile.java
// =======================
package com.smartlandanalysis.plantation.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Agronomic profile of a plant type loaded from plants.json.
 * Defines the environmental tolerance envelope and spacing parameters
 * used by scoring, optimization, and feasibility engines.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class PlantProfile {

    private String name;
    private String soilType;            // preferred soil type

    private double minTemperature;      // °C
    private double maxTemperature;      // °C
    private double minRainfall;         // mm/yr
    private double maxRainfall;         // mm/yr
    private double maxSlope;            // degrees

    private double plantSpacing;        // metres (plant-to-plant)
    private double rowSpacing;          // metres (row-to-row)

    /**
     * Yield factor — abstract multiplier representing expected output
     * per plant per unit area (interpreted relative to other plants,
     * not as an absolute agronomic quantity in this version).
     */
    private double yieldFactor;

    private String scientificName;
    /** Whether TreeGOER CHELSA v2.1 contains an empirical occurrence envelope offline (38/42 built-in profiles). */
    private Boolean treegoerMatched;
    /** Whether the species is indexed inside the SHA-256 locked 752-entry runtime ESCA DB (27/42 built-in profiles). */
    private Boolean runtimeIndexed;
    /** Source provenance string for environmental envelope bounds (non-TreeGOER spacing/yieldFactor remain compatibility proxies). */
    private String envelopeProvenance;

    // Default constructor required for Jackson deserialisation
    public PlantProfile() {}

    // ── Getters ──────────────────────────────────────────────────────────────
    public String getName()             { return name; }
    public String getSoilType()         { return soilType; }
    public double getMinTemperature()   { return minTemperature; }
    public double getMaxTemperature()   { return maxTemperature; }
    public double getMinRainfall()      { return minRainfall; }
    public double getMaxRainfall()      { return maxRainfall; }
    public double getMaxSlope()         { return maxSlope; }
    public double getPlantSpacing()     { return plantSpacing; }
    public double getRowSpacing()       { return rowSpacing; }
    public double getYieldFactor()      { return yieldFactor; }
    public String getScientificName()     { return scientificName; }
    public Boolean getTreegoerMatched()   { return treegoerMatched; }
    public Boolean getRuntimeIndexed()    { return runtimeIndexed; }
    public String getEnvelopeProvenance() { return envelopeProvenance; }

    // ── Setters (for Jackson) ─────────────────────────────────────────────────
    public void setName(String v)           { this.name = v; }
    public void setSoilType(String v)       { this.soilType = v; }
    public void setMinTemperature(double v) { this.minTemperature = v; }
    public void setMaxTemperature(double v) { this.maxTemperature = v; }
    public void setMinRainfall(double v)    { this.minRainfall = v; }
    public void setMaxRainfall(double v)    { this.maxRainfall = v; }
    public void setMaxSlope(double v)       { this.maxSlope = v; }
    public void setPlantSpacing(double v)   { this.plantSpacing = v; }
    public void setRowSpacing(double v)     { this.rowSpacing = v; }
    public void setYieldFactor(double v)    { this.yieldFactor = v; }
    public void setScientificName(String v)     { this.scientificName = v; }
    public void setTreegoerMatched(Boolean v)   { this.treegoerMatched = v; }
    public void setRuntimeIndexed(Boolean v)    { this.runtimeIndexed = v; }
    public void setEnvelopeProvenance(String v) { this.envelopeProvenance = v; }
}
