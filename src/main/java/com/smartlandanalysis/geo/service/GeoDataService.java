package com.smartlandanalysis.geo.service;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.RawGeoData;
import com.smartlandanalysis.geo.hazard.WmsHazardClient;
import com.smartlandanalysis.geo.surface.SurfaceAssessment;
import com.smartlandanalysis.geo.surface.SurfaceClassifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.function.Supplier;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.time.Duration;
import java.util.concurrent.Callable;

/**
 * GeoDataService — Coordinate-based environmental data acquisition layer.
 *
 * STEP 2: NASA POWER CROSS-VALIDATION (Method 1)
 * ─────────────────────────────────────────────────────────────────────────────
 * In real-API mode, after fetching climate data from Open-Meteo, the service
 * independently queries the NASA POWER climatology API for the same coordinate.
 *
 * NASA POWER (Prediction of Worldwide Energy Resources):
 *   - URL: https://power.larc.nasa.gov/api/temporal/climatology/point
 *   - Data: 30-year satellite-derived climate averages (MERRA-2 reanalysis)
 *   - Free, no API key, no rate limit (reasonable use)
 *   - Coverage: Global, 0.5° × 0.5° grid
 *
 * Cross-validation rules:
 *   |rainfall_openmeteo - rainfall_nasa| > 300mm  → confidence penalty -0.10
 *   |temp_openmeteo - temp_nasa|         > 3.0°C  → confidence penalty -0.08
 *   Both disagreements present                     → penalty -0.15 (capped)
 *   Sources agree within tolerance                 → no penalty
 *
 * TERRAIN HAZARD LOGIC (agronomically correct):
 * ─────────────────────────────────────────────────────────────────────────────
 *   (a) slope > 20°                       — erosion/landslide risk
 *   (b) elevation < 15m                   — coastal/riparian flood risk
 *   (c) rainfall > 2200mm AND slope < 3°  — ponding/waterlogging risk
 *
 * DATA CONFIDENCE LEVELS:
 * ─────────────────────────────────────────────────────────────────────────────
 *   0.90 — normal terrain, sources agree
 *   0.75 — high elevation (>500m): sensor interpolation error
 *   0.65 — terrain hazard present
 *   0.55 — high elevation + hazard
 *   −0.10 to −0.15 — cross-validation disagreement penalty (applied on top)
 *   Minimum: 0.40 (always provide some score, never fully discard)
 */
@Service
public class GeoDataService {

    private static final Logger log = LoggerFactory.getLogger(GeoDataService.class);

    // ── Terrain hazard thresholds ──────────────────────────────────────────
    private static final double SLOPE_HAZARD_THRESHOLD    = 20.0;
    private static final double LOW_ELEVATION_FLOOD_LIMIT = 15.0;
    private static final double HIGH_RAINFALL_PONDING     = 2200.0;
    private static final double FLAT_SLOPE_PONDING        = 3.0;
    private static final double HIGH_ELEVATION_THRESHOLD  = 500.0;

    // Flood false-positive reduction (India-focused, but globally reasonable)
    private static final double FLOOD_WET_CLIMATE_MM      = 1600.0;
    private static final double FLOOD_STRICT_ELEVATION_M  = 8.0;
    private static final double WATER_NEARBY_RADIUS_M     = 600.0;

    // ── Step 2: Cross-validation thresholds ───────────────────────────────
    private static final double CV_RAINFALL_THRESHOLD_MM  = 300.0;
    private static final double CV_TEMP_THRESHOLD_C       = 3.0;
    private static final double CV_RAINFALL_PENALTY       = 0.10;
    private static final double CV_TEMP_PENALTY           = 0.08;
    private static final double CV_BOTH_PENALTY           = 0.15;
    private static final double MIN_CONFIDENCE            = 0.40;

    @Value("${geo.use-real-apis:false}")
    private boolean useRealApis;

    @Value("${ml.service.url:http://localhost:5000}")
    private String mlServiceUrl;

    @Value("${surface.ml.enabled:false}")
    private boolean surfaceMlEnabled;

    @Value("${hazard.external.enabled:false}")
    private boolean externalHazardEnabled;

    @Value("${hazard.external.override-enabled:false}")
    private boolean externalHazardOverrideEnabled;

    /**
     * Heuristic terrain signals are useful for review, but they are not an
     * authoritative disaster inventory. Keep them out of hard exclusions unless
     * a deployment intentionally opts in and documents the rule set.
     */
    @Value("${hazard.heuristic-hard-exclusion.enabled:false}")
    private boolean heuristicHazardHardExclusionEnabled;

    @Value("${hazard.external.url-template:}")
    private String externalHazardUrlTemplate;

    @Value("${surface.secondary.enabled:false}")
    private boolean secondarySurfaceEnabled;

    @Value("${surface.secondary.url-template:}")
    private String secondarySurfaceUrlTemplate;

    @Value("${surface.external.enabled:false}")
    private boolean externalSurfaceEnabled;

    @Value("${surface.external.url-template:}")
    private String externalSurfaceUrlTemplate;

    @Value("${hazard.external.flood-positive-regex:}")
    private String externalFloodPositiveRegex;

    @Value("${hazard.external.flood-negative-regex:}")
    private String externalFloodNegativeRegex;

    @Value("${hazard.external.landslide-positive-regex:}")
    private String externalLandslidePositiveRegex;

    @Value("${hazard.external.landslide-negative-regex:}")
    private String externalLandslideNegativeRegex;

    // ── Official WMS hazard sources (India-first; feature-flagged) ───────────

    @Value("${hazard.wms.enabled:false}")
    private boolean hazardWmsEnabled;

    @Value("${hazard.wms.query-buffer-metres:120}")
    private double hazardWmsQueryBufferMetres;

    @Value("${hazard.wms.flood.base-url:}")
    private String floodWmsBaseUrl;

    @Value("${hazard.wms.flood.layers:}")
    private String floodWmsLayersCsv;

    @Value("${hazard.wms.landslide.base-url:}")
    private String landslideWmsBaseUrl;

    @Value("${hazard.wms.landslide.layers:}")
    private String landslideWmsLayersCsv;

    @Value("${geo.real-api-probe.enabled:false}")
    private boolean realApiProbeEnabled;

    private final RestTemplate restTemplate;
    private final WmsHazardClient wmsHazardClient;
    private final CircuitBreaker defaultCircuitBreaker;
    private final Retry defaultRetry;
    @Autowired
    @Qualifier("openMeteoCircuitBreaker")
    private CircuitBreaker openMeteoCircuitBreaker;
    @Autowired
    @Qualifier("openMeteoRetry")
    private Retry openMeteoRetry;

    @Autowired
    @Qualifier("soilGridsCircuitBreaker")
    private CircuitBreaker soilGridsCircuitBreaker;
    @Autowired
    @Qualifier("soilGridsRetry")
    private Retry soilGridsRetry;

    @Autowired
    @Qualifier("overpassCircuitBreaker")
    private CircuitBreaker overpassCircuitBreaker;
    @Autowired
    @Qualifier("overpassRetry")
    private Retry overpassRetry;

    @Autowired
    @Qualifier("nasaCircuitBreaker")
    private CircuitBreaker nasaCircuitBreaker;
    @Autowired
    @Qualifier("nasaRetry")
    private Retry nasaRetry;

    public GeoDataService() {
        this(new RestTemplate(getTimeoutRequestFactory()));
    }

    GeoDataService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
        this.wmsHazardClient = new WmsHazardClient(restTemplate);
        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.custom()
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .permittedNumberOfCallsInHalfOpenState(2)
            .slidingWindowSize(10)
            .build();
        this.defaultCircuitBreaker = CircuitBreaker.of("geo-default", cbCfg);

