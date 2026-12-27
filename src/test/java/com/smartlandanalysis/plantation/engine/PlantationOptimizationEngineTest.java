package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.plantation.model.PlantProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for PlantationOptimizationEngine.
 *
 * Verifies:
 *   - Base density formula (10000 / spacing²)
 *   - Slope-adjusted density reduces correctly
 *   - Yield scales proportionally with score
 *   - Spacing buffer activates only above threshold
 */
class PlantationOptimizationEngineTest {

    private static final double DELTA = 0.01;

    private PlantationOptimizationEngine engine;
    private PlantProfile                 mango;   // 10m × 10m spacing

    @BeforeEach
    void setUp() {
        engine = new PlantationOptimizationEngine();

        mango = new PlantProfile();
        mango.setName("Mango");
        mango.setPlantSpacing(10.0);
        mango.setRowSpacing(10.0);
        mango.setYieldFactor(0.85);
        mango.setMaxSlope(10.0);
    }

    // ─── Base density ─────────────────────────────────────────────────────────

    @Test
    void baseDensity_squareSpacing_correctFormula() {
        // 10000 / (10 × 10) = 100 plants/ha
        assertEquals(100.0, engine.calculateDensity(mango), DELTA);
    }

    @Test
    void baseDensity_tightSpacing_higherDensity() {
        PlantProfile casuarina = new PlantProfile();
        casuarina.setPlantSpacing(2.0);
        casuarina.setRowSpacing(2.0);
        casuarina.setYieldFactor(0.83);
        // 10000 / (2 × 2) = 2500 plants/ha
        assertEquals(2500.0, engine.calculateDensity(casuarina), DELTA);
    }

    // ─── Slope-adjusted density ───────────────────────────────────────────────

    @Test
    void slopeAdjustedDensity_belowThreshold_sameAsBase() {
        double adjusted = engine.calculateDensityForSlope(mango, 8.0);
        assertEquals(engine.calculateDensity(mango), adjusted, DELTA);
    }

    @Test
    void slopeAdjustedDensity_atThreshold_sameAsBase() {
        double adjusted = engine.calculateDensityForSlope(mango, 10.0);
        assertEquals(engine.calculateDensity(mango), adjusted, DELTA);
    }

    @Test
    void slopeAdjustedDensity_aboveThreshold_lowerThanBase() {
        double base     = engine.calculateDensity(mango);
        double adjusted = engine.calculateDensityForSlope(mango, 18.0);
        assertTrue(adjusted < base,
                   "Slope-adjusted density should be lower than base density");
    }

    @Test
    void slopeAdjustedDensity_18degrees_correctBuffer() {
        // slope=18, threshold=10 → excess=8 → buffer=8×0.02=0.16
        // adjustedSpacing = 10 × 1.16 = 11.6m
        // density = 10000 / (11.6 × 11.6) = 74.33
        double adjusted = engine.calculateDensityForSlope(mango, 18.0);
        assertEquals(74.33, adjusted, 0.1);
    }

    @Test
    void slopeAdjustedDensity_steeperSlope_lowerDensity() {
        double slope18 = engine.calculateDensityForSlope(mango, 18.0);
        double slope22 = engine.calculateDensityForSlope(mango, 22.0);
        assertTrue(slope22 < slope18,
                   "Steeper slope should reduce density further");
    }

    // ─── Yield estimate ───────────────────────────────────────────────────────

    @Test
    void yield_perfectScore_maxYield() {
        double density = engine.calculateDensity(mango);
        double yield   = engine.calculateYield(100.0, mango);
        assertEquals(density * mango.getYieldFactor(), yield, DELTA);
    }

    @Test
    void yield_halfScore_halfYield() {
        double full = engine.calculateYield(100.0, mango);
        double half = engine.calculateYield(50.0,  mango);
        assertEquals(full / 2.0, half, DELTA);
    }

    @Test
    void yield_zeroScore_zeroYield() {
        assertEquals(0.0, engine.calculateYield(0.0, mango), DELTA);
    }

    @Test
    void yield_proportionalToScore() {
        double y60 = engine.calculateYield(60.0, mango);
        double y80 = engine.calculateYield(80.0, mango);
        assertEquals(y60 * (80.0 / 60.0), y80, DELTA);
    }

    // ─── Slope-adjusted yield ─────────────────────────────────────────────────

    @Test
    void slopeAdjustedYield_steepSlope_lowerYield() {
        double flatYield  = engine.calculateYieldForSlope(80.0, mango, 5.0);
        double steepYield = engine.calculateYieldForSlope(80.0, mango, 20.0);
        assertTrue(steepYield < flatYield,
                   "Steep terrain should reduce yield due to lower density");
    }

    // ─── Spacing recommendations ──────────────────────────────────────────────

    @Test
    void recommendedSpacing_flatTerrain_nominalSpacing() {
        double ps = engine.recommendedPlantSpacing(mango, 5.0);
        assertEquals(mango.getPlantSpacing(), ps, DELTA);
    }

    @Test
    void recommendedSpacing_steepTerrain_widerThanNominal() {
        double ps = engine.recommendedPlantSpacing(mango, 20.0);
        assertTrue(ps > mango.getPlantSpacing());
    }

    @Test
    void recommendedRowSpacing_steepTerrain_widerThanNominal() {
        double rs = engine.recommendedRowSpacing(mango, 20.0);
        assertTrue(rs > mango.getRowSpacing());
    }

    @Test
    void recommendedSpacing_plantAndRowSymmetric() {
        // Symmetric spacing (equal plantSpacing and rowSpacing) should remain symmetric
        double ps = engine.recommendedPlantSpacing(mango, 18.0);
        double rs = engine.recommendedRowSpacing(mango, 18.0);
        assertEquals(ps, rs, DELTA,
                     "Symmetric nominal spacing should stay symmetric after adjustment");
    }
}
