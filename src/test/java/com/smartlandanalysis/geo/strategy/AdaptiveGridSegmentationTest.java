package com.smartlandanalysis.geo.strategy;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.GeoRegion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for AdaptiveGridSegmentation.
 *
 * Verifies:
 *   - Segment count clamping logic
 *   - Grid dimension calculation
 *   - CIRCULAR containment filter
 *   - POLYGON containment filter
 *   - Determinism (same input → same output)
 *   - Geographic accuracy (coordinates within valid range)
 */
class AdaptiveGridSegmentationTest {

    private AdaptiveGridSegmentation segmentation;

    @BeforeEach
    void setUp() {
        segmentation = new AdaptiveGridSegmentation();
    }

    // ─── Segment count clamping ───────────────────────────────────────────────

    @Test
    void segmentCount_smallArea_clampsToMinimum() {
        int n = segmentation.computeTargetSegmentCount(0.5); // 0.5ha × 2 = 1 → clamp to 4
        assertEquals(4, n);
    }

    @Test
    void segmentCount_fiveHectares_returnsTen() {
        int n = segmentation.computeTargetSegmentCount(5.0); // 5 × 2 = 10
        assertEquals(10, n);
    }

    @Test
    void segmentCount_largeArea_clampsToMaximum() {
        int n = segmentation.computeTargetSegmentCount(5000.0); // 10000 → clamp to 100
        assertEquals(100, n);
    }

    @Test
    void segmentCount_exactlyAtMin() {
        int n = segmentation.computeTargetSegmentCount(2.0); // 4 → min boundary
        assertEquals(4, n);
    }

    @Test
    void segmentCount_exactlyAtMax() {
        int n = segmentation.computeTargetSegmentCount(50.0); // 100 → max boundary
        assertEquals(100, n);
    }

    // ─── Grid dimensions ──────────────────────────────────────────────────────

    @Test
    void gridDimensions_squareGrid() {
        int[] dims = segmentation.computeGridDimensions(9);
        assertEquals(3, dims[0]); // rows
        assertEquals(3, dims[1]); // cols
    }

    @Test
    void gridDimensions_nonSquare_coversAllSegments() {
        int[] dims = segmentation.computeGridDimensions(10);
        assertTrue(dims[0] * dims[1] >= 10,
                   "rows × cols must cover all segments");
    }

    @Test
    void gridDimensions_rowsLeOrEqCols() {
        for (int n : new int[]{4, 7, 10, 25, 50, 100}) {
            int[] dims = segmentation.computeGridDimensions(n);
            assertTrue(dims[0] <= dims[1],
                       "rows should be ≤ cols for aspect-ratio stability, n=" + n);
        }
    }

    // ─── CIRCULAR segmentation ────────────────────────────────────────────────

    @Test
    void circular_segmentsProduced() {
        GeoRegion region = new GeoRegion(12.97, 77.59, 5.0);
        List<GeoCoordinate> segments = segmentation.segment(region);
        assertFalse(segments.isEmpty(), "Should produce at least one segment");
    }

    @Test
    void circular_coordinatesWithinValidRange() {
        GeoRegion region = new GeoRegion(12.97, 77.59, 5.0);
        List<GeoCoordinate> segments = segmentation.segment(region);
        for (GeoCoordinate c : segments) {
            assertTrue(c.getLatitude()  >= -90  && c.getLatitude()  <= 90,  "Invalid lat");
            assertTrue(c.getLongitude() >= -180 && c.getLongitude() <= 180, "Invalid lng");
        }
    }

    @Test
    void circular_allSegmentsWithinRadius() {
        GeoRegion region = new GeoRegion(12.97, 77.59, 5.0);
        GeoCoordinate centre = new GeoCoordinate(12.97, 77.59);
        double radiusM = region.getRadiusMeters();

        List<GeoCoordinate> segments = segmentation.segment(region);
        for (GeoCoordinate c : segments) {
            double dist = c.distanceMetresTo(centre);
            assertTrue(dist <= radiusM * 1.01, // 1% tolerance for floating point
                       "Segment at " + c + " is outside radius: dist=" + dist);
        }
    }

    @Test
    void circular_deterministic() {
        GeoRegion region = new GeoRegion(12.97, 77.59, 10.0);
        List<GeoCoordinate> run1 = segmentation.segment(region);
        List<GeoCoordinate> run2 = segmentation.segment(region);
        assertEquals(run1.size(), run2.size(), "Segment count must be deterministic");
        for (int i = 0; i < run1.size(); i++) {
            assertEquals(run1.get(i).getLatitude(),  run2.get(i).getLatitude(),  1e-9);
            assertEquals(run1.get(i).getLongitude(), run2.get(i).getLongitude(), 1e-9);
        }
    }

    @Test
    void circular_largerAreaMoreSegments() {
        GeoRegion small = new GeoRegion(12.97, 77.59, 5.0);
        GeoRegion large = new GeoRegion(12.97, 77.59, 50.0);
        int nSmall = segmentation.segment(small).size();
        int nLarge = segmentation.segment(large).size();
        assertTrue(nLarge >= nSmall,
                   "Larger area should produce more segments");
    }

    // ─── POLYGON segmentation ─────────────────────────────────────────────────

    @Test
    void polygon_squareRegion_segmentsProduced() {
        List<GeoCoordinate> vertices = List.of(
            new GeoCoordinate(12.97, 77.59),
            new GeoCoordinate(12.98, 77.59),
            new GeoCoordinate(12.98, 77.60),
            new GeoCoordinate(12.97, 77.60)
        );
        GeoRegion region = new GeoRegion(vertices);
        List<GeoCoordinate> segments = segmentation.segment(region);
        assertFalse(segments.isEmpty());
    }

    @Test
    void polygon_segmentsInsideBoundingBox() {
        List<GeoCoordinate> vertices = List.of(
            new GeoCoordinate(12.97, 77.59),
            new GeoCoordinate(12.98, 77.59),
            new GeoCoordinate(12.98, 77.60),
            new GeoCoordinate(12.97, 77.60)
        );
        GeoRegion region = new GeoRegion(vertices);
        List<GeoCoordinate> segments = segmentation.segment(region);
        for (GeoCoordinate c : segments) {
            assertTrue(c.getLatitude()  >= 12.97 && c.getLatitude()  <= 12.98);
            assertTrue(c.getLongitude() >= 77.59 && c.getLongitude() <= 77.60);
        }
    }

    // ─── Area computation ────────────────────────────────────────────────────

    @Test
    void circular_areaIsPreserved() {
        double areaHa = 10.0;
        GeoRegion region = new GeoRegion(12.97, 77.59, areaHa);
        assertEquals(areaHa, region.getAreaHectares(), 0.001);
    }
}
