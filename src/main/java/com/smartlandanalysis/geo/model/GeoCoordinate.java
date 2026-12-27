package com.smartlandanalysis.geo.model;

/**
 * Immutable value object representing a geographic coordinate pair.
 * Used throughout the geo pipeline for segment centre-points,
 * polygon vertices, and bounding-box corners.
 */
public class GeoCoordinate {

    private final double latitude;
    private final double longitude;

    public GeoCoordinate(double latitude, double longitude) {
        if (latitude  < -90  || latitude  > 90)  throw new IllegalArgumentException("Invalid latitude: "  + latitude);
        if (longitude < -180 || longitude > 180)  throw new IllegalArgumentException("Invalid longitude: " + longitude);
        this.latitude  = latitude;
        this.longitude = longitude;
    }

    public double getLatitude()  { return latitude; }
    public double getLongitude() { return longitude; }

    /**
     * Haversine distance in metres between this coordinate and another.
     */
    public double distanceMetresTo(GeoCoordinate other) {
        final double R = 6_371_000;
        double dLat = Math.toRadians(other.latitude  - this.latitude);
        double dLng = Math.toRadians(other.longitude - this.longitude);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                 + Math.cos(Math.toRadians(this.latitude))
                 * Math.cos(Math.toRadians(other.latitude))
                 * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    @Override
    public String toString() {
        return String.format("(%.6f, %.6f)", latitude, longitude);
    }
}
