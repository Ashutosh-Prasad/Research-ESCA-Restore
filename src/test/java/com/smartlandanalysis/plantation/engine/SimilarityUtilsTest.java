package com.smartlandanalysis.plantation.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for SimilarityUtils.
 */
class SimilarityUtilsTest {

    private static final double DELTA = 0.001;

    @Test
    void rangeSim_withinRange_returnsOne() {
        assertEquals(1.0, SimilarityUtils.rangeSimilarity(25, 20, 35), DELTA);
    }

    @Test
    void rangeSim_atMinBoundary_returnsOne() {
        assertEquals(1.0, SimilarityUtils.rangeSimilarity(20, 20, 35), DELTA);
    }

    @Test
    void rangeSim_atMaxBoundary_returnsOne() {
        assertEquals(1.0, SimilarityUtils.rangeSimilarity(35, 20, 35), DELTA);
    }

    @Test
    void rangeSim_atMinMinus1Range_returnsZero() {
        assertEquals(0.0, SimilarityUtils.rangeSimilarity(5, 20, 35), DELTA);
    }

    @Test
    void rangeSim_belowMin_decaysCorrectly() {
        double result = SimilarityUtils.rangeSimilarity(15, 20, 35);
        assertEquals(0.667, result, DELTA);
    }

    @Test
    void rangeSim_aboveMax_decaysCorrectly() {
        double result = SimilarityUtils.rangeSimilarity(42, 20, 35);
        assertEquals(0.533, result, DELTA);
    }

    @Test
    void rangeSim_neverBelowZero() {
        double result = SimilarityUtils.rangeSimilarity(-100, 20, 35);
        assertTrue(result >= 0.0);
    }

    @Test
    void slopeSim_withinLimit_returnsOne() {
        assertEquals(1.0, SimilarityUtils.slopeSimilarity(5, 10), DELTA);
    }

    @Test
    void slopeSim_atLimit_returnsOne() {
        assertEquals(1.0, SimilarityUtils.slopeSimilarity(10, 10), DELTA);
    }

    @Test
    void slopeSim_aboveLimit_decaysWithExponent() {
        double result = SimilarityUtils.slopeSimilarity(15, 10);
        assertEquals(0.354, result, DELTA);
    }

    @Test
    void slopeSim_farAboveLimit_returnsZeroOrPositive() {
        double result = SimilarityUtils.slopeSimilarity(50, 10);
        assertTrue(result >= 0.0 && result < 0.1,
            "Extreme slope should yield near-zero similarity, got: " + result);
    }

    @Test
    void slopeSim_steeperDecayThanLinear() {
        double linear = 1.0 - (5.0 / 10.0);
        double actual = SimilarityUtils.slopeSimilarity(15, 10);
        assertTrue(actual < linear,
            "Slope similarity should decay faster than linear; got " + actual);
    }

    @ParameterizedTest
    @CsvSource({"0.0, 0.0", "0.5, 0.5", "1.0, 1.0"})
    void vegSim_passthrough(double input, double expected) {
        assertEquals(expected, SimilarityUtils.vegetationSimilarity(input), DELTA);
    }

    @Test
    void vegSim_clampsBelowZero() {
        assertEquals(0.0, SimilarityUtils.vegetationSimilarity(-0.5), DELTA);
    }

    @Test
    void vegSim_clampsAboveOne() {
        assertEquals(1.0, SimilarityUtils.vegetationSimilarity(1.5), DELTA);
    }

    @Test
    void soilSim_exactMatch_returnsOne() {
        assertEquals(1.0, SimilarityUtils.soilSimilarity("loamy", "loamy"), DELTA);
        assertEquals(1.0, SimilarityUtils.soilSimilarity("clay", "clay"), DELTA);
        assertEquals(1.0, SimilarityUtils.soilSimilarity("sandy", "sandy"), DELTA);
    }

    @Test
    void soilSim_caseInsensitive() {
        assertEquals(1.0, SimilarityUtils.soilSimilarity("LOAMY", "loamy"), DELTA);
        assertEquals(1.0, SimilarityUtils.soilSimilarity("Clay", "clay"), DELTA);
    }

    @Test
    void soilSim_adjacentClaySandy_returnsPartial() {
        assertEquals(0.65, SimilarityUtils.soilSimilarity("clay", "loamy"), DELTA);
        assertEquals(0.65, SimilarityUtils.soilSimilarity("loamy", "clay"), DELTA);
        assertEquals(0.65, SimilarityUtils.soilSimilarity("sandy", "loamy"), DELTA);
        assertEquals(0.65, SimilarityUtils.soilSimilarity("loamy", "sandy"), DELTA);
    }

    @Test
    void soilSim_incompatible_returnsLow() {
        assertEquals(0.25, SimilarityUtils.soilSimilarity("clay", "sandy"), DELTA);
        assertEquals(0.25, SimilarityUtils.soilSimilarity("sandy", "clay"), DELTA);
    }

    @Test
    void soilSim_nullInput_returnsLow() {
        assertEquals(0.2, SimilarityUtils.soilSimilarity(null, "loamy"), DELTA);
        assertEquals(0.2, SimilarityUtils.soilSimilarity("loamy", null), DELTA);
    }
}
