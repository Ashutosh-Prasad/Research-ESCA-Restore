package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for EconomicFeasibilityEngine.
 *
 * Verifies each of the five infeasibility conditions independently,
 * and confirms that a segment passing all five is correctly marked feasible.
 */
class EconomicFeasibilityEngineTest {

    private EconomicFeasibilityEngine engine;
    private PlantProfile              mango;
    private LandSegment               goodSegment;

    @BeforeEach
    void setUp() {
        engine = new EconomicFeasibilityEngine();

        // A plant with realistic spacing/yield values
        mango = new PlantProfile();
        mango.setName("Mango");
        mango.setSoilType("loamy");
        mango.setMinTemperature(20);
        mango.setMaxTemperature(35);
        mango.setMinRainfall(600);
        mango.setMaxRainfall(1200);
        mango.setMaxSlope(10);
        mango.setPlantSpacing(10);
        mango.setRowSpacing(10);
        mango.setYieldFactor(0.85);

        // A segment that passes all five conditions
        goodSegment = buildSegment(5.0, false, 1.0);
    }

    // ─── Fully feasible segment ───────────────────────────────────────────────

    @Test
    void feasible_allConditionsMet() {
        // hybridScore=80 → density=100 plants/ha → yield=100*0.85*(80/100)=68 > 20
        var result = engine.evaluate(goodSegment, 80.0, mango, 100.0, 1.0, false);
        assertTrue(result.feasible(), "Should be feasible when all conditions pass");
        assertNull(result.reason(),   "Reason should be null for feasible segments");
    }

    // ─── Condition 1: Score threshold ────────────────────────────────────────

    @Test
    void infeasible_scoreBelowThreshold() {
        var result = engine.evaluate(goodSegment, 40.0, mango, 100.0, 1.0, false);
        assertFalse(result.feasible());
        assertNotNull(result.reason());
        assertTrue(result.reason().contains("suitability score"),
                   "Reason should mention suitability score");
    }

    @Test
    void feasible_scoreExactlyAtThreshold() {
        var result = engine.evaluate(goodSegment, EconomicFeasibilityEngine.SCORE_CUTOFF,
                                     mango, 100.0, 1.0, false);
        // Yield: 100 * 0.85 * 0.45 = 38.25 > 20 → feasible
        assertTrue(result.feasible());
    }

    @Test
    void infeasible_scoreJustBelowThreshold() {
        var result = engine.evaluate(goodSegment, EconomicFeasibilityEngine.SCORE_CUTOFF - 0.1,
                                     mango, 100.0, 1.0, false);
        assertFalse(result.feasible());
    }

    // ─── Condition 2: Yield floor ────────────────────────────────────────────

    @Test
    void infeasible_yieldBelowFloor() {
        // density=5 plants/ha, yieldFactor=0.85, score=80 → yield = 5*0.85*0.8 = 3.4 < 20
        var result = engine.evaluate(goodSegment, 80.0, mango, 5.0, 1.0, false);
        assertFalse(result.feasible());
        assertTrue(result.reason().contains("yield"));
    }

    @Test
    void feasible_yieldExactlyAtFloor() {
        // density = 20 / (0.85 * 0.8) = 29.4 → use 29.5 to be just above
        double density = EconomicFeasibilityEngine.YIELD_FLOOR_PLANTS_PER_HA
                         / (mango.getYieldFactor() * 0.80) + 0.1;
        var result = engine.evaluate(goodSegment, 80.0, mango, density, 1.0, false);
        assertTrue(result.feasible());
    }

    // ─── Condition 3: Terrain hazard ─────────────────────────────────────────

    @Test
    void infeasible_terrainHazard() {
        var result = engine.evaluate(goodSegment, 80.0, mango, 100.0, 1.0, true);
        assertFalse(result.feasible());
        assertTrue(result.reason().contains("hazard"));
    }

