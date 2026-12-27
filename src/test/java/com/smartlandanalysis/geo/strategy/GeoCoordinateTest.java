package com.smartlandanalysis.geo.strategy;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for GeoCoordinate.
 * Verifies coordinate validation and Haversine distance accuracy.
 */
class GeoCoordinateTest {

    @Test
    void validCoordinate_noException() {
        assertDoesNotThrow(() -> new GeoCoordinate(12.97, 77.59));
    }

    @Test
    void invalidLatitude_tooHigh_throwsException() {
        assertThrows(IllegalArgumentException.class,
            () -> new GeoCoordinate(91.0, 77.59));
    }

    @Test
    void invalidLatitude_tooLow_throwsException() {
        assertThrows(IllegalArgumentException.class,
            () -> new GeoCoordinate(-91.0, 77.59));
    }

    @Test
    void invalidLongitude_tooHigh_throwsException() {
        assertThrows(IllegalArgumentException.class,
            () -> new GeoCoordinate(12.97, 181.0));
    }

    @Test
    void invalidLongitude_tooLow_throwsException() {
        assertThrows(IllegalArgumentException.class,
            () -> new GeoCoordinate(12.97, -181.0));
    }

    @Test
    void boundaryValues_valid() {
        assertDoesNotThrow(() -> new GeoCoordinate(90.0, 180.0));
        assertDoesNotThrow(() -> new GeoCoordinate(-90.0, -180.0));
        assertDoesNotThrow(() -> new GeoCoordinate(0.0, 0.0));
    }

    @Test
    void distance_samePoint_isZero() {
        GeoCoordinate a = new GeoCoordinate(12.97, 77.59);
        assertEquals(0.0, a.distanceMetresTo(a), 0.001);
    }

    @Test
    void distance_symmetric() {
        GeoCoordinate a = new GeoCoordinate(12.97, 77.59);
        GeoCoordinate b = new GeoCoordinate(13.00, 77.62);
        assertEquals(a.distanceMetresTo(b), b.distanceMetresTo(a), 0.001);
    }

    @Test
    void distance_knownPoints_bangalore() {
        GeoCoordinate city = new GeoCoordinate(12.9716, 77.5946);
        GeoCoordinate koramangala = new GeoCoordinate(12.9352, 77.6245);
        double dist = city.distanceMetresTo(koramangala);
        assertTrue(dist > 4000 && dist < 6000,
            "Distance should be ~5km, got: " + dist + "m");
    }

    @Test
    void distance_oneDegreeLat_approximately111km() {
        GeoCoordinate a = new GeoCoordinate(12.0, 77.0);
        GeoCoordinate b = new GeoCoordinate(13.0, 77.0);
        double dist = a.distanceMetresTo(b);
        assertEquals(111_195.0, dist, 500.0);
    }
}