        RetryConfig retryCfg = RetryConfig.custom()
            .maxAttempts(3)
            .waitDuration(Duration.ofMillis(200))
            .build();
        this.defaultRetry = Retry.of("geo-default", retryCfg);
    }

    /**
     * Autowired constructor used when Spring provides resilience beans.
     * Keeps backward-compatibility with the single-arg constructor used in tests.
     */
    public GeoDataService(RestTemplate restTemplate, CircuitBreaker circuitBreaker, Retry retry) {
        this.restTemplate = restTemplate;
        this.wmsHazardClient = new WmsHazardClient(restTemplate);
        this.defaultCircuitBreaker = circuitBreaker != null ? circuitBreaker : createDefaultCircuitBreaker();
        this.defaultRetry = retry != null ? retry : createDefaultRetry();
    }

    private CircuitBreaker createDefaultCircuitBreaker() {
        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.custom()
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(2)
                .slidingWindowSize(10)
                .build();
        return CircuitBreaker.of("geo-default", cbCfg);
    }

    private Retry createDefaultRetry() {
        RetryConfig retryCfg = RetryConfig.custom()
                .maxAttempts(3)
                .waitDuration(Duration.ofMillis(200))
                .build();
        return Retry.of("geo-default", retryCfg);
    }

    private static SimpleClientHttpRequestFactory getTimeoutRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(15_000);
        return factory;
    }

    public void setSecondarySurfaceEnabled(boolean secondarySurfaceEnabled) {
        this.secondarySurfaceEnabled = secondarySurfaceEnabled;
    }

    public void setSecondarySurfaceUrlTemplate(String secondarySurfaceUrlTemplate) {
        this.secondarySurfaceUrlTemplate = secondarySurfaceUrlTemplate;
    }

    public void setExternalSurfaceEnabled(boolean externalSurfaceEnabled) {
        this.externalSurfaceEnabled = externalSurfaceEnabled;
    }

    public void setExternalSurfaceUrlTemplate(String externalSurfaceUrlTemplate) {
        this.externalSurfaceUrlTemplate = externalSurfaceUrlTemplate;
    }

    // Exposed for test harnesses to toggle real-API mode.
    public void setUseRealApis(boolean useRealApis) {
        this.useRealApis = useRealApis;
    }

    // ─── Public API ──────────────────────────────────────────────────────────

    public RawGeoData fetchData(GeoCoordinate coord) {
        if (useRealApis) {
            try {
                return fetchFromRealApis(coord);
            } catch (Exception e) {
                log.warn("Real API fetch failed for {}. Returning unverified partial evidence. Reason: {}",
                         coord, e.getMessage());
                return generateUnavailableData(coord, e.getMessage());
            }
        }
        return generateMockData(coord);
    }

    RawGeoData generateUnavailableData(GeoCoordinate coord, String failureReason) {
        String reason = failureReason == null || failureReason.isBlank()
                ? "live geo-data sources were unavailable"
                : "live geo-data sources were unavailable: " + failureReason;
        String provenanceJson = buildProvenanceMetadataJson(
                false,
                false,
                null,
                false,
                null,
                "UNKNOWN",
                "UNKNOWN",
                null,
                null,
                null,
                null,
                "recommendation blocked: verified real-source evidence is required before a recommendation is shown"
        );

        return new RawGeoData(
                coord, 0.0, 0.0, "UNKNOWN",
                0.0, 0.0, 0.0, 0.0,
                "UNKNOWN", false, 0.0, reason,
                "UNKNOWN", 0.0, 0.0, reason,
                null, null, null,
                null, null, null, null,
                false,
                "PARTIAL",
                provenanceJson
        );
    }

    // ─── Real-API pipeline ───────────────────────────────────────────────────

    private RawGeoData fetchFromRealApis(GeoCoordinate coord) {
        // Lightweight probe (feature-flagged): if the primary climate source is
        // unreachable repeatedly, short-circuit and return a PARTIAL/unavailable
        // data bundle so callers receive a timely response instead of hanging.
        if (realApiProbeEnabled) {
            try {
                Object probe = callWithRetries(() -> restTemplate.getForObject(buildOpenMeteoUrl(coord), Map.class), "OpenMeteoProbe", 2);
                if (probe == null) {
                    log.warn("Open-Meteo probe failed for {}. Aborting real-API fetch.", coord);
                    return generateUnavailableData(coord, "Open-Meteo unreachable after retries");
                }
            } catch (Exception e) {
                log.warn("Open-Meteo probe raised unexpected exception for {}: {}", coord, e.getMessage());
                return generateUnavailableData(coord, e.getMessage());
            }
        }

        ElevationSlope elevationSlope = computeElevationAndSlope(coord);
        double elevation  = elevationSlope.elevation();
        double[] omClimate = fetchOpenMeteoClimate(coord);   // [rainfall, temp]
        String soilType   = fetchSoilType(coord);
        double slope      = elevationSlope.slope();
        double ndvi       = estimateNdviFromClimate(omClimate[0], omClimate[1]);
        String landUseType = fetchLandUseType(coord, ndvi);

        boolean waterNearby = false;
        if (elevation < 25.0 && slope < 6.0 && (landUseType == null || !landUseType.equalsIgnoreCase("WATER"))) {
            waterNearby = isWaterNearbyFromOverpass(coord);
        }

        SurfaceAssessment surface = SurfaceAssessment.unknown();
        boolean surfaceEvidenceAvailable = false;
        String secondarySurfaceSource = null;
        String secondarySurfaceAgreement = null;
        String externalSurfaceSource = null;
        String externalSurfaceAgreement = null;
        try {
            SurfaceClassifier.SurfaceFeatures features = fetchSurfaceFeaturesFromOverpass(coord);
            // Prefer the already-computed hydrology proximity (if any) for consistency.
            SurfaceClassifier.SurfaceFeatures merged = new SurfaceClassifier.SurfaceFeatures(
                    waterNearby || features.waterNearby(),
                    features.majorRoadNearby(),
                    features.buildingNearby(),
                    features.pavedSurfaceNearby(),
                    features.industrialNearby(),
                    features.residentialNearby()
            );
            surface = SurfaceClassifier.assess(landUseType, ndvi, merged);
            surfaceEvidenceAvailable = true;
        } catch (Exception e) {
            log.debug("Surface classification failed for {}: {}", coord, e.getMessage());
        }

        if (secondarySurfaceEnabled && secondarySurfaceUrlTemplate != null && !secondarySurfaceUrlTemplate.isBlank()) {
            try {
                var secondary = fetchSecondarySurfaceSignal(coord);
                if (secondary != null) {
                    secondarySurfaceSource = secondary.source();
                    secondarySurfaceAgreement = secondary.agreement();
                }
            } catch (Exception e) {
                log.debug("Secondary surface lookup failed for {}: {}", coord, e.getMessage());
            }
        }

        if (externalSurfaceEnabled && externalSurfaceUrlTemplate != null && !externalSurfaceUrlTemplate.isBlank()) {
            try {
                var external = fetchExternalSurfaceSignal(coord);
                if (external != null) {
                    externalSurfaceSource = external.source();
                    externalSurfaceAgreement = external.agreement();
                }
            } catch (Exception e) {
                log.debug("External surface lookup failed for {}: {}", coord, e.getMessage());
            }
        }

        if (surfaceMlEnabled && surfaceEvidenceAvailable) {
            surface = refineSurfaceWithMl(
                    surface, landUseType, ndvi, coord, waterNearby,
                    elevation, slope, omClimate[0], omClimate[1]
            );
        }

        // Climate/elevation data cannot establish whether the point is concrete,
        // water, road, or usable soil. A failed surface query must therefore be
        // treated as unverified rather than inferred from the NDVI proxy.
        if (!surfaceEvidenceAvailable) {
            surface = new SurfaceAssessment(
                    "UNKNOWN", 0.0, 0.0,
                    "surface verification unavailable from the live geo-data source");
        }

        java.util.List<String> hazardReasons = computeHardHazardReasons(
                slope, elevation, omClimate[0], landUseType, waterNearby);

        ExternalHazardSignal external = null;
        if (hazardWmsEnabled) {
            external = fetchWmsHazardSignal(coord);
        }
        if (external == null && externalHazardEnabled) {
            external = fetchExternalHazardSignal(coord);
        }
        if (external != null) {
            hazardReasons = reconcileHazardsWithExternal(hazardReasons, external);
        }

        boolean hazard    = !hazardReasons.isEmpty();
        double confidence = computeDataConfidence(hazard, elevation);
        String hazardReasonText = hazard ? String.join("; ", hazardReasons) : null;
        String hazardVerificationSource = hazard
                ? inferHazardVerificationSource(hazardReasons, landUseType, waterNearby, omClimate[0], external)
                : null;

        // ── Step 2a: NASA POWER cross-validation ──────────────────────────
        double[] nasaClimate = fetchNASAPowerClimate(coord);
        boolean cvFlag       = false;
        Double cvNasaRainMm   = null;
        Double cvNasaTempC    = null;
        Double cvRainDiffMm   = null;
        Double cvTempDiffC    = null;

        if (nasaClimate != null) {
            double rainDiff = Math.abs(omClimate[0] - nasaClimate[0]);
            double tempDiff = Math.abs(omClimate[1] - nasaClimate[1]);
            cvNasaRainMm = nasaClimate[0];
            cvNasaTempC  = nasaClimate[1];
            cvRainDiffMm = rainDiff;
            cvTempDiffC  = tempDiff;
            boolean rainDisagree = rainDiff > CV_RAINFALL_THRESHOLD_MM;
            boolean tempDisagree = tempDiff > CV_TEMP_THRESHOLD_C;

            if (rainDisagree && tempDisagree) {
                confidence = Math.max(MIN_CONFIDENCE, confidence - CV_BOTH_PENALTY);
                cvFlag = true;
                log.info("CV disagreement at {}: rain diff={}mm, temp diff={}°C — confidence reduced to {}",
                         coord, Math.round(rainDiff), String.format("%.1f", tempDiff), String.format("%.2f", confidence));
            } else if (rainDisagree) {
                confidence = Math.max(MIN_CONFIDENCE, confidence - CV_RAINFALL_PENALTY);
                cvFlag = true;
                log.info("CV rainfall disagreement at {}: diff={}mm — confidence reduced to {}",
                         coord, Math.round(rainDiff), String.format("%.2f", confidence));
            } else if (tempDisagree) {
                confidence = Math.max(MIN_CONFIDENCE, confidence - CV_TEMP_PENALTY);
                cvFlag = true;
                log.info("CV temperature disagreement at {}: diff={}°C — confidence reduced to {}",
                         coord, String.format("%.1f", tempDiff), String.format("%.2f", confidence));
            } else {
                log.debug("CV sources agree for {} — no penalty", coord);
            }
        }
        // ──────────────────────────────────────────────────────────────────

        String provenanceJson = buildProvenanceMetadataJson(
                surfaceEvidenceAvailable,
                elevationSlope.verified(),
                external,
                hazardWmsEnabled,
                hazardVerificationSource,
                soilType,
                landUseType,
                secondarySurfaceSource,
                secondarySurfaceAgreement,
                externalSurfaceSource,
                externalSurfaceAgreement
        );

        return new RawGeoData(
                coord, elevation, slope, soilType,
                12.0, omClimate[0], omClimate[1], ndvi,
                landUseType, hazard, confidence, hazardReasonText,
                surface.surfaceType(), surface.imperviousScore(), surface.plantableProbability(),
                surface.nonPlantableReason(), hazardVerificationSource,
                external != null ? external.floodProne() : null,
                external != null ? external.landslideProne() : null,
                cvNasaRainMm, cvNasaTempC, cvRainDiffMm, cvTempDiffC,
                cvFlag,
                surfaceEvidenceAvailable && elevationSlope.verified() ? "REAL" : "PARTIAL",
                provenanceJson
        );
    }

    /**
     * Best-effort land-use classification.
     *
     * In real-API mode, uses OpenStreetMap Overpass API to infer landuse type.
     * If Overpass is unavailable, falls back to a conservative NDVI-based heuristic.
     *
     * Return values are coarse and stable (for UI + feasibility messaging):
     *   FARMLAND | FOREST | GRASSLAND | URBAN | WATER | UNKNOWN
     */
    @SuppressWarnings("unchecked")
    private String fetchLandUseType(GeoCoordinate coord, double ndviProxy) {
        String overpass = fetchLandUseTypeFromOverpass(coord);
        if (overpass != null) return overpass;
        return inferLandUseTypeFromNdvi(ndviProxy);
    }

    @SuppressWarnings("unchecked")
    private String fetchLandUseTypeFromOverpass(GeoCoordinate coord) {
        try {
            String query = "[out:json][timeout:8];("
                    + "way(around:250," + coord.getLatitude() + "," + coord.getLongitude() + ")[landuse];"
                    + "relation(around:250," + coord.getLatitude() + "," + coord.getLongitude() + ")[landuse];"
                    + "way(around:250," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural];"
                    + "relation(around:250," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural];"
                    + ");out tags 1;";

            String url = UriComponentsBuilder
                    .fromHttpUrl("https://overpass-api.de/api/interpreter")
                    .queryParam("data", query)
                    .toUriString();

            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response != null) {
                java.util.List<?> elements = (java.util.List<?>) response.get("elements");
                if (elements != null && !elements.isEmpty()) {
                    Map<String, Object> first = (Map<String, Object>) elements.get(0);
                    Map<String, Object> tags = (Map<String, Object>) first.get("tags");
                    if (tags != null) {
                        Object landuse = tags.get("landuse");
                        Object natural = tags.get("natural");
                        String v = landuse instanceof String ? ((String) landuse) : (natural instanceof String ? ((String) natural) : null);
                        if (v != null) return normaliseLandUse(v);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Land use fetch failed for {}: {}", coord, e.getMessage());
        }
        return null;
    }

    private String normaliseLandUse(String raw) {
        String v = raw.toLowerCase().trim();
        return switch (v) {
            case "farmland", "farm", "orchard", "vineyard", "plant_nursery", "greenhouse_horticulture" -> "FARMLAND";
            case "forest", "wood", "scrub" -> "FOREST";
            case "grassland", "meadow" -> "GRASSLAND";
            case "residential", "industrial", "commercial", "retail", "construction" -> "URBAN";
            case "water", "wetland" -> "WATER";
            default -> "UNKNOWN";
        };
    }

    // ── Step 2a: NASA POWER climatology API ─────────────────────────────────
    /**
     * Fetches 30-year climate averages from NASA POWER API.
     *
     * API: https://power.larc.nasa.gov/api/temporal/climatology/point
     * Parameters:
     *   T2M  — temperature at 2m (annual mean, °C)
     *   PRECTOTCORR — bias-corrected precipitation (mm/year)
     *
     * Returns [annualRainfall_mm, meanTemp_C] or null if API unavailable.
     * Null return means cross-validation is skipped (no penalty applied).
     */
    @SuppressWarnings("unchecked")
    private double[] fetchNASAPowerClimate(GeoCoordinate coord) {
        try {
            String url = UriComponentsBuilder
                    .fromHttpUrl("https://power.larc.nasa.gov/api/temporal/climatology/point")
                    .queryParam("parameters",  "T2M,PRECTOTCORR")
                    .queryParam("community",   "AG")
                    .queryParam("longitude",   coord.getLongitude())
                    .queryParam("latitude",    coord.getLatitude())
                    .queryParam("format",      "JSON")
                    .toUriString();

            Map<String, Object> response = callWithResilience(() -> restTemplate.getForObject(url, Map.class), "NASA_POWER", 2, nasaCircuitBreaker, nasaRetry);
            if (response == null) return null;

            Map<String, Object> properties = (Map<String, Object>) response.get("properties");
            if (properties == null) return null;

            Map<String, Object> parameter = (Map<String, Object>) properties.get("parameter");
            if (parameter == null) return null;

            // T2M: monthly values; key "ANN" = annual mean
            Map<String, Object> t2m  = (Map<String, Object>) parameter.get("T2M");
            Map<String, Object> prec = (Map<String, Object>) parameter.get("PRECTOTCORR");

            if (t2m == null || prec == null) return null;

            Object annTemp = t2m.get("ANN");
            Object annPrec = prec.get("ANN");

            if (!(annTemp instanceof Number) || !(annPrec instanceof Number)) return null;

            double tempC       = ((Number) annTemp).doubleValue();
            // NASA POWER PRECTOTCORR is in mm/day — convert to annual mm
            double rainfallMm  = ((Number) annPrec).doubleValue() * 365.0;

            return new double[]{ rainfallMm, tempC };

        } catch (Exception e) {
            log.debug("NASA POWER fetch failed for {}: {}", coord, e.getMessage());
            return null;  // graceful degradation — skip cross-validation
        }
    }

    // ── Open-Meteo climate fetch ─────────────────────────────────────────────

    String buildOpenMeteoUrl(GeoCoordinate coord) {
        return UriComponentsBuilder
                .fromHttpUrl("https://api.open-meteo.com/v1/forecast")
                .queryParam("latitude",  coord.getLatitude())
                .queryParam("longitude", coord.getLongitude())
                .queryParam("daily",     "precipitation_sum,temperature_2m_mean")
                .queryParam("timezone",  "auto")
                .queryParam("past_days", "93")
                .toUriString();
    }

    @SuppressWarnings("unchecked")
    private double[] fetchOpenMeteoClimate(GeoCoordinate coord) {
        String url = buildOpenMeteoUrl(coord);

        try {
            Map<String, Object> response = callWithResilience(() -> restTemplate.getForObject(url, Map.class), "OPEN_METEO", 2, openMeteoCircuitBreaker, openMeteoRetry);
            if (response == null) return new double[]{900.0, 27.0};

            Map<String, Object> daily = (Map<String, Object>) response.get("daily");
            if (daily == null) return new double[]{900.0, 27.0};

            java.util.List<Double> precip = (java.util.List<Double>) daily.get("precipitation_sum");
            java.util.List<Double> temp   = (java.util.List<Double>) daily.get("temperature_2m_mean");

            double totalRain = precip.stream().filter(v -> v != null).mapToDouble(Double::doubleValue).sum();
            double avgTemp   = temp.stream().filter(v -> v != null).mapToDouble(Double::doubleValue).average().orElse(27.0);

            return new double[]{totalRain, avgTemp};
        } catch (Exception e) {
            log.warn("Open-Meteo climate fetch failed: {}", e.getMessage());
            return new double[]{900.0, 27.0};
        }
    }

    // ── Open-Elevation fetch ─────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private double fetchElevation(GeoCoordinate coord) {
        try {
            String url = UriComponentsBuilder
                    .fromHttpUrl("https://api.open-elevation.com/api/v1/lookup")
                    .queryParam("locations", coord.getLatitude() + "," + coord.getLongitude())
                    .toUriString();

            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response == null) return Double.NaN;

            java.util.List<?> results = (java.util.List<?>) response.get("results");
            if (results == null || results.isEmpty()) return Double.NaN;

            Map<String, Object> first = (Map<String, Object>) results.get(0);
            Object elev = first.get("elevation");
            return elev instanceof Number ? ((Number) elev).doubleValue() : Double.NaN;
        } catch (Exception e) {
            log.debug("Single-point elevation fetch failed for {}: {}", coord, e.getMessage());
            return Double.NaN;
        }
    }

    // ── SoilGrids fetch ──────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private String fetchSoilType(GeoCoordinate coord) {
        String url = UriComponentsBuilder
                .fromHttpUrl("https://rest.isric.org/soilgrids/v2.0/properties/query")
                .queryParam("lon", coord.getLongitude())
                .queryParam("lat", coord.getLatitude())
                .queryParam("property", "wv0033")
                .queryParam("depth", "0-5cm")
                .queryParam("value", "mean")
                .toUriString();

        try {
            Map<String, Object> response = callWithResilience(() -> restTemplate.getForObject(url, Map.class), "SOILGRIDS", 2, soilGridsCircuitBreaker, soilGridsRetry);
            if (response == null) return "loamy";

            Map<String, Object> props = (Map<String, Object>) response.get("properties");
            if (props == null) return "loamy";

            java.util.List<?> layers = (java.util.List<?>) props.get("layers");
            if (layers == null || layers.isEmpty()) return "loamy";

            Map<String, Object> layer   = (Map<String, Object>) layers.get(0);
            java.util.List<?> depths    = (java.util.List<?>) layer.get("depths");
            if (depths == null || depths.isEmpty()) return "loamy";

            Map<String, Object> depth   = (Map<String, Object>) depths.get(0);
            Map<String, Object> values  = (Map<String, Object>) depth.get("values");
            if (values == null) return "loamy";

            Object mean = values.get("mean");
            if (mean instanceof Number) {
                double v = ((Number) mean).doubleValue();
                if (v > 350) return "clay";
                if (v < 150) return "sandy";
                return "loamy";
            }
        } catch (Exception e) {
            log.warn("Soil fetch failed: {}", e.getMessage());
        }
        return "loamy";
    }

    // ─── Mock data generator (deterministic, coordinate-seeded) ─────────────

    /**
     * Generates deterministic mock geo-environmental data seeded by coordinates.
     * Used when geo.use-real-apis=false (default/offline mode).
     *
     * Cross-validation flag is always false in mock mode
     * (no independent source to compare against).
     */
    public RawGeoData generateMockData(GeoCoordinate coord) {

        long seed = Double.doubleToLongBits(coord.getLatitude()  * 73_856_093L
                                          + coord.getLongitude() * 19_349_669L);
        java.util.Random rng = new java.util.Random(seed);

        double elevation = 20   + rng.nextDouble() * 430;
        double slope     = rng.nextDouble() * 22;
        double rainfall  = 500  + rng.nextDouble() * 2000;
        double tempC     = 18   + rng.nextDouble() * 20;
        double ndvi      = 0.15 + rng.nextDouble() * 0.75;
        double soc       = 5    + rng.nextDouble() * 30;

        String landUseType = inferLandUseTypeFromNdvi(ndvi);
        SurfaceAssessment surface = SurfaceClassifier.assess(
                landUseType, ndvi,
                new SurfaceClassifier.SurfaceFeatures(
                        "WATER".equalsIgnoreCase(landUseType),
                        false, false, false, false, "URBAN".equalsIgnoreCase(landUseType)
                )
        );

        java.util.List<String> hazardReasons =
                computeTerrainHazardReasons(slope, elevation, rainfall, landUseType, surface.surfaceType().equals("WATER"));
        boolean hazard   = !hazardReasons.isEmpty();
        String hazardReasonText = hazard ? String.join("; ", hazardReasons) : null;
        String hazardVerificationSource = hazard ? inferHazardVerificationSource(hazardReasons, landUseType, false, rainfall, null) : null;

        String[] soils   = {"clay", "sandy", "loamy"};
        String soilType  = soils[rng.nextInt(soils.length)];

        double confidence = computeDataConfidence(hazard, elevation);

        String provenanceJson = buildProvenanceMetadataJson(
                false,
                false,
                null,
                false,
                hazardVerificationSource,
                soilType,
                landUseType,
                null,
                null,
                null,
                null
        );

        // Cross-validation flag always false in mock mode
        return new RawGeoData(
                coord, elevation, slope, soilType,
                soc, rainfall, tempC, ndvi,
                landUseType,
                hazard, confidence, hazardReasonText,
                surface.surfaceType(), surface.imperviousScore(), surface.plantableProbability(),
                surface.nonPlantableReason(), hazardVerificationSource,
                null, null,
                null, null, null, null,
                false,
                "MOCK",
                provenanceJson
        );
    }

    private String inferLandUseTypeFromNdvi(double ndviProxy) {
        // Conservative offline heuristic: low NDVI indicates impervious/built; high NDVI indicates dense vegetation.
        if (ndviProxy < 0.10) return "URBAN";
        if (ndviProxy > 0.65) return "FOREST";
        return "FARMLAND";
    }

    private String buildProvenanceMetadataJson(boolean surfaceEvidenceAvailable,
                                               boolean terrainEvidenceAvailable,
                                               ExternalHazardSignal external,
                                               boolean hazardWmsEnabled,
                                               String hazardVerificationSource,
                                               String soilType,
                                               String landUseType,
                                               String secondarySurfaceSource,
                                               String secondarySurfaceAgreement,
                                               String externalSurfaceSource,
                                               String externalSurfaceAgreement) {
        return buildProvenanceMetadataJson(
                surfaceEvidenceAvailable,
                terrainEvidenceAvailable,
                external,
                hazardWmsEnabled,
                hazardVerificationSource,
                soilType,
                landUseType,
                secondarySurfaceSource,
                secondarySurfaceAgreement,
                externalSurfaceSource,
                externalSurfaceAgreement,
                null
        );
    }

    private String buildProvenanceMetadataJson(boolean surfaceEvidenceAvailable,
                                               boolean terrainEvidenceAvailable,
                                               ExternalHazardSignal external,
                                               boolean hazardWmsEnabled,
                                               String hazardVerificationSource,
                                               String soilType,
                                               String landUseType,
                                               String secondarySurfaceSource,
                                               String secondarySurfaceAgreement,
                                               String externalSurfaceSource,
                                               String externalSurfaceAgreement,
                                               String explicitSurfaceAgreement) {
        return buildProvenanceMetadataJson(
                surfaceEvidenceAvailable,
                terrainEvidenceAvailable,
                external,
                hazardWmsEnabled,
                hazardVerificationSource,
                soilType,
                landUseType,
                secondarySurfaceSource,
                secondarySurfaceAgreement,
                externalSurfaceSource,
                externalSurfaceAgreement,
                explicitSurfaceAgreement,
                null
        );
    }

    private String buildProvenanceMetadataJson(boolean surfaceEvidenceAvailable,
                                               boolean terrainEvidenceAvailable,
                                               ExternalHazardSignal external,
                                               boolean hazardWmsEnabled,
                                               String hazardVerificationSource,
                                               String soilType,
                                               String landUseType,
                                               String secondarySurfaceSource,
                                               String secondarySurfaceAgreement,
                                               String externalSurfaceSource,
                                               String externalSurfaceAgreement,
                                               String explicitSurfaceAgreement,
                                               String recommendationBlockReason) {
        java.util.Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        metadata.put("sourceVersion", "2026.07.31");
        metadata.put("timestampUtc", java.time.Instant.now().toString());
        metadata.put("surfaceValidationSource", surfaceEvidenceAvailable ? "OVERPASS_OSM_SURFACE" : "UNAVAILABLE");
        metadata.put("surfaceValidationSourceSecondary", surfaceEvidenceAvailable ? "OVERPASS_OSM_LANDUSE" : "UNAVAILABLE");
        metadata.put("secondarySurfaceValidationSource", secondarySurfaceSource == null ? "UNAVAILABLE" : secondarySurfaceSource);
        metadata.put("secondarySurfaceAgreement", secondarySurfaceAgreement == null ? "unavailable" : secondarySurfaceAgreement);
        metadata.put("externalSurfaceValidationSource", externalSurfaceSource == null ? "UNAVAILABLE" : externalSurfaceSource);
        metadata.put("externalSurfaceAgreement", externalSurfaceAgreement == null ? "unavailable" : externalSurfaceAgreement);
        String effectiveSurfaceAgreement = explicitSurfaceAgreement == null || explicitSurfaceAgreement.isBlank()
                ? (surfaceEvidenceAvailable
                    ? (secondarySurfaceAgreement != null || externalSurfaceAgreement != null
                        ? "surface-evidence-agrees"
                        : "independent-surface-and-landuse-available")
                    : (secondarySurfaceAgreement != null || externalSurfaceAgreement != null
                        ? "independent-surface-signal-available"
                        : "unavailable"))
                : explicitSurfaceAgreement;
        metadata.put("surfaceAgreement", effectiveSurfaceAgreement);
        metadata.put("terrainValidationSource", terrainEvidenceAvailable ? "OPEN_ELEVATION_GRADIENT" : "UNAVAILABLE");
        metadata.put("hazardValidationSource", external != null ? external.source() : (hazardWmsEnabled ? "WMS_HAZARD" : "HEURISTIC"));
        metadata.put("hazardAgreement", external != null ? "external-signal-available" : "heuristic-only");
        metadata.put("hazardVerificationSource", hazardVerificationSource == null ? "HEURISTIC" : hazardVerificationSource);
        metadata.put("soilSource", soilType == null ? "UNKNOWN" : soilType);
        metadata.put("landUseSource", landUseType == null ? "UNKNOWN" : landUseType);
        metadata.put("recommendationBlockReason", recommendationBlockReason == null || recommendationBlockReason.isBlank()
                ? "recommendation blocked: verified real-source evidence is required before a recommendation is shown"
                : recommendationBlockReason);

        java.util.LinkedHashSet<String> supportedSourceSet = new java.util.LinkedHashSet<>(java.util.List.of(
                "OPEN_METEO",
                "NASA_POWER",
                "OVERPASS_OSM",
                "OPEN_ELEVATION",
                "SOILGRIDS",
                "WMS_HAZARD"
        ));
        if (secondarySurfaceSource != null && !secondarySurfaceSource.isBlank()) {
            supportedSourceSet.add("SECONDARY_SURFACE");
        }
        if (externalSurfaceSource != null && !externalSurfaceSource.isBlank()) {
            supportedSourceSet.add("EXTERNAL_SURFACE");
        }
        if (hazardVerificationSource != null && !hazardVerificationSource.isBlank()) {
            supportedSourceSet.add(hazardVerificationSource);
        }
        metadata.put("supportedSources", new java.util.ArrayList<>(supportedSourceSet));

        java.util.List<Map<String, Object>> evidenceSources = new java.util.ArrayList<>();
        evidenceSources.add(java.util.Map.of(
                "kind", "surface",
                "provider", surfaceEvidenceAvailable ? "OVERPASS_OSM_SURFACE" : "UNAVAILABLE",
                "status", surfaceEvidenceAvailable ? "present" : "unavailable",
                "agreement", effectiveSurfaceAgreement,
                "retrievedAtUtc", java.time.Instant.now().toString(),
                "version", "overpass-0.1",
                "normalizedResult", surfaceEvidenceAvailable ? "surface-evidence-available" : "unavailable",
                "requestReference", surfaceEvidenceAvailable ? "OVERPASS_OSM_SURFACE" : "UNAVAILABLE"
        ));
        String secondaryRequestReference = secondarySurfaceUrlTemplate == null || secondarySurfaceUrlTemplate.isBlank()
                ? "UNAVAILABLE"
                : secondarySurfaceUrlTemplate;
        if (secondarySurfaceSource != null) {
            evidenceSources.add(java.util.Map.of(
                    "kind", "secondary-surface",
                    "provider", secondarySurfaceSource,
                    "status", "present",
                    "agreement", secondarySurfaceAgreement == null ? "unavailable" : secondarySurfaceAgreement,
                    "retrievedAtUtc", java.time.Instant.now().toString(),
                    "version", "secondary-surface-0.1",
                    "normalizedResult", secondarySurfaceAgreement == null ? "unavailable" : secondarySurfaceAgreement,
                    "requestReference", secondaryRequestReference
            ));
        }
        String externalRequestReference = externalSurfaceUrlTemplate == null || externalSurfaceUrlTemplate.isBlank()
                ? "UNAVAILABLE"
                : externalSurfaceUrlTemplate;
        if (externalSurfaceSource != null) {
            evidenceSources.add(java.util.Map.of(
                    "kind", "external-surface",
                    "provider", externalSurfaceSource,
                    "status", "present",
                    "agreement", externalSurfaceAgreement == null ? "unavailable" : externalSurfaceAgreement,
                    "retrievedAtUtc", java.time.Instant.now().toString(),
                    "version", "external-surface-0.1",
                    "normalizedResult", externalSurfaceAgreement == null ? "unavailable" : externalSurfaceAgreement,
                    "requestReference", externalRequestReference
            ));
        }
        evidenceSources.add(java.util.Map.of(
                "kind", "terrain",
                "provider", terrainEvidenceAvailable ? "OPEN_ELEVATION_GRADIENT" : "UNAVAILABLE",
                "status", terrainEvidenceAvailable ? "present" : "unavailable",
                "agreement", terrainEvidenceAvailable ? "verified" : "unverified",
                "retrievedAtUtc", java.time.Instant.now().toString(),
                "version", "open-elevation-0.1",
                "normalizedResult", terrainEvidenceAvailable ? "terrain-evidence-available" : "unavailable",
                "requestReference", terrainEvidenceAvailable ? "OPEN_ELEVATION_GRADIENT" : "UNAVAILABLE"
        ));
        evidenceSources.add(java.util.Map.of(
                "kind", "hazard",
                "provider", external != null ? external.source() : (hazardWmsEnabled ? "WMS_HAZARD" : "HEURISTIC"),
                "status", external != null || hazardWmsEnabled ? "present" : "heuristic-only",
                "agreement", external != null ? "external-signal-available" : "heuristic-only",
                "retrievedAtUtc", java.time.Instant.now().toString(),
                "version", "hazard-heuristic-0.1",
                "normalizedResult", external != null ? "external-signal-available" : "heuristic-only",
                "requestReference", external != null && external.requestReference() != null
                        ? external.requestReference()
                        : (hazardWmsEnabled ? "WMS_HAZARD" : "HEURISTIC")
        ));
        metadata.put("evidenceSources", evidenceSources);

        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(metadata);
        } catch (Exception e) {
            log.debug("Failed to serialize provenance metadata: {}", e.getMessage());
            return null;
        }
    }

    // ─── Hazard & Confidence computation (shared by real + mock) ────────────

    private java.util.List<String> computeTerrainHazardReasons(
            double slope,
            double elevation,
            double rainfall,
            String landUseType,
            boolean waterNearby) {

        java.util.List<String> reasons = new java.util.ArrayList<>();

        if (slope > SLOPE_HAZARD_THRESHOLD) {
            boolean corroborated = elevation > 60.0 || rainfall > 1400.0;
            if (corroborated) {
                reasons.add(String.format("landslide/erosion risk: slope %.1f° > %.1f°",
                        slope, SLOPE_HAZARD_THRESHOLD));
            }
        }

        boolean flat = slope < FLAT_SLOPE_PONDING;
        boolean urban = landUseType != null && landUseType.equalsIgnoreCase("URBAN");
        if (!urban && rainfall > HIGH_RAINFALL_PONDING && flat) {
            reasons.add(String.format("waterlogging risk: rainfall %.0fmm > %.0fmm on flat terrain",
                    rainfall, HIGH_RAINFALL_PONDING));
        }

        // Flood risk: require corroboration to reduce false positives.
        boolean lowElevation = elevation < LOW_ELEVATION_FLOOD_LIMIT;
        boolean waterTagged = landUseType != null && landUseType.equalsIgnoreCase("WATER");
        boolean wetClimate = rainfall > FLOOD_WET_CLIMATE_MM;

        if (lowElevation && flat) {
            boolean corroborated = waterTagged || waterNearby || wetClimate;
            boolean strictLow = elevation < FLOOD_STRICT_ELEVATION_M && rainfall > HIGH_RAINFALL_PONDING;
            if (corroborated || strictLow) {
                String extra = waterNearby ? " (water nearby)" : "";
                reasons.add(String.format("flood risk: low elevation %.1fm with flat slope %.1f°%s",
                        elevation, slope, extra));
            }
        }

        return reasons;
    }

    java.util.List<String> computeHardHazardReasons(
            double slope,
            double elevation,
            double rainfall,
            String landUseType,
            boolean waterNearby) {
        if (!heuristicHazardHardExclusionEnabled) {
            return new java.util.ArrayList<>();
        }
        return computeTerrainHazardReasons(slope, elevation, rainfall, landUseType, waterNearby);
    }

    private double computeDataConfidence(boolean hazard, double elevation) {
        boolean highElevation = elevation > HIGH_ELEVATION_THRESHOLD;
        if (hazard && highElevation) return 0.55;
        if (hazard)                  return 0.65;
        if (highElevation)           return 0.75;
        return 0.90;
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private record ElevationSlope(double elevation, double slope, boolean verified) {}

    /**
     * Helper: call an operation with simple retry + exponential backoff.
     * Returns null if all attempts fail.
     */
    private <T> T callWithRetries(Supplier<T> op, String name, int maxAttempts) {
        int attempt = 0;
        long backoff = 400L;
        while (attempt < maxAttempts) {
            try {
                // wrap execution with circuit-breaker + retry where available
                Callable<T> callable = () -> op.get();
                try {
                    return io.github.resilience4j.retry.Retry.decorateCallable(defaultRetry,
                            io.github.resilience4j.circuitbreaker.CircuitBreaker.decorateCallable(defaultCircuitBreaker, callable)).call();
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            } catch (Exception e) {
                attempt++;
                log.warn("Call {} attempt {}/{} failed: {}", name, attempt, maxAttempts, e.getMessage());
                if (attempt >= maxAttempts) {
                    log.warn("Call {} failed after {} attempts", name, attempt);
                    return null;
                }
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                backoff = Math.min(5_000L, backoff * 2);
            }
        }
        return null;
    }

    private <T> T callWithResilience(Supplier<T> op, String name, int maxAttempts, CircuitBreaker cb, Retry retry) {
        if (cb == null || retry == null) {
            return callWithRetries(op, name, maxAttempts);
        }
        int attempt = 0;
        long backoff = 300L;
        while (attempt < maxAttempts) {
            try {
                Callable<T> callable = () -> op.get();
                return io.github.resilience4j.retry.Retry.decorateCallable(retry,
                        io.github.resilience4j.circuitbreaker.CircuitBreaker.decorateCallable(cb, callable)).call();
            } catch (Exception e) {
                attempt++;
                log.warn("Resilient call {} attempt {}/{} failed: {}", name, attempt, maxAttempts, e.getMessage());
                if (attempt >= maxAttempts) {
                    log.warn("Resilient call {} failed after {} attempts", name, attempt);
                    return null;
                }
                try { Thread.sleep(backoff); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return null; }
                backoff = Math.min(3000L, backoff * 2);
            }
        }
        return null;
    }

    /**
     * Computes elevation + slope from a local elevation gradient (more reliable than a single-point heuristic).
     * Falls back to single-point elevation + legacy slope estimate if the elevation API is unavailable.
     */
    private ElevationSlope computeElevationAndSlope(GeoCoordinate coord) {
        try {
            final double sampleMetres = 150.0;
            double latRad = Math.toRadians(coord.getLatitude());
            double dLat = sampleMetres / 110_540.0;
            double dLng = sampleMetres / (111_320.0 * Math.cos(latRad));

            GeoCoordinate north = new GeoCoordinate(coord.getLatitude() + dLat, coord.getLongitude());
            GeoCoordinate south = new GeoCoordinate(coord.getLatitude() - dLat, coord.getLongitude());
            GeoCoordinate east  = new GeoCoordinate(coord.getLatitude(), coord.getLongitude() + dLng);
            GeoCoordinate west  = new GeoCoordinate(coord.getLatitude(), coord.getLongitude() - dLng);

            java.util.List<GeoCoordinate> pts = java.util.List.of(coord, north, south, east, west);
            java.util.List<Double> elevs = fetchElevations(pts);
            if (elevs.size() != pts.size()) throw new IllegalStateException("elevation sample mismatch");

            double center = elevs.get(0);
            double eN = elevs.get(1);
            double eS = elevs.get(2);
            double eE = elevs.get(3);
            double eW = elevs.get(4);

            if (center <= -50 || center > 9_000) throw new IllegalStateException("invalid center elevation");
            double maxDelta = Math.max(
                    Math.max(Math.abs(eN - center), Math.abs(eS - center)),
                    Math.max(Math.abs(eE - center), Math.abs(eW - center))
            );
            if (maxDelta > 250.0) throw new IllegalStateException("elevation outlier");

            double dzDy = (eN - eS) / (2.0 * sampleMetres);
            double dzDx = (eE - eW) / (2.0 * sampleMetres);
            double gradient = Math.sqrt(dzDx * dzDx + dzDy * dzDy);
            double slopeDeg = Math.toDegrees(Math.atan(gradient));
            slopeDeg = Math.max(0.0, Math.min(35.0, slopeDeg));

            return new ElevationSlope(center, slopeDeg, true);

        } catch (Exception e) {
            double elevation = fetchElevation(coord);
            if (!Double.isFinite(elevation)) {
                log.debug("Elevation evidence unavailable for {}: {}", coord, e.getMessage());
                return new ElevationSlope(0.0, 0.0, false);
            }
            double slope = estimateSlopeFromElevation(elevation);
            return new ElevationSlope(elevation, slope, false);
        }
    }

    /**
     * Legacy slope estimate (single-elevation heuristic).
     * Kept as a fallback when elevation gradient sampling fails.
     */
    private double computeSlopeDegrees(GeoCoordinate coord, double elevationAtCoord) {
        return estimateSlopeFromElevation(elevationAtCoord);
    }

    private double estimateSlopeFromElevation(double elevation) {
        return Math.min(22.0, elevation / 50.0 * 0.65);
    }

    private String inferHazardVerificationSource(
            java.util.List<String> hazardReasons,
            String landUseType,
            boolean waterNearby,
            double rainfall,
            ExternalHazardSignal external) {

        String lu = landUseType == null ? "UNKNOWN" : landUseType.trim().toUpperCase(Locale.ROOT);
        boolean flood = hazardReasons.stream().anyMatch(r -> r.toLowerCase(Locale.ROOT).contains("flood risk"));
        boolean landslide = hazardReasons.stream().anyMatch(r -> r.toLowerCase(Locale.ROOT).contains("landslide"));

        if (external != null) return external.source();
        if (flood) {
            if (waterNearby || "WATER".equals(lu)) return "OSM_HYDROLOGY";
            if (rainfall > FLOOD_WET_CLIMATE_MM) return "CLIMATE_HEURISTIC";
            return "ELEVATION_SLOPE_HEURISTIC";
        }
        if (landslide) return "TOPOGRAPHY_HEURISTIC";
        return "HEURISTIC";
    }

    record ExternalHazardSignal(Boolean floodProne, Boolean landslideProne, String source, String requestReference) {}

    private ExternalHazardSignal fetchWmsHazardSignal(GeoCoordinate coord) {
        java.util.List<String> floodLayers = splitCsv(floodWmsLayersCsv);
        java.util.List<String> landslideLayers = splitCsv(landslideWmsLayersCsv);

        WmsHazardClient.WmsSignal flood = wmsHazardClient.queryPoint(
                floodWmsBaseUrl, floodLayers, coord,
                hazardWmsQueryBufferMetres,
                "BHUVAN_WMS"
        );
        WmsHazardClient.WmsSignal landslide = wmsHazardClient.queryPoint(
                landslideWmsBaseUrl, landslideLayers, coord,
                hazardWmsQueryBufferMetres,
                "GSI_WMS"
        );

        Boolean f = flood.present();
        Boolean l = landslide.present();
        if (f == null && l == null) return null;
        // If any is present, consider the source "official WMS".
        String src = (f != null ? flood.source() : landslide.source());
        String requestReference = flood.requestReference() != null ? flood.requestReference() : landslide.requestReference();
        return new ExternalHazardSignal(f, l, src, requestReference);
    }

    private java.util.List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) return java.util.List.of();
        return java.util.Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
    }

    private ExternalHazardSignal fetchExternalHazardSignal(GeoCoordinate coord) {
        if (externalHazardUrlTemplate == null || externalHazardUrlTemplate.isBlank()) return null;
        try {
            String url = externalHazardUrlTemplate
                    .replace("{lat}", String.valueOf(coord.getLatitude()))
                    .replace("{lng}", String.valueOf(coord.getLongitude()));

            String body = restTemplate.getForObject(url, String.class);
            if (body == null) return null;

            Boolean flood = evalSignal(body, externalFloodPositiveRegex, externalFloodNegativeRegex);
            Boolean landslide = evalSignal(body, externalLandslidePositiveRegex, externalLandslideNegativeRegex);
            if (flood == null && landslide == null) return null;

            return new ExternalHazardSignal(flood, landslide, "EXTERNAL_HAZARD", url);

        } catch (Exception e) {
            log.debug("External hazard check failed for {}: {}", coord, e.getMessage());
            return null;
        }
    }

    private Boolean evalSignal(String body, String posRegex, String negRegex) {
        boolean hasPos = posRegex != null && !posRegex.isBlank() && Pattern.compile(posRegex, Pattern.CASE_INSENSITIVE).matcher(body).find();
        boolean hasNeg = negRegex != null && !negRegex.isBlank() && Pattern.compile(negRegex, Pattern.CASE_INSENSITIVE).matcher(body).find();
        if (hasPos && !hasNeg) return Boolean.TRUE;
        if (hasNeg && !hasPos) return Boolean.FALSE;
        return null;
    }

    java.util.List<String> reconcileHazardsWithExternal(
            java.util.List<String> reasons,
            ExternalHazardSignal external) {
        java.util.List<String> out = new java.util.ArrayList<>(reasons);

        if (Boolean.TRUE.equals(external.floodProne())) {
            out.removeIf(r -> r.toLowerCase(Locale.ROOT).contains("flood risk"));
            out.add("flood risk: verified by " + external.source());
        } else if (externalHazardOverrideEnabled && Boolean.FALSE.equals(external.floodProne())) {
            out.removeIf(r -> r.toLowerCase(Locale.ROOT).contains("flood risk"));
        }

        if (Boolean.TRUE.equals(external.landslideProne())) {
            out.removeIf(r -> r.toLowerCase(Locale.ROOT).contains("landslide"));
            out.add("landslide risk: verified by " + external.source());
        } else if (externalHazardOverrideEnabled && Boolean.FALSE.equals(external.landslideProne())) {
            out.removeIf(r -> r.toLowerCase(Locale.ROOT).contains("landslide"));
        }

        return out;
    }

    private record SecondarySurfaceSignal(String source, String agreement) {}
    private record ExternalSurfaceSignal(String source, String agreement) {}

    @SuppressWarnings("unchecked")
    private SecondarySurfaceSignal fetchSecondarySurfaceSignal(GeoCoordinate coord) {
        if (secondarySurfaceUrlTemplate == null || secondarySurfaceUrlTemplate.isBlank()) {
            return null;
        }
        try {
            String url = secondarySurfaceUrlTemplate
                    .replace("{lat}", String.valueOf(coord.getLatitude()))
                    .replace("{lng}", String.valueOf(coord.getLongitude()));

            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response == null) return null;

            String surfaceType = null;
            Object surfaceTypeObj = response.get("surfaceType");
            if (surfaceTypeObj instanceof String s && !s.isBlank()) {
                surfaceType = s.trim().toLowerCase(Locale.ROOT);
            }
            if (surfaceType == null) {
                for (String key : java.util.List.of("classification", "landCover", "landcover", "class", "type", "surface")) {
                    Object alt = response.get(key);
                    if (alt instanceof String s && !s.isBlank()) {
                        surfaceType = s.trim().toLowerCase(Locale.ROOT);
                        break;
                    }
                }
            }

            String agreement = "available";
            if (surfaceType != null) {
                agreement = "secondary-surface-available";
            }
            return new SecondarySurfaceSignal("SECONDARY_SURFACE", agreement);
        } catch (Exception e) {
            log.debug("Secondary surface lookup failed for {}: {}", coord, e.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private ExternalSurfaceSignal fetchExternalSurfaceSignal(GeoCoordinate coord) {
        if (externalSurfaceUrlTemplate == null || externalSurfaceUrlTemplate.isBlank()) {
            return null;
        }
        try {
            String url = externalSurfaceUrlTemplate
                    .replace("{lat}", String.valueOf(coord.getLatitude()))
                    .replace("{lng}", String.valueOf(coord.getLongitude()));

            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response == null) return null;

            String surfaceType = null;
            Object surfaceTypeObj = response.get("surfaceType");
            if (surfaceTypeObj instanceof String s && !s.isBlank()) {
                surfaceType = s.trim().toLowerCase(Locale.ROOT);
            }
            if (surfaceType == null) {
                for (String key : java.util.List.of("classification", "landCover", "landcover", "class", "type", "surface")) {
                    Object alt = response.get(key);
                    if (alt instanceof String s && !s.isBlank()) {
                        surfaceType = s.trim().toLowerCase(Locale.ROOT);
                        break;
                    }
                }
            }

            String agreement = surfaceType == null ? "unavailable" : "external-surface-available";
            return new ExternalSurfaceSignal("EXTERNAL_SURFACE", agreement);
        } catch (Exception e) {
            log.debug("External surface lookup failed for {}: {}", coord, e.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private SurfaceClassifier.SurfaceFeatures fetchSurfaceFeaturesFromOverpass(GeoCoordinate coord) {
        String query = "[out:json][timeout:8];("
                + "way(around:250," + coord.getLatitude() + "," + coord.getLongitude() + ")[building];"
                + "relation(around:250," + coord.getLatitude() + "," + coord.getLongitude() + ")[building];"
                + "way(around:180," + coord.getLatitude() + "," + coord.getLongitude() + ")[highway~\"^(motorway|trunk|primary|secondary)$\"];"
                + "relation(around:180," + coord.getLatitude() + "," + coord.getLongitude() + ")[highway~\"^(motorway|trunk|primary|secondary)$\"];"
                + "way(around:120," + coord.getLatitude() + "," + coord.getLongitude() + ")[surface~\"^(concrete|asphalt|paved|cement)$\"];"
                + "relation(around:120," + coord.getLatitude() + "," + coord.getLongitude() + ")[surface~\"^(concrete|asphalt|paved|cement)$\"];"
                + "way(around:160," + coord.getLatitude() + "," + coord.getLongitude() + ")[amenity=parking];"
                + "relation(around:160," + coord.getLatitude() + "," + coord.getLongitude() + ")[amenity=parking];"
                + "way(around:350," + coord.getLatitude() + "," + coord.getLongitude() + ")[landuse~\"^(industrial|commercial|construction|residential)$\"];"
                + "relation(around:350," + coord.getLatitude() + "," + coord.getLongitude() + ")[landuse~\"^(industrial|commercial|construction|residential)$\"];"
                + "way(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural=water];"
                + "relation(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural=water];"
                + "way(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[waterway];"
                + "relation(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[waterway];"
                + ");out tags 60;";

        String url = UriComponentsBuilder
                .fromHttpUrl("https://overpass-api.de/api/interpreter")
                .queryParam("data", query)
                .toUriString();

        Map<String, Object> response = callWithResilience(() -> restTemplate.getForObject(url, Map.class), "OVERPASS", 2, overpassCircuitBreaker, overpassRetry);
        if (response == null) return new SurfaceClassifier.SurfaceFeatures(false, false, false, false, false, false);

        java.util.List<?> elements = (java.util.List<?>) response.get("elements");
        if (elements == null || elements.isEmpty()) {
            return new SurfaceClassifier.SurfaceFeatures(false, false, false, false, false, false);
        }

        boolean building = false;
        boolean majorRoad = false;
        boolean pavedSurface = false;
        boolean water = false;
        boolean industrial = false;
        boolean residential = false;

        for (Object e : elements) {
            if (!(e instanceof Map<?, ?> m)) continue;
            Object tagsObj = m.get("tags");
            if (!(tagsObj instanceof Map<?, ?> tags)) continue;

            if (tags.containsKey("building")) building = true;
            if (tags.containsKey("amenity") && "parking".equalsIgnoreCase(String.valueOf(tags.get("amenity")))) pavedSurface = true;
            if (tags.containsKey("waterway")) water = true;
            Object natural = tags.get("natural");
            if (natural instanceof String s && s.equalsIgnoreCase("water")) water = true;

            Object surface = tags.get("surface");
            if (surface instanceof String sf) {
                String v = sf.toLowerCase(Locale.ROOT);
                if (v.equals("concrete") || v.equals("asphalt") || v.equals("paved") || v.equals("cement")) {
                    pavedSurface = true;
                }
            }

            Object highway = tags.get("highway");
            if (highway instanceof String h) {
                String v = h.toLowerCase(Locale.ROOT);
                if (v.equals("motorway") || v.equals("trunk") || v.equals("primary") || v.equals("secondary")) {
                    majorRoad = true;
                }
            }

            Object landuse = tags.get("landuse");
            if (landuse instanceof String lu) {
                String v = lu.toLowerCase(Locale.ROOT);
                if (v.equals("industrial") || v.equals("commercial") || v.equals("construction")) industrial = true;
                if (v.equals("residential")) residential = true;
            }
        }

        return new SurfaceClassifier.SurfaceFeatures(water, majorRoad, building, pavedSurface, industrial, residential);
    }

    @SuppressWarnings("unchecked")
    private SurfaceAssessment refineSurfaceWithMl(
            SurfaceAssessment base,
            String landUseType,
            double ndvi,
            GeoCoordinate coord,
            boolean waterNearby,
            double elevation,
            double slope,
            Double rainfall,
            Double temperature) {

        // Do not override hard non-plantable labels from OSM/rules.
        if (base != null) {
            String t = base.surfaceType();
            if (t != null && !t.equalsIgnoreCase("PLANTABLE") && !t.equalsIgnoreCase("UNKNOWN")) return base;
        }

        try {
            String url = mlServiceUrl + "/plantability";
            SurfaceClassifier.SurfaceFeatures f = fetchSurfaceFeaturesFromOverpass(coord);

            java.util.Map<String, Object> req = new java.util.HashMap<>();
            req.put("landUseType", landUseType);
            req.put("vegetationIndex", ndvi);
            req.put("imperviousScore", base != null ? base.imperviousScore() : 0.2);
            req.put("elevation", elevation);
            req.put("slope", slope);
            if (rainfall != null) req.put("rainfall", rainfall);
            if (temperature != null) req.put("temperature", temperature);
            req.put("waterNearby", waterNearby || f.waterNearby());
            req.put("majorRoadNearby", f.majorRoadNearby());
            req.put("buildingNearby", f.buildingNearby());
            req.put("pavedSurfaceNearby", f.pavedSurfaceNearby());
            req.put("industrialNearby", f.industrialNearby());
            req.put("residentialNearby", f.residentialNearby());

            java.util.Map<String, Object> resp = restTemplate.postForObject(url, req, java.util.Map.class);
            if (resp == null) return base;

            Object probObj = resp.get("plantableProbability");
            Object typeObj = resp.get("surfaceType");
            if (!(probObj instanceof Number)) return base;

            double prob = ((Number) probObj).doubleValue();
            String type = typeObj instanceof String ? (String) typeObj : (base != null ? base.surfaceType() : "UNKNOWN");

            return new SurfaceAssessment(
                    type != null ? type : "UNKNOWN",
                    base != null ? base.imperviousScore() : 0.2,
                    Math.max(0.0, Math.min(1.0, prob)),
                    base != null ? base.nonPlantableReason() : null
            );

        } catch (Exception e) {
            log.debug("Plantability ML refinement failed for {}: {}", coord, e.getMessage());
            return base;
        }
    }

    @SuppressWarnings("unchecked")
    private boolean isWaterNearbyFromOverpass(GeoCoordinate coord) {
        try {
            String query = "[out:json][timeout:8];("
                    + "way(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural=water];"
                    + "relation(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural=water];"
                    + "way(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[waterway];"
                    + "relation(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[waterway];"
                    + "way(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural=wetland];"
                    + "relation(around:" + (int) WATER_NEARBY_RADIUS_M + "," + coord.getLatitude() + "," + coord.getLongitude() + ")[natural=wetland];"
                    + ");out ids 1;";

            String url = UriComponentsBuilder
                    .fromHttpUrl("https://overpass-api.de/api/interpreter")
                    .queryParam("data", query)
                    .toUriString();

            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response == null) return false;

            java.util.List<?> elements = (java.util.List<?>) response.get("elements");
            return elements != null && !elements.isEmpty();

        } catch (Exception e) {
            log.debug("Water proximity fetch failed for {}: {}", coord, e.getMessage());
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private java.util.List<Double> fetchElevations(java.util.List<GeoCoordinate> coords) {
        String locations = coords.stream()
                .map(c -> c.getLatitude() + "," + c.getLongitude())
                .reduce((a, b) -> a + "|" + b)
                .orElse("");

        String url = UriComponentsBuilder
                .fromHttpUrl("https://api.open-elevation.com/api/v1/lookup")
                .queryParam("locations", locations)
                .toUriString();

        Map<String, Object> response = restTemplate.getForObject(url, Map.class);
        if (response == null) return java.util.List.of();

        java.util.List<?> results = (java.util.List<?>) response.get("results");
        if (results == null) return java.util.List.of();

        java.util.List<Double> elevs = new java.util.ArrayList<>();
        for (Object r : results) {
            if (!(r instanceof Map<?, ?> m)) continue;
            Object elev = m.get("elevation");
            elevs.add(elev instanceof Number ? ((Number) elev).doubleValue() : 100.0);
        }
        return elevs;
    }

    private double estimateNdviFromClimate(double rainfall, double temperature) {
        double rainScore = Math.min(1.0, rainfall / 2000.0);
        double tempScore = (temperature >= 20 && temperature <= 32) ? 1.0
                         : Math.max(0.2, 1.0 - Math.abs(temperature - 26) / 20.0);
        return Math.min(0.95, rainScore * tempScore);
    }
}
