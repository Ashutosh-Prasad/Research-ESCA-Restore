package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.WeightVector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for AdaptiveWeightEngine.
 *
 * Key invariants verified:
 *   1. All weight vectors sum to 1.0 (normalisation)
 *   2. No individual weight falls below 0.05 or above 0.50 (clamping)
 *   3. Each cluster produces different emphasis than the base
 *   4. Unknown cluster ID falls back to base weights
 */
class AdaptiveWeightEngineTest {

    private static final double DELTA = 0.001;

    private AdaptiveWeightEngine engine;
    private FeatureVector        sampleVector;

    @BeforeEach
    void setUp() {
        engine       = new AdaptiveWeightEngine();
        sampleVector = new FeatureVector(3, 27.0, 900.0, 5.0, 0.7);
    }

    // ─── Weight sum invariant ─────────────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 99, -1})
    void weights_alwaysSumToOne(int clusterId) {
        WeightVector w = engine.generateWeights(sampleVector, clusterId);
        double sum = w.getSoilWeight() + w.getTemperatureWeight()
                   + w.getRainfallWeight() + w.getSlopeWeight()
                   + w.getVegetationWeight();
        assertEquals(1.0, sum, DELTA,
                     "Weights must sum to 1.0 for clusterId=" + clusterId);
    }

    @Test
    void fallbackOverload_sumsToOne() {
        WeightVector w = engine.generateWeights(sampleVector);
        double sum = w.getSoilWeight() + w.getTemperatureWeight()
                   + w.getRainfallWeight() + w.getSlopeWeight()
                   + w.getVegetationWeight();
        assertEquals(1.0, sum, DELTA);
    }

    // ─── Weight clamping invariant ────────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void weights_neverBelowMinimum(int clusterId) {
        WeightVector w = engine.generateWeights(sampleVector, clusterId);
        assertTrue(w.getSoilWeight()        >= 0.05, "soilWeight below minimum");
        assertTrue(w.getTemperatureWeight() >= 0.05, "tempWeight below minimum");
        assertTrue(w.getRainfallWeight()    >= 0.05, "rainWeight below minimum");
        assertTrue(w.getSlopeWeight()       >= 0.05, "slopeWeight below minimum");
        assertTrue(w.getVegetationWeight()  >= 0.05, "vegWeight below minimum");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void weights_neverAboveMaximum(int clusterId) {
        WeightVector w = engine.generateWeights(sampleVector, clusterId);
        assertTrue(w.getSoilWeight()        <= 0.50, "soilWeight above maximum");
        assertTrue(w.getTemperatureWeight() <= 0.50, "tempWeight above maximum");
        assertTrue(w.getRainfallWeight()    <= 0.50, "rainWeight above maximum");
        assertTrue(w.getSlopeWeight()       <= 0.50, "slopeWeight above maximum");
        assertTrue(w.getVegetationWeight()  <= 0.50, "vegWeight above maximum");
    }

    // ─── Cluster-specific emphasis ────────────────────────────────────────────

    @Test
    void cluster0_hasHigherVegetationWeight() {
        WeightVector base = engine.generateWeights(sampleVector);
        WeightVector c0   = engine.generateWeights(sampleVector, 0);
        assertTrue(c0.getVegetationWeight() > base.getVegetationWeight(),
                   "Regime 0 (Humid-Tropical-High-Moisture) should boost vegetation weight");
    }

    @Test
    void cluster1_hasHigherRainfallWeight() {
        WeightVector base = engine.generateWeights(sampleVector);
        WeightVector c1   = engine.generateWeights(sampleVector, 1);
        assertTrue(c1.getRainfallWeight() > base.getRainfallWeight(),
                   "Regime 1 (Arid-Drought-Stressed) should boost rainfall weight");
    }

    @Test
    void cluster2_hasHigherSoilWeight() {
        WeightVector base = engine.generateWeights(sampleVector);
        WeightVector c2   = engine.generateWeights(sampleVector, 2);
        assertTrue(c2.getSoilWeight() > base.getSoilWeight(),
                   "Regime 2 (Semi-Arid-SubHumid-Transitional) should boost soil weight");
    }

    @Test
    void cluster3_hasHigherSlopeWeight() {
        WeightVector base = engine.generateWeights(sampleVector);
        WeightVector c3   = engine.generateWeights(sampleVector, 3);
        assertTrue(c3.getSlopeWeight() > base.getSlopeWeight(),
                   "Regime 3 (Steep-Montane-Erosion-Sensitive) should boost slope weight");
    }

    // ─── Unknown cluster ID falls back to base ────────────────────────────────

    @Test
    void unknownCluster_returnsSameAsBase() {
        WeightVector base    = engine.generateWeights(sampleVector);
        WeightVector unknown = engine.generateWeights(sampleVector, 99);
        assertEquals(base.getSoilWeight(),        unknown.getSoilWeight(),        DELTA);
        assertEquals(base.getTemperatureWeight(), unknown.getTemperatureWeight(), DELTA);
        assertEquals(base.getRainfallWeight(),    unknown.getRainfallWeight(),    DELTA);
        assertEquals(base.getSlopeWeight(),       unknown.getSlopeWeight(),       DELTA);
        assertEquals(base.getVegetationWeight(),  unknown.getVegetationWeight(),  DELTA);
    }

    // ─── Determinism ──────────────────────────────────────────────────────────

    @Test
    void weights_deterministic_sameInputSameOutput() {
        WeightVector w1 = engine.generateWeights(sampleVector, 1);
        WeightVector w2 = engine.generateWeights(sampleVector, 1);
        assertEquals(w1.getRainfallWeight(), w2.getRainfallWeight(), DELTA);
        assertEquals(w1.getSoilWeight(),     w2.getSoilWeight(),     DELTA);
    }

    // ─── All clusters produce distinct weight profiles ────────────────────────

    @Test
    void clusters_produceDifferentWeightProfiles() {
        WeightVector c0 = engine.generateWeights(sampleVector, 0);
        WeightVector c1 = engine.generateWeights(sampleVector, 1);
        WeightVector c2 = engine.generateWeights(sampleVector, 2);
        WeightVector c3 = engine.generateWeights(sampleVector, 3);

        // Each cluster should have a different dominant feature
        assertNotEquals(c0.getVegetationWeight(), c1.getVegetationWeight(), DELTA);
        assertNotEquals(c1.getRainfallWeight(),   c2.getRainfallWeight(),   DELTA);
        assertNotEquals(c2.getSoilWeight(),       c3.getSoilWeight(),       DELTA);
    }
}
