package com.smartlandanalysis.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartlandanalysis.dto.LandPlotResponseDTO;
import com.smartlandanalysis.dto.UserResponseDTO;
import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.User;
import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.GeoRegion;
import com.smartlandanalysis.repository.LandPlotRepository;
import com.smartlandanalysis.repository.LandSegmentRepository;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import com.smartlandanalysis.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

/**
 * LandPlotService — manages creation and retrieval of land plot records.
 *
 * Supports two region definition modes:
 *   CIRCULAR : lat + lng + areaHectares  (default)
 *   POLYGON  : polygonCoordinatesJson    (user draws on map)
 *
 * Validation rules:
 *   - Coordinates must be within valid geographic ranges
 *   - Area must be positive and ≤ 10 000 ha (system limit)
 *   - Polygon JSON must be present and parseable when regionType=POLYGON
 */
@Service
public class LandPlotService {

    private static final double MAX_AREA_HECTARES = 10_000.0;

    private final LandPlotRepository         landPlotRepository;
    private final UserRepository             userRepository;
    private final LandSegmentRepository      landSegmentRepository;
    private final SuitabilityResultRepository suitabilityResultRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public LandPlotService(LandPlotRepository landPlotRepository,
                           UserRepository userRepository,
                           LandSegmentRepository landSegmentRepository,
                           SuitabilityResultRepository suitabilityResultRepository) {
        this.landPlotRepository          = landPlotRepository;
        this.userRepository              = userRepository;
        this.landSegmentRepository       = landSegmentRepository;
        this.suitabilityResultRepository  = suitabilityResultRepository;
    }

    // ─── Create ───────────────────────────────────────────────────────────────

    public LandPlotResponseDTO createLandPlot(Long userId, LandPlot landPlot) {

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new CustomException("User not found: " + userId));

        validateLandPlot(landPlot);

        landPlot.setCreatedBy(user);
        LandPlot saved = landPlotRepository.save(landPlot);
        return mapToDTO(saved);
    }

    // ─── Retrieve ─────────────────────────────────────────────────────────────

    public List<LandPlotResponseDTO> getLandPlotsByUser(Long userId) {
        return landPlotRepository.findByCreatedById(userId)
                .stream()
                .map(this::mapToDTO)
                .collect(Collectors.toList());
    }

    public LandPlotResponseDTO getLandPlotById(Long landPlotId) {
        LandPlot plot = landPlotRepository.findById(landPlotId)
                .orElseThrow(() -> new CustomException("Land plot not found: " + landPlotId));
        return mapToDTO(plot);
    }

    // ── Step 2: Delete land plot (cascades to segments and results) ───────────
    @org.springframework.transaction.annotation.Transactional
    public void deleteLandPlot(Long landPlotId, Long requestingUserId) {
        LandPlot plot = landPlotRepository.findById(landPlotId)
                .orElseThrow(() -> new CustomException("Land plot not found: " + landPlotId));

        // Ownership check — users may only delete their own plots
        if (!plot.getCreatedBy().getId().equals(requestingUserId)) {
            throw new CustomException("You do not have permission to delete this plot.");
        }

        // Delete in dependency order: results → segments → plot
        suitabilityResultRepository.deleteBySegmentLandPlotId(landPlotId);
        landSegmentRepository.deleteByLandPlotId(landPlotId);
        landPlotRepository.delete(plot);
    }
    // ─────────────────────────────────────────────────────────────────────────

    // ─── Validation ───────────────────────────────────────────────────────────

    private void validateLandPlot(LandPlot landPlot) {

        double lat = landPlot.getLatitude();
        double lng = landPlot.getLongitude();

        if (lat < -90 || lat > 90)
            throw new CustomException("Invalid latitude: " + lat + ". Must be in [-90, 90].");
        if (lng < -180 || lng > 180)
            throw new CustomException("Invalid longitude: " + lng + ". Must be in [-180, 180].");

        boolean isPolygon = "POLYGON".equalsIgnoreCase(landPlot.getRegionType());

        if (isPolygon) {
            if (landPlot.getPolygonCoordinatesJson() == null
                    || landPlot.getPolygonCoordinatesJson().isBlank())
                throw new CustomException(
                    "polygonCoordinatesJson is required when regionType is POLYGON.");

            GeoRegion polygonRegion = buildPolygonRegion(landPlot.getPolygonCoordinatesJson());
            if (polygonRegion.getAreaHectares() <= 0)
                throw new CustomException("Polygon area must be greater than 0 hectares.");
            if (polygonRegion.getAreaHectares() > MAX_AREA_HECTARES)
                throw new CustomException(
                    "Area " + polygonRegion.getAreaHectares() + " ha exceeds maximum of "
                    + MAX_AREA_HECTARES + " ha.");

            landPlot.setArea(polygonRegion.getAreaHectares());
            landPlot.setLatitude(polygonRegion.getCenterLat());
            landPlot.setLongitude(polygonRegion.getCenterLng());
            landPlot.setRegionType("POLYGON");
        } else {
            if (landPlot.getArea() <= 0)
                throw new CustomException("Area must be greater than 0 hectares.");
            if (landPlot.getArea() > MAX_AREA_HECTARES)
                throw new CustomException(
                    "Area " + landPlot.getArea() + " ha exceeds maximum of "
                    + MAX_AREA_HECTARES + " ha.");
            landPlot.setRegionType("CIRCULAR");
        }
    }

    // ─── Mapping ──────────────────────────────────────────────────────────────

    private GeoRegion buildPolygonRegion(String polygonJson) {
        try {
            List<List<Double>> raw = objectMapper.readValue(
                    polygonJson, new TypeReference<List<List<Double>>>() {});

            List<GeoCoordinate> vertices = raw.stream()
                    .filter(pair -> pair != null && pair.size() >= 2)
                    .map(pair -> new GeoCoordinate(pair.get(0), pair.get(1)))
                    .collect(Collectors.toList());

            return new GeoRegion(vertices);
        } catch (IllegalArgumentException e) {
            throw new CustomException(e.getMessage());
        } catch (Exception e) {
            throw new CustomException("Invalid polygonCoordinatesJson. Expected [[lat,lng], ...].");
        }
    }

    private LandPlotResponseDTO mapToDTO(LandPlot plot) {
        User user = plot.getCreatedBy();
        UserResponseDTO userDTO = new UserResponseDTO(
                user.getId(), user.getName(), user.getEmail(), user.getRole());

        return new LandPlotResponseDTO(
                plot.getId(),
                plot.getLatitude(),
                plot.getLongitude(),
                plot.getArea(),
                plot.getRegionType(),
                plot.getPolygonCoordinatesJson(),
                userDTO
        );
    }
}
