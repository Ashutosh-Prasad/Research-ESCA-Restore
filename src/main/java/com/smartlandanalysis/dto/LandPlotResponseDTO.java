package com.smartlandanalysis.dto;

/**
 * Response DTO for a land plot.
 * Includes regionType so clients know whether to render a circle or polygon.
 */
public class LandPlotResponseDTO {

    private final Long            id;
    private final double          latitude;
    private final double          longitude;
    private final double          area;
    private final String          regionType;
    private final String          polygonCoordinatesJson;
    private final UserResponseDTO createdBy;

    public LandPlotResponseDTO(Long id, double latitude, double longitude,
                                double area, String regionType,
                                String polygonCoordinatesJson,
                                UserResponseDTO createdBy) {
        this.id                      = id;
        this.latitude                = latitude;
        this.longitude               = longitude;
        this.area                    = area;
        this.regionType              = regionType;
        this.polygonCoordinatesJson  = polygonCoordinatesJson;
        this.createdBy               = createdBy;
    }

    public Long            getId()                     { return id; }
    public double          getLatitude()               { return latitude; }
    public double          getLongitude()              { return longitude; }
    public double          getArea()                   { return area; }
    public String          getRegionType()             { return regionType; }
    public String          getPolygonCoordinatesJson() { return polygonCoordinatesJson; }
    public UserResponseDTO getCreatedBy()              { return createdBy; }
}
