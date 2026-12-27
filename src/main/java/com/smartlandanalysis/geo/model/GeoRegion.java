package com.smartlandanalysis.geo.model;

import java.util.List;

/**
 * Represents a geographic region for land analysis.
 * Supports two modes:
 *   - CIRCULAR: defined by a center lat/lng and radius (derived from area)
 *   - POLYGON:  defined by an ordered list of GeoCoordinate vertices
 *
 * Design note: all fields are final. The POLYGON constructor must compute
 * all derived values (centroid, area, radius) before assigning them —
 * Java requires every final field assigned exactly once per constructor path.
 */
public class GeoRegion {

    public enum RegionType { CIRCULAR, POLYGON }

    private final RegionType          type;
    private final double              centerLat;
    private final double              centerLng;
    private final double              radiusMeters;
    private final List<GeoCoordinate> polygonVertices;
    private final double              areaHectares;

    // ── CIRCULAR constructor ─────────────────────────────────────────────────
    public GeoRegion(double centerLat, double centerLng, double areaHectares) {
        this.type            = RegionType.CIRCULAR;
        this.centerLat       = centerLat;
        this.centerLng       = centerLng;
        this.areaHectares    = areaHectares;
        this.radiusMeters    = Math.sqrt((areaHectares * 10_000.0) / Math.PI);
        this.polygonVertices = List.of();
    }

    // ── POLYGON constructor ──────────────────────────────────────────────────
    // All final fields assigned exactly once — centroid and area computed
    // via static helpers before assignment.
    public GeoRegion(List<GeoCoordinate> polygonVertices) {
        if (polygonVertices == null || polygonVertices.size() < 3)
            throw new IllegalArgumentException("Polygon requires at least 3 vertices.");

        this.type            = RegionType.POLYGON;
        this.polygonVertices = List.copyOf(polygonVertices);
        this.areaHectares    = computePolygonAreaHectares(polygonVertices);
        this.radiusMeters    = Math.sqrt((this.areaHectares * 10_000.0) / Math.PI);

        // Centroid = average of all vertex coordinates
        double latSum = 0, lngSum = 0;
        for (GeoCoordinate c : polygonVertices) {
            latSum += c.getLatitude();
            lngSum += c.getLongitude();
        }
        int n          = polygonVertices.size();
        this.centerLat = latSum / n;
        this.centerLng = lngSum / n;
    }

    // ── Shoelace formula for polygon area ────────────────────────────────────
    private static double computePolygonAreaHectares(List<GeoCoordinate> coords) {
        int n = coords.size();
        double area = 0;
        for (int i = 0; i < n; i++) {
            GeoCoordinate a = coords.get(i);
            GeoCoordinate b = coords.get((i + 1) % n);
            double x1 = a.getLongitude() * 111_320 * Math.cos(Math.toRadians(a.getLatitude()));
            double y1 = a.getLatitude()  * 110_540;
            double x2 = b.getLongitude() * 111_320 * Math.cos(Math.toRadians(b.getLatitude()));
            double y2 = b.getLatitude()  * 110_540;
            area += (x1 * y2 - x2 * y1);
        }
        return Math.abs(area) / 2.0 / 10_000.0;   // m² → hectares
    }

    // ── Getters ──────────────────────────────────────────────────────────────
    public RegionType          getType()            { return type; }
    public double              getCenterLat()       { return centerLat; }
    public double              getCenterLng()       { return centerLng; }
    public double              getRadiusMeters()    { return radiusMeters; }
    public List<GeoCoordinate> getPolygonVertices() { return polygonVertices; }
    public double              getAreaHectares()    { return areaHectares; }
}
