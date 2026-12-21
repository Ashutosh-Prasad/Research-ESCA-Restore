package com.smartlandanalysis.geo.surface;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceClassifierTest {

    @Test
    void waterNearby_classifiesAsWater_nonPlantable() {
        var a = SurfaceClassifier.assess(
                "FARMLAND",
                0.6,
                new SurfaceClassifier.SurfaceFeatures(true, false, false, false, false, false)
        );
        assertEquals("WATER", a.surfaceType());
        assertTrue(a.plantableProbability() < 0.1);
        assertNotNull(a.nonPlantableReason());
    }

    @Test
    void buildingNearby_classifiesAsBuilding_nonPlantable() {
        var a = SurfaceClassifier.assess(
                "UNKNOWN",
                0.7,
                new SurfaceClassifier.SurfaceFeatures(false, false, true, false, false, false)
        );
        assertEquals("BUILDING", a.surfaceType());
        assertTrue(a.plantableProbability() < 0.1);
    }

    @Test
    void majorRoadNearby_classifiesAsRoad_nonPlantable() {
        var a = SurfaceClassifier.assess(
                "UNKNOWN",
                0.7,
                new SurfaceClassifier.SurfaceFeatures(false, true, false, false, false, false)
        );
        assertEquals("ROAD", a.surfaceType());
        assertTrue(a.plantableProbability() < 0.2);
    }

    @Test
    void pavedSurfaceNearby_classifiesAsConcrete_nonPlantable() {
        var a = SurfaceClassifier.assess(
                "UNKNOWN",
                0.4,
                new SurfaceClassifier.SurfaceFeatures(false, false, false, true, false, false)
        );
        assertEquals("CONCRETE", a.surfaceType());
        assertTrue(a.plantableProbability() < 0.1);
        assertTrue(a.nonPlantableReason().toLowerCase().contains("concrete"));
    }

    @Test
    void highNdvi_noImperviousSignals_classifiesPlantable() {
        var a = SurfaceClassifier.assess(
                "FARMLAND",
                0.75,
                new SurfaceClassifier.SurfaceFeatures(false, false, false, false, false, false)
        );
        assertEquals("PLANTABLE", a.surfaceType());
        assertTrue(a.plantableProbability() > 0.6);
        assertNull(a.nonPlantableReason());
    }
}
