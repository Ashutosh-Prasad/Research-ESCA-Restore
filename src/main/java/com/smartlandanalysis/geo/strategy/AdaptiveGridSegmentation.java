package com.smartlandanalysis.geo.strategy;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.GeoRegion;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * AdaptiveGridSegmentation — core segmentation engine.
 *
 * Algorithm (patent-relevant):
 * ─────────────────────────────
 * 1. Determine the number of segments N adaptively based on area:
 *      N = clamp( floor(area_ha × DENSITY_FACTOR), MIN_SEGMENTS, MAX_SEGMENTS )
 *    This ensures a standard minimum granularity for small plots and caps
 *    computation for very large plots while remaining scalable.
 *
 * 2. Compute the grid dimensions (rows × cols) such that rows × cols ≥ N
 *    and the aspect ratio approximates 1:1 (square cells).
 *
 * 3. For CIRCULAR regions:
 *      - Build a bounding square around the circle.
 *      - Generate grid centre-points inside the bounding square.
 *      - FILTER: keep only points whose distance to the region centre
 *        is ≤ radius (circle containment test).
 *    For POLYGON regions:
 *      - Build the axis-aligned bounding box of the polygon.
 *      - Generate grid centre-points inside the bounding box.
 *      - FILTER: keep only points that pass the ray-casting point-in-polygon test.
 *
 * 4. Return the filtered list of segment centre GeoCoordinates, ordered
 *    row-major (top-left to bottom-right) for deterministic indexing.
 *
 * Design notes:
 *   - 1 degree latitude  ≈ 110 540 m
 *   - 1 degree longitude ≈ 111 320 × cos(lat) m
 *   These conversion factors are used to compute cell sizes in metres then
 *   convert back to degree offsets, maintaining geographic accuracy.
 */
@Component
public class AdaptiveGridSegmentation implements SegmentationStrategy {

    // ─── Tuning constants ────────────────────────────────────────────────────

    /** Segments per hectare — controls analysis granularity. */
    private static final double DENSITY_FACTOR = 2.0;

    /** Absolute minimum segments regardless of area. */
    private static final int MIN_SEGMENTS = 4;

    /** Absolute maximum segments to bound computation time. */
    private static final int MAX_SEGMENTS = 100;

    // Geo conversion constants
    private static final double METRES_PER_LAT_DEGREE = 110_540.0;

    // ─── SegmentationStrategy implementation ─────────────────────────────────

    @Override
    public List<GeoCoordinate> segment(GeoRegion region) {
        int targetN = computeTargetSegmentCount(region.getAreaHectares());
        int[] grid  = computeGridDimensions(targetN);
        int rows = grid[0], cols = grid[1];

        return switch (region.getType()) {
            case CIRCULAR -> segmentCircular(region, rows, cols);
            case POLYGON  -> segmentPolygon(region, rows, cols);
        };
    }

    @Override
    public String strategyName() { return "AdaptiveGrid-v1"; }

    // ─── Segment count & grid helpers ────────────────────────────────────────

    int computeTargetSegmentCount(double areaHectares) {
        int raw = (int) Math.floor(areaHectares * DENSITY_FACTOR);
        return Math.max(MIN_SEGMENTS, Math.min(MAX_SEGMENTS, raw));
    }

    /**
     * Returns [rows, cols] such that rows × cols is the smallest product
     * ≥ targetN with rows ≤ cols (portrait-or-square orientation).
     */
    int[] computeGridDimensions(int targetN) {
        int cols = (int) Math.ceil(Math.sqrt(targetN));
        int rows = (int) Math.ceil((double) targetN / cols);
        return new int[]{rows, cols};
    }

    // ─── Circular segmentation ────────────────────────────────────────────────

    private List<GeoCoordinate> segmentCircular(GeoRegion region, int rows, int cols) {

        double centerLat = region.getCenterLat();
        double centerLng = region.getCenterLng();
        double R         = region.getRadiusMeters();

        // Convert radius from metres to degrees
        double dLat = R / METRES_PER_LAT_DEGREE;
        double dLng = R / metresPerLngDegree(centerLat);

        // Bounding box corners
        double minLat = centerLat - dLat;
        double maxLat = centerLat + dLat;
        double minLng = centerLng - dLng;
        double maxLng = centerLng + dLng;

        double stepLat = (maxLat - minLat) / rows;
        double stepLng = (maxLng - minLng) / cols;

        List<GeoCoordinate> result = new ArrayList<>();

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                // Centre of cell
                double lat = minLat + (r + 0.5) * stepLat;
                double lng = minLng + (c + 0.5) * stepLng;

                GeoCoordinate cellCentre = new GeoCoordinate(lat, lng);
                GeoCoordinate regionCentre = new GeoCoordinate(centerLat, centerLng);

                // Circle containment: keep cell only if its centre is within radius
                if (cellCentre.distanceMetresTo(regionCentre) <= R) {
                    result.add(cellCentre);
                }
            }
        }

        return result;
    }

    // ─── Polygon segmentation ─────────────────────────────────────────────────

    private List<GeoCoordinate> segmentPolygon(GeoRegion region, int rows, int cols) {

        List<GeoCoordinate> vertices = region.getPolygonVertices();

        // Axis-aligned bounding box
        double minLat = vertices.stream().mapToDouble(GeoCoordinate::getLatitude).min().orElse(0);
        double maxLat = vertices.stream().mapToDouble(GeoCoordinate::getLatitude).max().orElse(0);
        double minLng = vertices.stream().mapToDouble(GeoCoordinate::getLongitude).min().orElse(0);
        double maxLng = vertices.stream().mapToDouble(GeoCoordinate::getLongitude).max().orElse(0);

        double stepLat = (maxLat - minLat) / rows;
        double stepLng = (maxLng - minLng) / cols;

        List<GeoCoordinate> result = new ArrayList<>();

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                double lat = minLat + (r + 0.5) * stepLat;
                double lng = minLng + (c + 0.5) * stepLng;
                if (isPointInPolygon(lat, lng, vertices)) {
                    result.add(new GeoCoordinate(lat, lng));
                }
            }
        }

        return result;
    }

    /**
     * Ray-casting point-in-polygon test (Jordan curve theorem).
     * Handles the standard degenerate edge cases.
     */
    private boolean isPointInPolygon(double lat, double lng,
                                     List<GeoCoordinate> polygon) {
        int n       = polygon.size();
        boolean in  = false;

        for (int i = 0, j = n - 1; i < n; j = i++) {
            double xi = polygon.get(i).getLongitude(), yi = polygon.get(i).getLatitude();
            double xj = polygon.get(j).getLongitude(), yj = polygon.get(j).getLatitude();

            boolean intersect = ((yi > lat) != (yj > lat))
                    && (lng < (xj - xi) * (lat - yi) / (yj - yi) + xi);
            if (intersect) in = !in;
        }
        return in;
    }

    // ─── Geo utilities ────────────────────────────────────────────────────────

    private double metresPerLngDegree(double latDegrees) {
        return 111_320.0 * Math.cos(Math.toRadians(latDegrees));
    }
}
