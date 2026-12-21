// =======================
// FeatureVector.java
// =======================
package com.smartlandanalysis.plantation.model;

/**
 * Numeric feature vector for a single land segment.
 * Passed to ML models (Flask) and rule-based engines.
 */
public class FeatureVector {

    private final int    soilCode;          // 0=unknown, 1=clay, 2=sandy, 3=loamy
    private final double temperature;       // °C
    private final double rainfall;          // mm/yr
    private final double slope;             // degrees
    private final double vegetationIndex;   // NDVI proxy [0,1]

    public FeatureVector(int soilCode, double temperature, double rainfall,
                         double slope, double vegetationIndex) {
        this.soilCode        = soilCode;
        this.temperature     = temperature;
        this.rainfall        = rainfall;
        this.slope           = slope;
        this.vegetationIndex = vegetationIndex;
    }

    public int    getSoilCode()         { return soilCode; }
    public double getTemperature()      { return temperature; }
    public double getRainfall()         { return rainfall; }
    public double getSlope()            { return slope; }
    public double getVegetationIndex()  { return vegetationIndex; }
}
