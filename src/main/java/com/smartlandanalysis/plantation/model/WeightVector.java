// =======================
// WeightVector.java
// =======================
package com.smartlandanalysis.plantation.model;

/**
 * Immutable weight vector for the five environmental features.
 * Produced by AdaptiveWeightEngine; consumed by SuitabilityScoringEngine.
 * All five weights must sum to 1.0 (enforced by AdaptiveWeightEngine.normalise).
 */
public class WeightVector {

    private final double soilWeight;
    private final double temperatureWeight;
    private final double rainfallWeight;
    private final double slopeWeight;
    private final double vegetationWeight;

    public WeightVector(double soilWeight, double temperatureWeight,
                        double rainfallWeight, double slopeWeight,
                        double vegetationWeight) {
        this.soilWeight        = soilWeight;
        this.temperatureWeight = temperatureWeight;
        this.rainfallWeight    = rainfallWeight;
        this.slopeWeight       = slopeWeight;
        this.vegetationWeight  = vegetationWeight;
    }

    public double getSoilWeight()        { return soilWeight; }
    public double getTemperatureWeight() { return temperatureWeight; }
    public double getRainfallWeight()    { return rainfallWeight; }
    public double getSlopeWeight()       { return slopeWeight; }
    public double getVegetationWeight()  { return vegetationWeight; }

    /** Diagnostic sum — should always be ≈ 1.0 */
    public double sum() {
        return soilWeight + temperatureWeight + rainfallWeight
               + slopeWeight + vegetationWeight;
    }
}
