package com.smartlandanalysis.entity;

import jakarta.persistence.*;

/**
 * Persisted representation of a user-defined land plot.
 *
 * Supports two region definition modes:
 *   CIRCULAR  – centerLat + centerLng + areaHectares
 *   POLYGON   – polygonCoordinatesJson (GeoJSON-style coordinate array)
 */
@Entity
@Table(name = "land_plots")
public class LandPlot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ── Region definition ───────────────────────────────────────────────────

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    /** Area in hectares. Required for CIRCULAR mode. */
    @Column(name = "area_hectares")
    private double area;

    /**
     * JSON string encoding polygon vertices as [[lat,lng], [lat,lng], ...].
     * Populated only when regionType = POLYGON.
     * Example: "[[12.9716,77.5946],[12.9720,77.5950],[12.9718,77.5960]]"
     */
    @Column(name = "polygon_coordinates_json", columnDefinition = "TEXT")
    private String polygonCoordinatesJson;

    /** CIRCULAR or POLYGON. Defaults to CIRCULAR. */
    @Column(name = "region_type", nullable = false)
    private String regionType = "CIRCULAR";

    // ── Ownership ───────────────────────────────────────────────────────────

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    // ── Lifecycle ───────────────────────────────────────────────────────────

    @Column(name = "created_at", updatable = false)
    private java.time.LocalDateTime createdAt;

    @PrePersist
    private void onCreate() { this.createdAt = java.time.LocalDateTime.now(); }

    // ── Getters / Setters ───────────────────────────────────────────────────

    public Long getId()                         { return id; }
    public double getLatitude()                 { return latitude; }
    public void setLatitude(double latitude)    { this.latitude = latitude; }
    public double getLongitude()                { return longitude; }
    public void setLongitude(double longitude)  { this.longitude = longitude; }
    public double getArea()                     { return area; }
    public void setArea(double area)            { this.area = area; }
    public String getPolygonCoordinatesJson()   { return polygonCoordinatesJson; }
    public void setPolygonCoordinatesJson(String v) { this.polygonCoordinatesJson = v; }
    public String getRegionType()               { return regionType; }
    public void setRegionType(String regionType){ this.regionType = regionType; }
    public User getCreatedBy()                  { return createdBy; }
    public void setCreatedBy(User createdBy)    { this.createdBy = createdBy; }
    public java.time.LocalDateTime getCreatedAt(){ return createdAt; }
}
