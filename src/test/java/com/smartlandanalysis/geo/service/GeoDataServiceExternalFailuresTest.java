package com.smartlandanalysis.geo.service;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.RawGeoData;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.*;

public class GeoDataServiceExternalFailuresTest {

    @Test
    public void soilGridsTimeoutDoesNotBreakFetch() {
        RestTemplate failingSoil = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> clazz, Object... uriVariables) {
                if (url != null && url.contains("soilgrids")) {
                    throw new RuntimeException("simulated soil timeout");
                }
                // return minimal mocked structure expected by fetchSoilType
                return (T) java.util.Map.of("properties", java.util.Map.of("layers", java.util.List.of(java.util.Map.of("depths", java.util.List.of(java.util.Map.of("values", java.util.Map.of("mean", 200)))))));
            }
        };

        GeoDataService svc = new GeoDataService(failingSoil);
        svc.setUseRealApis(true);

        GeoCoordinate coord = new GeoCoordinate(12.9716, 77.5946);
        RawGeoData r = svc.fetchData(coord);

        assertNotNull(r);
        assertEquals("loamy", r.getSoilType(), "SoilGrids failure should fall back to 'loamy' default");
    }

    @Test
    public void overpassTimeoutFallsBackToNdvi() {
        RestTemplate failingOverpass = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> clazz, Object... uriVariables) {
                if (url != null && url.contains("overpass-api.de")) {
                    throw new RuntimeException("simulated overpass timeout");
                }
                return (T) java.util.Map.of("elements", java.util.List.of(java.util.Map.of("tags", java.util.Map.of("landuse", "farmland"))));
            }
        };

        GeoDataService svc = new GeoDataService(failingOverpass);
        svc.setUseRealApis(true);

        GeoCoordinate coord = new GeoCoordinate(12.9716, 77.5946);
        RawGeoData r = svc.fetchData(coord);

        assertNotNull(r);
        assertEquals("FARMLAND", r.getLandUseType(), "Overpass failure should fall back to NDVI heuristic -> FARMLAND for default climate");
    }

    @Test
    public void nasaPowerTimeoutSkipsCrossValidation() {
        RestTemplate failingNasa = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> clazz, Object... uriVariables) {
                if (url != null && url.contains("power.larc.nasa.gov")) {
                    throw new RuntimeException("simulated nasa timeout");
                }
                return (T) java.util.Map.of("properties", java.util.Map.of("parameter", java.util.Map.of("T2M", java.util.Map.of("ANN", 25), "PRECTOTCORR", java.util.Map.of("ANN", 2.5))));
            }
        };

        GeoDataService svc = new GeoDataService(failingNasa);
        svc.setUseRealApis(true);

        GeoCoordinate coord = new GeoCoordinate(12.9716, 77.5946);
        RawGeoData r = svc.fetchData(coord);

        assertNotNull(r);
        assertFalse(r.isCrossValidationFlag(), "When NASA POWER is unreachable, cross-validation should be skipped");
    }
}
