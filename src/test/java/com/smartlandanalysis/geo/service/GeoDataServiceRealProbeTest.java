package com.smartlandanalysis.geo.service;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.RawGeoData;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.*;

public class GeoDataServiceRealProbeTest {

    @Test
    public void probeFailureReturnsUnavailablePartial() {
        RestTemplate failing = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> clazz, Object... uriVariables) {
                throw new RuntimeException("simulated probe failure");
            }
        };

        GeoDataService svc = new GeoDataService(failing);
        svc.setUseRealApis(true);

        GeoCoordinate coord = new GeoCoordinate(12.9716, 77.5946);
        RawGeoData r = svc.fetchData(coord);

        assertNotNull(r);
        assertEquals("PARTIAL", r.getDataOrigin(), "When probe fails, service must return PARTIAL/unavailable origin");
    }
}