    @Test
    void feasible_noTerrainHazard() {
        var result = engine.evaluate(goodSegment, 80.0, mango, 100.0, 1.0, false);
        assertTrue(result.feasible());
    }

    // ─── Condition 4: Slope hard limit ───────────────────────────────────────

    @Test
    void infeasible_slopeExceedsHardLimit() {
        LandSegment steepSegment = buildSegment(25.0, false, 1.0);
        var result = engine.evaluate(steepSegment, 80.0, mango, 100.0, 1.0, false);
        assertFalse(result.feasible());
        assertTrue(result.reason().contains("slope"));
    }

    @Test
    void feasible_slopeAtHardLimit() {
        LandSegment segment = buildSegment(EconomicFeasibilityEngine.SLOPE_HARD_LIMIT_DEGREES, false, 1.0);
        // slope == 22.0 should still be feasible (condition is strict >)
        var result = engine.evaluate(segment, 80.0, mango, 100.0, 1.0, false);
        assertTrue(result.feasible());
    }

    @Test
    void infeasible_slopeJustAboveHardLimit() {
        LandSegment segment = buildSegment(
                EconomicFeasibilityEngine.SLOPE_HARD_LIMIT_DEGREES + 0.1, false, 1.0);
        var result = engine.evaluate(segment, 80.0, mango, 100.0, 1.0, false);
        assertFalse(result.feasible());
    }

    // ─── Condition 5: Data confidence floor ──────────────────────────────────

    @Test
    void infeasible_confidenceBelowFloor() {
        var result = engine.evaluate(goodSegment, 80.0, mango, 100.0, 0.4, false);
        assertFalse(result.feasible());
        assertTrue(result.reason().contains("confidence"));
    }

    @Test
    void feasible_confidenceExactlyAtFloor() {
        var result = engine.evaluate(goodSegment, 80.0, mango,
                100.0, EconomicFeasibilityEngine.CONFIDENCE_FLOOR, false);
        assertTrue(result.feasible());
    }

    // ─── Multiple failures ────────────────────────────────────────────────────

    @Test
    void infeasible_multipleFailures_reasonContainsAll() {
        // Trigger score + hazard + slope failures simultaneously
        LandSegment steepSegment = buildSegment(25.0, false, 0.4);
        var result = engine.evaluate(steepSegment, 30.0, mango, 5.0, 0.3, true);
        assertFalse(result.feasible());
        String reason = result.reason();
        assertTrue(reason.contains("suitability score"), "Missing score reason");
        assertTrue(reason.contains("hazard"),            "Missing hazard reason");
        assertTrue(reason.contains("slope"),             "Missing slope reason");
        assertTrue(reason.contains("confidence"),        "Missing confidence reason");
    }

    // ─── FeasibilityResult fields ─────────────────────────────────────────────

    @Test
    void result_containsCorrectSegmentId() {
        var result = engine.evaluate(goodSegment, 80.0, mango, 100.0, 1.0, false);
        assertEquals(goodSegment.getId(), result.segmentId());
    }

    @Test
    void result_hybridScoreStoredCorrectly() {
        var result = engine.evaluate(goodSegment, 72.5, mango, 100.0, 1.0, false);
        assertEquals(72.5, result.hybridScore(), 0.001);
    }

    // ─── Helper ──────────────────────────────────────────────────────────────

    private LandSegment buildSegment(double slope, boolean terrainHazard,
                                      double dataConfidence) {
        LandPlot plot = new LandPlot();

        LandSegment s = new LandSegment();
        s.setSegmentIndex(0);
        s.setSlope(slope);
        s.setTerrainHazard(terrainHazard);
        s.setDataConfidence(dataConfidence);
        s.setTemperature(27.0);
        s.setRainfall(900.0);
        s.setSoilType("loamy");
        s.setVegetationIndex(0.7);
        s.setElevation(150.0);
        s.setLandPlot(plot);
        return s;
    }
}
